package net.slongley.salescope.data.provider

import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.slongley.salescope.data.json
import net.slongley.salescope.domain.RateLimited
import net.slongley.salescope.domain.RemoteFailure
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

internal fun retailerRetrofit(baseUrl: String): Retrofit =
    Retrofit.Builder().baseUrl(baseUrl)
        .client(
            OkHttpClient.Builder()
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(false)
                .retryOnConnectionFailure(false)
                .addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder()
                        .header("Accept", "application/json")
                        .header("User-Agent", "SaleScope/1.0")
                        .build())
                }
                .build()
        )
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

internal class RequestGate(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private val lock = Mutex()
    private var nextRequest: Long? = null
    private var blockedUntil: Long? = null

    suspend fun <T> read(call: suspend () -> T): T = lock.withLock {
        val remaining = blockedUntil?.minus(now()) ?: 0L
        if (remaining > 0) throw RateLimited((remaining + 999) / 1000)
        delay((nextRequest?.minus(now()) ?: 0L).coerceAtLeast(0))
        nextRequest = now() + 1000
        try {
            call()
        } catch (error: HttpException) {
            val header = error.response()?.headers()?.get("Retry-After")
            if (error.code() == 429 || (error.code() == 503 && header != null)) {
                val duration = retryDelaySeconds(header, System.currentTimeMillis())
                blockedUntil = now() + duration * 1000
                throw RateLimited(duration)
            }
            throw RemoteFailure(error.code())
        }
    }
}

internal fun retryDelaySeconds(header: String?, nowMillis: Long): Long {
    val numeric = header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    val date = header?.let { runCatching {
        ZonedDateTime.parse(it, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
    }.getOrNull() }
    return (numeric ?: date?.let { ((it - nowMillis).coerceAtLeast(0) + 999) / 1000 } ?: 60)
        .coerceIn(1, Long.MAX_VALUE / 2000)
}
