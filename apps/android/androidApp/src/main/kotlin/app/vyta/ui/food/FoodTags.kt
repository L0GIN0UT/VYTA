package app.vyta.ui.food

import app.vyta.shared.presentation.food.ManualFoodField

/** Test tags of the food screens; tests look nodes up by these or by resource text, never by literal Russian. */
object FoodTags {
    const val CONTEXT_CHIP = "search_context_chip"
    const val QUICK_ADD = "search_quick_add"
    const val CONTEXT_DONE = "search_context_done"

    const val SEARCH_FIELD = "search_field"
    const val SEARCH_LIST = "search_list"
    const val SEARCH_ROW = "search_row"
    const val SEARCH_MANUAL = "search_manual"
    const val SEARCH_EVERYWHERE = "search_everywhere"
    const val PRODUCT_RECORD = "product_record"
    const val PRODUCT_QUANTITY = "product_quantity"
    const val PRODUCT_REMAINING = "product_remaining"
    const val PRODUCT_DAY = "product_day"
    const val PRODUCT_DETAILS = "product_details"
    const val PRODUCT_NOT_FOUND = "product_not_found"
    const val PRODUCT_UNAVAILABLE = "product_unavailable"
    const val MANUAL_SAVE = "manual_save"
    const val MANUAL_SCREEN = "manual_screen"
    const val MANUAL_SHARE_SWITCH = "manual_share_switch"
    const val SOURCE_CHIP = "source_chip"
    const val SOURCE_LINE = "source_line"
    const val OFF_ATTRIBUTION = "off_attribution"
    const val MEDIAN_HOW = "median_how"
    const val REVIEW_NOTE = "review_note"
    const val SHARE_CARD = "share_card"
    const val SHARE_STATUS = "share_status"
    const val SHARE_ACTION = "share_action"
    const val SHARE_EDIT = "share_edit"
    const val SHARE_DIALOG = "share_dialog"
    const val SEARCH_CATALOG = "search_catalog"
    const val SEARCH_CATALOG_ROW = "search_catalog_row"
    const val SEARCH_CATALOG_SKELETON = "search_catalog_skeleton"

    fun tab(index: Int) = "search_tab_$index"

    fun unit(id: String?) = "product_unit_${id ?: "g"}"

    fun slot(key: String) = "product_slot_$key"

    fun field(field: ManualFoodField) = "manual_field_${field.name.lowercase()}"
}
