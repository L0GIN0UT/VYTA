package app.vyta.shared.catalog

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.codePointLength
import app.vyta.shared.food.Food
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.ListedKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The catalog half of the search screen, shown as its own section below the local results. */
sealed interface CatalogSearchState {
    /** Nothing to ask the catalog: a short query, another tab, or no text yet. */
    data object Idle : CatalogSearchState

    data object Loading : CatalogSearchState

    /** Answer of the catalog; may be empty. The screen drops rows the local list already shows. */
    data class Results(
        val items: List<FoodListItem>,
    ) : CatalogSearchState

    /** No network: only saved foods are searched; the screen shows a quiet hint. */
    data object Offline : CatalogSearchState

    /** The server asked to slow down (429/503): no requests until the pause ends. */
    data object Paused : CatalogSearchState

    /** The request failed for another reason; the local results stand alone. */
    data object Failed : CatalogSearchState
}

/**
 * `GET /v1/foods/search` for the search screen. The first page only (20 rows); a 429 or 503 pauses further requests
 * for the time the server asked (30 s when it did not say). Tapping a row caches the food first ([open]), so
 * the card then opens from local data and the food can be logged offline.
 */
class RemoteFoodSearch(
    private val api: CatalogApi,
    private val catalog: CatalogRepository,
    private val clock: AppClock,
) {
    private val lock = Mutex()
    private var pausedUntil = 0L
    private val lastResults = mutableMapOf<String, CatalogFoodDto>()

    /** Emits [CatalogSearchState.Loading], then the outcome. [text] must already be a valid query. */
    fun search(text: String): Flow<CatalogSearchState> =
        flow {
            if (isPaused()) {
                emit(CatalogSearchState.Paused)
                return@flow
            }
            emit(CatalogSearchState.Loading)
            emit(
                when (val response = api.search(text, FIRST_PAGE_LIMIT)) {
                    is CatalogResult.Success -> results(response.value)
                    is CatalogResult.Failure -> failed(response.error)
                },
            )
        }

    /** Caches the tapped catalog food and returns it (or the user's own food with that id); null if unknown. */
    suspend fun open(foodId: String): Food? {
        val dto = lock.withLock { lastResults[foodId] } ?: return null
        return catalog.cache(dto, etag = null)
    }

    private suspend fun results(page: FoodSearchDto): CatalogSearchState {
        lock.withLock {
            lastResults.clear()
            page.foods.forEach { lastResults[it.id] = it }
        }
        return CatalogSearchState.Results(page.foods.map { it.toItem() })
    }

    private suspend fun failed(error: CatalogError): CatalogSearchState =
        when (error) {
            CatalogError.Network -> {
                CatalogSearchState.Offline
            }

            is CatalogError.RateLimited -> {
                pause(error.retryAfterSeconds)
                CatalogSearchState.Paused
            }

            is CatalogError.Unavailable -> {
                pause(error.retryAfterSeconds)
                CatalogSearchState.Paused
            }

            CatalogError.Unauthorized, CatalogError.Rejected, is CatalogError.Protocol -> {
                CatalogSearchState.Failed
            }
        }

    private suspend fun pause(retryAfterSeconds: Long?) {
        val millis = retryAfterSeconds?.times(MILLIS_PER_SECOND) ?: DEFAULT_PAUSE_MILLIS
        lock.withLock { pausedUntil = clock.nowMillis() + millis }
    }

    private suspend fun isPaused(): Boolean = lock.withLock { clock.nowMillis() < pausedUntil }

    companion object {
        const val FIRST_PAGE_LIMIT = 20
        const val DEFAULT_PAUSE_MILLIS = 30_000L
        private const val MILLIS_PER_SECOND = 1_000L
        const val MIN_QUERY_LENGTH = 2
        const val MAX_QUERY_LENGTH = 64

        /** The server accepts 2..64 characters after trimming; shorter or longer text is never sent. */
        fun isValidQuery(text: String): Boolean = text.trim().codePointLength() in MIN_QUERY_LENGTH..MAX_QUERY_LENGTH
    }
}

private fun CatalogFoodDto.toItem() =
    FoodListItem(
        id = id,
        kind = ListedKind.FOOD,
        name = name,
        brand = brand,
        kcalPer100 = per100.kcal,
        isFavorite = false,
        isCatalog = true,
        fromOpenFoodFacts = source == FoodSource.OFF.dbValue,
    )
