package app.vyta.ui.food

import app.vyta.shared.presentation.food.ManualFoodField

/** Test tags of the food screens; tests look nodes up by these or by resource text, never by literal Russian. */
object FoodTags {
    const val SEARCH_FIELD = "search_field"
    const val SEARCH_LIST = "search_list"
    const val SEARCH_ROW = "search_row"
    const val SEARCH_MANUAL = "search_manual"
    const val PRODUCT_RECORD = "product_record"
    const val PRODUCT_QUANTITY = "product_quantity"
    const val PRODUCT_NOT_FOUND = "product_not_found"
    const val PRODUCT_UNAVAILABLE = "product_unavailable"
    const val MANUAL_SAVE = "manual_save"
    const val MANUAL_SCREEN = "manual_screen"

    fun tab(index: Int) = "search_tab_$index"

    fun unit(id: String?) = "product_unit_${id ?: "g"}"

    fun slot(key: String) = "product_slot_$key"

    fun field(field: ManualFoodField) = "manual_field_${field.name.lowercase()}"
}
