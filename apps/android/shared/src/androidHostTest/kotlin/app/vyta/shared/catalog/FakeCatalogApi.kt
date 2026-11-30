package app.vyta.shared.catalog

import app.vyta.shared.food.Food
import kotlin.test.assertNotNull

internal class FakeCatalogApi : CatalogApi {
    var gtinAnswers = ArrayDeque<CatalogResult<GtinAnswer>>()
    var idsAnswer: (List<String>) -> CatalogResult<FoodsByIdsDto> = { CatalogResult.Success(FoodsByIdsDto()) }
    val gtinCalls = mutableListOf<Pair<String, String?>>()
    val idsCalls = mutableListOf<List<String>>()

    /** Runs while a code request is in flight (to simulate a sign-out or account switch meanwhile). */
    var beforeAnswer: suspend () -> Unit = {}

    override suspend fun byGtin(gtin14: String, etag: String?): CatalogResult<GtinAnswer> {
        gtinCalls += gtin14 to etag
        beforeAnswer()
        return gtinAnswers.removeFirstOrNull() ?: CatalogResult.Failure(CatalogError.Network)
    }

    override suspend fun byIds(ids: List<String>): CatalogResult<FoodsByIdsDto> {
        idsCalls += ids
        return idsAnswer(ids)
    }

    var searchAnswer: (String) -> CatalogResult<FoodSearchDto> = { CatalogResult.Failure(CatalogError.Network) }
    val searchCalls = mutableListOf<String>()

    override suspend fun search(
        query: String,
        limit: Int,
        cursor: String?,
    ): CatalogResult<FoodSearchDto> {
        searchCalls += query
        return searchAnswer(query)
    }
}

/** Caches a catalog answer as the signed-out test user (owner null) and returns the stored food. */
internal suspend fun CatalogRepository.store(
    food: CatalogFoodDto,
    etag: String?,
    owner: String? = null,
): Food = assertNotNull(cache(food, etag, owner))
