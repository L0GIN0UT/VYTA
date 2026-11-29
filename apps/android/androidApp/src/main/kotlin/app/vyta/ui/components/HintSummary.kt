package app.vyta.ui.components

private const val SEPARATOR = ", "

/**
 * Joins [items] for a space-limited hint ("Вчера: Овсянка 250 г, банан, ещё 2"). When they do not fit [maxLength]
 * characters, whole trailing items are dropped and replaced by [more] (given the number of dropped items); an item
 * is never cut in the middle, so "250 г" cannot turn into "25". At least the first item is always kept.
 */
fun summarizeItems(
    items: List<String>,
    maxLength: Int,
    more: (Int) -> String,
): String {
    val all = items.joinToString(SEPARATOR)
    if (all.length <= maxLength || items.size < 2) return all
    val candidates =
        (items.size - 1 downTo 1).map { kept ->
            items.take(kept).joinToString(SEPARATOR) + SEPARATOR +
                more(items.size - kept)
        }
    // The last candidate keeps only the first item: it is the answer even when it alone is too long.
    return candidates.firstOrNull { it.length <= maxLength } ?: candidates.last()
}
