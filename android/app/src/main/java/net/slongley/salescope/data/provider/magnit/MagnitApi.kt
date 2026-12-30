package net.slongley.salescope.data.provider.magnit

import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.data.json
import net.slongley.salescope.domain.DetailParameter
import net.slongley.salescope.domain.RateLimited
import net.slongley.salescope.domain.RemoteFailure
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

internal const val PAGE_SIZE = 50

internal interface MagnitApi {
    @GET("v1/cities/search")
    suspend fun cities(
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("size") size: Int = 20,
        @Query("type") type: String = "magnit",
    ): CityResponse

    @POST("v1/stores-facade/search/detail")
    suspend fun stores(@Body request: StoreRequest): StoreResponse

    @POST("v2/goods/search")
    suspend fun catalog(@Body request: GoodsRequest): GoodsResponse

    @GET("v3/categories/store/{store}")
    suspend fun categories(
        @Path("store") store: String,
        @Query("storetype") storeType: String,
        @Query("catalogtype") catalogType: String = "1",
        @Query("depth") depth: Int = 2,
    ): CategoryResponse

    @GET("v2/goods/{product}/stores/{store}")
    suspend fun product(
        @Path("product") product: String,
        @Path("store") store: String,
        @Query("storetype") storeType: String,
        @Query("cityid") cityId: String,
        @Query("catalogtype") catalogType: String = "1",
    ): ProductDto
}

internal fun magnitApi(baseUrl: String = "https://middle-api.magnit.ru/"): MagnitApi =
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
        .build().create(MagnitApi::class.java)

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

@Serializable internal data class CityResponse(val cities: List<CityDto>, val pagination: CityPagination)
@Serializable internal data class CityDto(val cityFiasId: String, val city: String, val region: String? = null)
@Serializable internal data class CityPagination(val hasMore: Boolean)
@Serializable internal data class StoreRequest(val filters: StoreFilters, val pagination: StorePagination)
@Serializable internal data class StorePagination(val offset: Int, val size: Int)
@Serializable internal data class StoreFilters(
    val cityFiasId: String? = null,
    val query: String? = null,
    val geo: Geo? = null,
    val deliveryTypeList: List<String>,
    val storeTypeListV2: List<String>,
)
@Serializable internal data class Geo(val typeName: String, val coordinates: Coordinates, val distance_meters: Int)
@Serializable internal data class StoreResponse(val data: List<StoreDto> = emptyList(), val totalCount: Int)
@Serializable internal data class StoreDto(
    val address: String? = null,
    val cityFiasId: String? = null,
    val coordinates: Coordinates? = null,
    val externalId: ExternalId,
    val storeTypeV2: String? = null,
    val isActive: Boolean? = null,
)
@Serializable internal data class ExternalId(val owner: String, val storeCode: String)

@Serializable internal data class GoodsRequest(
    val catalogType: String,
    val storeType: String,
    val storeCode: String,
    val cityId: String,
    val pagination: GoodsPagination,
    val sort: GoodsSort,
    val includeAdultGoods: Boolean,
    val filters: List<GoodsFilter>,
    val categories: List<Long>? = null,
    val term: String? = null,
)
@Serializable internal data class GoodsPagination(val limit: Int, val offset: Int)
@Serializable internal data class GoodsSort(val type: String, val order: String)
@Serializable internal data class GoodsFilter(val id: String, val type: String, val value: String)
@Serializable internal data class GoodsResponse(val items: List<ProductDto>, val pagination: GoodsPageDto)
@Serializable internal data class GoodsPageDto(
    val offset: Int,
    val hasMore: Boolean,
    val nextOffset: Int? = null,
    val totalCount: Int,
)

@Serializable internal data class ProductDto(
    val id: String,
    val productId: String? = null,
    val storeCode: String,
    val name: String,
    val price: Long? = null,
    val quantity: Long? = null,
    val promotion: Promotion? = null,
    val gallery: List<Media> = emptyList(),
    val badges: List<Badge> = emptyList(),
    val details: List<DetailDto> = emptyList(),
)

@Serializable internal data class Promotion(
    val oldPrice: Long? = null,
    val discountPercent: Int? = null,
    val endDate: String? = null,
    val isPromotion: Boolean? = null,
)
@Serializable internal data class Media(val type: String? = null, val url: String? = null)
@Serializable internal data class Badge(val text: String? = null)
@Serializable internal data class DetailDto(
    val name: String? = null,
    val value: String? = null,
    val type: String? = null,
    val parameters: List<DetailParameter> = emptyList(),
)
@Serializable internal data class CategoryResponse(val items: List<CategoryDto> = emptyList())

@Serializable internal data class CategoryDto(
    val id: Long,
    val name: String,
    val children: List<CategoryDto> = emptyList(),
    val image: String? = null,
    val images: List<Media> = emptyList(),
)
