package net.slongley.salescope.data.provider.pyaterochka

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.KSerializer
import net.slongley.salescope.data.json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

/**
 * Builds the API on a dedicated OkHttp client: unlike [net.slongley.salescope.data.provider.retailerRetrofit]
 * it must carry the ServicePipe WAF layer (cookies, UA, Referer, 307/403 retries) — see [PyaterochkaWafInterceptor].
 * [solveChallenge] re-solves the WAF challenge (on Android: hidden WebView); the default never solves it.
 * [webFetch] switches to the WebView transport ([PyaterochkaWebViewTransport]): on real devices the WAF
 * rejects the OkHttp fingerprint even with valid cookies (RESEARCH.md §8.5), while Chromium's fetch passes.
 */
internal fun pyaterochkaApi(
    baseUrl: String,
    cookies: PyaterochkaCookieJar = PyaterochkaCookieJar(),
    webFetch: (suspend (String) -> Pair<Int, String>?)? = null,
    solveChallenge: suspend () -> Boolean = { false },
): PyaterochkaApi {
    val jsonType = "application/json".toMediaType()
    val client = if (webFetch != null) {
        OkHttpClient.Builder()
            .callTimeout(120, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                // WAF ServicePipe требует Referer для literal-пути /api/catalog/* (правило с 31.12);
                // %2F-кодирование слэшей обходит правило для любых путей — бэкенд декодирует (§8.1)
                val path = request.url.encodedPath
                val url = if (path.startsWith("/api/")) {
                    request.url.newBuilder()
                        .encodedPath("/api/" + path.removePrefix("/api/").replace("/", "%2F"))
                        .build()
                } else request.url
                // OkHttp-интерцептор не suspend — мостим в корутины транспорта (рантайм OkHttp свой)
                val result = runBlocking { webFetch(url.toString()) }
                    ?: return@addInterceptor errorResponse(request, 502, "webview fetch failed")
                val (code, body) = result
                okhttp3.Response.Builder()
                    .request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(code)
                    .message("")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body(body.toResponseBody(jsonType))
                    .build()
            }
            .build()
    } else {
        OkHttpClient.Builder()
            .callTimeout(30, TimeUnit.SECONDS)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(cookies)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Accept", "application/json").build())
            }
            .addInterceptor(PyaterochkaWafInterceptor(cookies, solveChallenge))
            .build()
    }
    return Retrofit.Builder().baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory(jsonType))
        .build()
        .create(PyaterochkaApi::class.java)
}

private fun errorResponse(request: okhttp3.Request, code: Int, message: String) =
    okhttp3.Response.Builder()
        .request(request)
        .protocol(okhttp3.Protocol.HTTP_1_1)
        .code(code)
        .message(message)
        .body(message.toResponseBody("application/json".toMediaType()))
        .build()

/** Seeds the cookie jar from a known ServicePipe triple (tests, persisted cookies). */
internal fun PyaterochkaCookieJar.seed(values: Map<String, String>, host: String = "5d.5ka.ru") {
    val url = "https://$host/".toHttpUrl()
    // spjs — «яд» WAF (§8.1 RESEARCH): full 4-cookie set gives 403, so keep only the triple.
    values.filterKeys { it in WAF_COOKIE_NAMES }
        .forEach { (name, value) -> put(url, name, value) }
}

/** Публичный гео-адаптер X5 (Яндекс-геокодер): города/улицы по тексту. Отдельный хост — см. [geoGeocode]. */
internal const val PYATEROCHKA_GEO_URL = "https://x5m.x5.ru/common/api/geo-adapter/public/v1/"

internal interface PyaterochkaApi {
    @GET("shops/v1/shops/")
    suspend fun shopsInBox(
        @Query("top_latitude") top: Double,
        @Query("bottom_latitude") bottom: Double,
        @Query("left_longitude") left: Double,
        @Query("right_longitude") right: Double,
    ): ShopsBoxDto

    /**
     * Гео-адаптер живёт на x5m.x5.ru (не 5d.5ka.ru), поэтому адрес передаётся [@Url]-строкой;
     * WAF x5m — тот же ServicePipe, но без JS-челленджа: 307+куки, fetch повторяет сам.
     */
    @GET
    suspend fun geoGeocode(
        @Url url: String,
        @Query("geocode") term: String,
        @Query("format") format: String,
        @Query("results") results: Int,
        @Query("lang") lang: String,
        @Query("bbox") bbox: String,
        @Query("rspn") rspn: Int,
    ): GeoCodeResponseDto

    @GET("catalog/v3/listing")
    suspend fun listing(
        @Query("store_id") store: String,
        @Query("type") type: String,
        @Query("category_id") category: String?,
        @Query("order_by") order: String,
        @Query("only_promo") onlyPromo: Boolean?,
        @Query("mode") mode: String = "store",
    ): ListingDto

    @GET("catalog/v3/stores/{store}/categories")
    suspend fun categories(@Path("store") store: String, @Query("mode") mode: String = "store"): List<CategoryDto>

    @GET("catalog/v2/stores/{store}/products/{plu}")
    suspend fun product(
        @Path("store") store: String,
        @Path("plu") plu: String,
        @Query("mode") mode: String = "store",
    ): ProductDto
}

@Serializable internal data class ShopsBoxDto(val shops: List<ShopDto>? = null)

@Serializable internal data class ShopDto(
    @SerialName("sap_code") val code: String,
    val address: String = "",
    // в bbox-выдаче координаты строками («54.742448700000000»), в старых ответах — числами
    val lat: String? = null,
    val lon: String? = null,
    @SerialName("has_store_catalog") val hasStoreCatalog: Boolean? = null,
    val state: String? = null,
    val type: String? = null,
)

@Serializable internal data class GeoCodeResponseDto(
    @SerialName("response") val response: GeoResponseDto? = null,
)

@Serializable internal data class GeoResponseDto(
    @SerialName("GeoObjectCollection") val collection: GeoCollectionDto? = null,
)

@Serializable internal data class GeoCollectionDto(
    @SerialName("featureMember") val members: List<GeoFeatureDto>? = null,
)

@Serializable internal data class GeoFeatureDto(
    @SerialName("GeoObject") val geoObject: GeoObjectDto? = null,
)

@Serializable internal data class GeoObjectDto(
    val name: String? = null,
    @SerialName("Point") val point: GeoPointDto? = null,
    @SerialName("metaDataProperty") val meta: GeoMetaDto? = null,
)

@Serializable internal data class GeoPointDto(val pos: String? = null)

@Serializable internal data class GeoMetaDto(
    @SerialName("GeocoderMetaData") val metadata: GeoMetaDataDto? = null,
)

@Serializable internal data class GeoMetaDataDto(
    val kind: String? = null,
    @SerialName("Address") val address: GeoAddressDto? = null,
)

@Serializable internal data class GeoAddressDto(
    @SerialName("Components") val components: List<GeoComponentDto>? = null,
)

@Serializable internal data class GeoComponentDto(val kind: String? = null, val name: String? = null)

@Serializable internal data class CategoryDto(
    val id: String,
    val name: String,
    val type: String? = null,
    @SerialName("image_link") val image: String? = null,
    val categories: List<CategoryDto>? = null,
)

@Serializable internal data class ListingDto(val products: List<ProductDto>)

@Serializable internal data class ProductDto(
    val plu: Long,
    val name: String,
    // listing (v3) отдаёт prices-объект {regular, discount, cpd_promo_price},
    // а details (v2) — массив [{value, placement_type}]; нормализуем обе формы сюда
    @Serializable(with = PriceDtoSerializer::class)
    val prices: PriceDto? = null,
    val labels: List<LabelDto>? = null,
    @SerialName("cpd_labels") val cpdLabels: List<LabelDto>? = null,
    @SerialName("image_links") val images: Map<String, List<String>>? = null,
    @SerialName("main_v2_photo") val mainPhoto: String? = null,
    @SerialName("is_available") val available: Boolean? = null,
    @SerialName("available_status") val availableStatus: String? = null,
    @SerialName("stock_limit") val stock: String? = null,
    @SerialName("has_age_restriction") val ageRestricted: Boolean? = null,
    val description: String? = null,
    val ingredients: String? = null,
)

@Serializable internal data class PriceDto(
    val regular: String? = null,
    val discount: String? = null,
    @SerialName("cpd_promo_price") val quantityPrice: String? = null,
)

/** Принимает prices в обеих формах API: v3-объект и v2-массив placement-цен. */
internal object PriceDtoSerializer : KSerializer<PriceDto?> {
    override val descriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): PriceDto? {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return null
        return when (element) {
            is JsonObject -> PriceDto(
                regular = element.string("regular"),
                discount = element.string("discount"),
                quantityPrice = element.string("cpd_promo_price"),
            )
            is JsonArray -> {
                var regular: String? = null
                var discount: String? = null
                element.filterIsInstance<JsonObject>().forEach { entry ->
                    when (entry.string("placement_type")) {
                        "promotional_primary" -> discount = entry.string("value")
                        "regular_secondary", "regular_primary" -> regular = entry.string("value")
                    }
                }
                PriceDto(regular = regular, discount = discount)
            }
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: PriceDto?) {
        val json = encoder as? JsonEncoder
        if (json == null) throw kotlinx.serialization.SerializationException("Только JSON-энкодер")
        json.encodeJsonElement(
            buildJsonObject {
                value?.regular?.let { put("regular", JsonPrimitive(it)) }
                value?.discount?.let { put("discount", JsonPrimitive(it)) }
                value?.quantityPrice?.let { put("cpd_promo_price", JsonPrimitive(it)) }
            }
        )
    }

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull
}

@Serializable internal data class LabelDto(val label: String? = null)
