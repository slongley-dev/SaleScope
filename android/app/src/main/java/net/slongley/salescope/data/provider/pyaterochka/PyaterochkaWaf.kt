package net.slongley.salescope.data.provider.pyaterochka

import android.content.Context
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

// ServicePipe WAF recipe (verified against 5d.5ka.ru):
//   - cookies triple {spid, spsc, spjser}; the "spjs" cookie poisons the WAF, drop it;
//   - full browser User-Agent;
//   - Referer (any value) for literal /api/catalog/* paths;
//   - 307 with Set-Cookie: spsc=... is a cookie rotation handshake, repeat the request;
//   - 403 with the challenge page means cookies are stale: re-solve and repeat once.
internal const val PYATEROCHKA_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
internal const val PYATEROCHKA_REFERER = "https://5ka.ru/"
internal val WAF_COOKIE_NAMES = setOf("spid", "spsc", "spjser")
private const val WAF_CHALLENGE_MARKER = "Проблемы со связью"
private const val CHALLENGE_PAGE = "https://5d.5ka.ru/"
private const val CHALLENGE_TIMEOUT_MS = 20_000L

/** In-memory ServicePipe cookie jar; keeps only the {spid, spsc, spjser} triple. */
internal class PyaterochkaCookieJar : CookieJar {
    private val lock = Any()
    private val cookies = mutableMapOf<String, Cookie>()

    override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(lock) {
        cookies.values.filter { it.matches(url) }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        synchronized(lock) {
            for (cookie in cookies) {
                if (cookie.name in WAF_COOKIE_NAMES && cookie.value.isNotBlank()) this.cookies[cookie.name] = cookie
            }
        }
    }

    /** Inject a known cookie (e.g. harvested from the WebView challenge solver). */
    fun put(url: HttpUrl, name: String, value: String) {
        Cookie.parse(url, "$name=$value")?.let { put(it) }
    }

    private fun put(cookie: Cookie) = synchronized(lock) { cookies[cookie.name] = cookie }

    /** True when the whole triple is present and valid for [url]. */
    fun ready(url: HttpUrl): Boolean = synchronized(lock) {
        WAF_COOKIE_NAMES.all { cookies[it]?.matches(url) == true }
    }
}

/**
 * Adds the WAF headers, retries the spsc-rotation 307 and re-solves the challenge on a WAF 403.
 * Any other response passes through untouched (so plain 403/307 still surface as errors).
 */
internal class PyaterochkaWafInterceptor(
    private val cookieJar: PyaterochkaCookieJar,
    private val solveChallenge: suspend () -> Boolean,
) : Interceptor {
    private val solveLock = Mutex()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("User-Agent", PYATEROCHKA_UA)
            .header("Referer", PYATEROCHKA_REFERER)
            .build()
        var response = chain.proceed(request)
        if (response.code == 307 && response.headers("Set-Cookie").any { it.contains("spsc=") }) {
            // spsc rotation: the jar already holds the fresh cookie, repeat.
            response.close()
            response = chain.proceed(request)
        }
        if (response.code == 403 && response.peekBody(4096).string().contains(WAF_CHALLENGE_MARKER)) {
            val solved = runBlocking { solveLock.withLock { solveChallenge() } }
            if (solved) {
                response.close()
                response = chain.proceed(request)
            }
        }
        return response
    }
}

/**
 * Solves the ServicePipe challenge with a hidden WebView and returns the fresh cookie triple
 * (null when unsolved within the timeout). The challenge is the WAF's own JS, so the WebView
 * runs it natively; the cookies then land in the shared [CookieManager].
 */
internal suspend fun solvePyaterochkaChallenge(
    context: Context,
    seed: (Map<String, String>) -> Unit,
): Boolean = withContext(Dispatchers.Main.immediate) {
    val manager = CookieManager.getInstance()
    fun harvest(): Map<String, String> {
        val raw = manager.getCookie(CHALLENGE_PAGE).orEmpty()
        return raw.split(";").mapNotNull { entry ->
            val name = entry.substringBefore('=', "").trim()
            val value = entry.substringAfter('=', "").trim()
            name.takeIf { it in WAF_COOKIE_NAMES }?.let { it to value }
        }.toMap()
    }
    if (harvest().let { WAF_COOKIE_NAMES.all { name -> name in it } }) {
        seed(harvest())
        return@withContext true
    }
    val view = runCatching {
        WebView(ContextThemeWrapper(context.applicationContext, android.R.style.Theme_Translucent_NoTitleBar))
    }.getOrNull() ?: return@withContext false
    try {
        view.settings.javaScriptEnabled = true
        view.webViewClient = WebViewClient()
        val deadline = System.currentTimeMillis() + CHALLENGE_TIMEOUT_MS
        view.loadUrl(CHALLENGE_PAGE)
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            val found = harvest()
            if (WAF_COOKIE_NAMES.all { it in found }) {
                seed(found)
                return@withContext true
            }
        }
        false
    } catch (_: Exception) {
        false
    } finally {
        try {
            view.destroy()
        } catch (_: Exception) {
        }
    }
}