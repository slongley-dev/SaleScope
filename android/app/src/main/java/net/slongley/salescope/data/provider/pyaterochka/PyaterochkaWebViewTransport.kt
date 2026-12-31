package net.slongley.salescope.data.provider.pyaterochka

import android.content.Context
import android.util.Log
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

// WAF ServicePipe whitelist'ит Chromium-отпечаток, а OkHttp-отпечаток отвергает даже с валидными
// куками (RESEARCH.md §8.5, проверено на JVM и Pixel 8 Pro). Единственный браузерный движок в
// приложении — WebView, поэтому запросы к 5d.5ka.ru ходят через его fetch(): челлендж решается
// один раз (первый fetch-опрос крутит релоады checkjs, пока сервер не примет запрос).
private const val CHALLENGE_PAGE = "https://5d.5ka.ru/"
private const val PROBE_URL = "https://5d.5ka.ru/api/shops/v1/shops/find-closest?lat=54.7388&lon=55.9721"
private const val SOLVE_TIMEOUT_MS = 75_000L
private const val FETCH_TIMEOUT_MS = 30_000L
private const val STALE_RESET_LIMIT = 6

// WAF может забанить публичный IP: тогда SYN-пакеты молча дропаются и fetch не получает вообще
// ничего (ни 403, ни таймаута от сервера). Это не челлендж — нет смысла ждать SOLVE_TIMEOUT_MS.
private const val BLACKHOLE_POLL_LIMIT = 4
private const val TAG = "PyatTransport"

/**
 * Переносит запросы Pyaterochka API через скрытый WebView: same-origin fetch к 5d.5ka.ru (JS-челлендж)
 * и cross-origin fetch с credentials к x5m.x5.ru (гео-адаптер; его WAF-гейт — 307+куки, без JS).
 * Экземпляр держится на весь жизненный цикл провайдера; все вызовы — только из главного потока.
 *
 * Самовосстановление: протухшие sp*-куки заставляют сервер отдавать жёсткий 403 без challenge-
 * скриптов (страница «Проблемы со связью»), и челлендж застревает — транспорт детектит это,
 * вычищает куки хоста запроса и начинает челлендж заново.
 */
internal class PyaterochkaWebViewTransport(context: Context) {
    private val appContext = context.applicationContext
    private var view: WebView? = null
    private var solved = false
    private var seq = 0
    private val solveMutex = Mutex()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Pair<Int, String>>>()

    suspend fun fetch(url: String): Pair<Int, String>? = withContext(Dispatchers.Main.immediate) {
        Log.d(TAG, "fetch enter: ${url.take(90)} solved=$solved")
        val v = obtainWebView()
        if (v == null) {
            Log.e(TAG, "webview unavailable")
            return@withContext null
        }
        if (!solved) {
            // мьютес: параллельные вызовы не должны запускать два челленджа одновременно
            solveMutex.withLock { if (!solved) solved = solveChallenge(v) }
            Log.d(TAG, "challenge done: solved=$solved")
        }
        if (!solved) return@withContext null
        var result = request(v, url)
        Log.d(TAG, "request done: code=${result?.first} len=${result?.second?.length}")
        // куки протухли в процессе сессии — вычистить куки хоста запроса, перешолленить челлендж и повторить один раз
        if (result?.first == 403 && result.second.contains("Проблемы со связью")) {
            dropCookies(url)
            if (url.startsWith(CHALLENGE_PAGE)) {
                solved = false
                solveMutex.withLock { if (!solved) solved = solveChallenge(v) }
                if (solved) result = request(v, url)
            } else {
                // x5m (гео-адаптер): JS-челленджа нет — 307-гейт заново выдаст куки при повторе
                Log.d(TAG, "stale x5m cookies, retrying")
                result = request(v, url)
            }
        }
        result
    }

    /** Лупит fetch-опросы челлендж-страницы, пока сервер не начнёт отдавать JSON (до SOLVE_TIMEOUT_MS). */
    private suspend fun solveChallenge(v: WebView): Boolean {
        dropCookies(CHALLENGE_PAGE)
        v.loadUrl(CHALLENGE_PAGE)
        val deadline = System.currentTimeMillis() + SOLVE_TIMEOUT_MS
        var resets = 0
        var nulls = 0
        while (System.currentTimeMillis() < deadline) {
            val result = withTimeoutOrNull(5_000) { request(v, PROBE_URL) }
            Log.d(TAG, "poll: code=${result?.first} len=${result?.second?.length} resets=$resets nulls=$nulls")
            if (result != null && result.first == 200 && result.second.trimStart().startsWith("{")) {
                solved = true
                return true
            }
            // ответ есть (пусть 403) — сеть жива, счётчик чёрной дыры сбрасывается
            if (result == null && ++nulls >= BLACKHOLE_POLL_LIMIT) {
                Log.e(TAG, "blackhole: $nulls polls без ответа — IP забанен или маршрут мёртв")
                return false
            }
            if (result != null) nulls = 0
            // жёсткий 403: сервер не отдал challenge-страницу — вычистить все куки (включая SRV-аффинити
            // балансировщика: возможно, сессия прилипла к «плохой ноде») и начать челлендж заново
            if (result?.first == 403 && resets < STALE_RESET_LIMIT && !hasChallengeScript(v)) {
                dropCookies(CHALLENGE_PAGE)
                v.loadUrl(CHALLENGE_PAGE)
                resets++
            }
            delay(3000)
        }
        return false
    }

    private suspend fun request(v: WebView, url: String): Pair<Int, String>? {
        val id = ++seq
        val deferred = CompletableDeferred<Pair<Int, String>>()
        pending[id] = deferred
        val script = "fetch('" + url.replace("\\", "\\\\").replace("'", "\\'") + "', {credentials:'include'})" +
            ".then(function(r){return r.text().then(function(t){PyaterochkaBridge.onResult($id, r.status, t);});})" +
            ".catch(function(e){PyaterochkaBridge.onResult($id, -1, String(e));});"
        v.evaluateJavascript(script, null)
        val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) { deferred.await() }
        pending.remove(id)
        return result
    }

    /** Есть ли на странице скрипт checkjs (challenge) — его отсутствие означает жёсткий 403. */
    private suspend fun hasChallengeScript(v: WebView): Boolean {
        val deferred = CompletableDeferred<Boolean?>()
        v.evaluateJavascript("!!document.querySelector('script[src*=\"checkjs\"]')", { deferred.complete(it == "true") })
        return withTimeoutOrNull(3_000) { deferred.await() } ?: true
    }

    /** Удаляет все куки хоста [url] (включая SRV-аффинити балансировщика), чужие не трогает. */
    private fun dropCookies(url: String) {
        val manager = CookieManager.getInstance()
        val host = url.toHttpUrlOrNull()?.host ?: return
        val parent = host.substringAfter('.', "")
        manager.getCookie(url)?.split(";")
            ?.map { it.substringBefore("=", "").trim() }
            ?.filter { it.isNotBlank() }
            ?.forEach { name ->
                // удаляем обоими вариантами Domain: JS-куки ставятся на host, серверные — на родительский домен
                for (domain in listOfNotNull("Domain=.$parent".takeIf { parent.isNotBlank() }, "Domain=$host")) {
                    manager.setCookie(url, "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; $domain; Path=/")
                }
            }
        manager.flush()
    }

    private fun obtainWebView(): WebView? {
        view?.let { return it }
        val created = runCatching {
            WebView(ContextThemeWrapper(appContext, android.R.style.Theme_Translucent_NoTitleBar)).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // гео-запросы к x5m.x5.ru — cross-origin с этой страницы: без third-party cookies
                // WAF-куки x5m не сохраняются и 307-гейт зациклится
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun onResult(id: Int, status: Int, body: String) {
                        pending.remove(id)?.complete(status to body)
                    }
                }, "PyaterochkaBridge")
                // челлендж крутится релоадами страницы — onPageFinished не нужен
                webViewClient = WebViewClient()
            }
        }.getOrNull()
        if (created == null) Log.e(TAG, "webview creation failed (see above)")
        view = created
        return created
    }
}