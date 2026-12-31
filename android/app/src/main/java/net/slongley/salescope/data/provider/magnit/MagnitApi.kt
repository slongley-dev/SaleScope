package net.slongley.salescope.data.provider.magnit

import kotlinx.serialization.Serializable
import net.slongley.salescope.data.provider.retailerRetrofit
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.DetailParameter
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
    retailerRetrofit(baseUrl).create(MagnitApi::class.java)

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
