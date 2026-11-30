package app.vyta.shared.food

/** The stored state of an own food that decides its next status. */
data class StoredShare(
    val status: FoodStatus,
    val shareRequested: Boolean,
)

/**
 * Status of a user's own food after a save (ADR-0013). Mirrors the server's `derive_user_food_status`; both are tested
 * against `contracts/catalog/share-transitions.json`, so the status shown offline is the one the server will derive.
 */
object CatalogSharing {
    /**
     * @param stored the stored food, null for a new one
     * @param contentChanged gtin, name, brand or per-100 values differ from the stored ones
     * @param share the effective share flag after the save
     */
    fun deriveStatus(
        stored: StoredShare?,
        contentChanged: Boolean,
        share: Boolean,
    ): FoodStatus =
        when {
            stored == null -> if (share) FoodStatus.PENDING else FoodStatus.PRIVATE

            // A moderator's decision is sticky.
            stored.status == FoodStatus.HIDDEN -> FoodStatus.HIDDEN

            !share -> FoodStatus.PRIVATE

            stored.status == FoodStatus.PRIVATE || !stored.shareRequested || contentChanged -> FoodStatus.PENDING

            else -> stored.status
        }

    /** What a moderator reviews: a change of any of these sends a shared food back to review. */
    fun contentChanged(old: Food, new: Food): Boolean =
        old.gtin != new.gtin || old.name != new.name || old.brand != new.brand || old.per100 != new.per100
}
