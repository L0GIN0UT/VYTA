package app.vyta.shared.presentation.profile

/**
 * The arithmetic of drag-to-reorder for a vertical list of rows of possibly different heights, kept apart from the UI
 * so it can be tested: where a dragged row would land, how far every other row has to give way, and the resulting
 * order. Distances are in any one unit (pixels in practice); [gap] is the space between neighbouring rows.
 */
object ReorderMath {
    /**
     * The slot the dragged row is over. Row [from] was lifted at its own place and moved by [dragOffset]; it is over
     * the slot whose span (row plus half of the gaps around it) contains the middle of the dragged row. Clamped to
     * the list, so dragging far past an end still means "first" or "last".
     */
    fun targetIndex(
        heights: List<Float>,
        gap: Float,
        from: Int,
        dragOffset: Float,
    ): Int {
        if (heights.isEmpty() || from !in heights.indices) return from
        val tops = tops(heights, gap)
        val centre = tops[from] + heights[from] / 2 + dragOffset
        var target = 0
        for (index in heights.indices) {
            val spanStart = tops[index] - gap / 2
            if (centre >= spanStart) target = index
        }
        return target
    }

    /**
     * How far row [index] is pushed (positive = down) to make room while the dragged row [from] hovers over [to]:
     * rows between the two slots move by one dragged row and gap, towards the slot it left.
     */
    fun shiftOf(
        index: Int,
        from: Int,
        to: Int,
        heights: List<Float>,
        gap: Float,
    ): Float {
        if (index == from || from !in heights.indices) return 0f
        val step = heights[from] + gap
        return when {
            from < to && index in (from + 1)..to -> -step
            from > to && index in to until from -> step
            else -> 0f
        }
    }

    /** [keys] with [key] taken out and put at [index]; unchanged for an unknown key, the same slot or a bad index. */
    fun moved(
        keys: List<String>,
        key: String,
        index: Int,
    ): List<String> {
        val from = keys.indexOf(key)
        if (from < 0 || index !in keys.indices || index == from) return keys
        return keys.toMutableList().apply { add(index, removeAt(from)) }
    }

    /** Where slot [index] starts, measured from the top of the first row. */
    fun slotTop(
        heights: List<Float>,
        gap: Float,
        index: Int,
    ): Float = tops(heights, gap).getOrElse(index) { 0f }

    private fun tops(heights: List<Float>, gap: Float): List<Float> {
        var top = 0f
        return heights.map { height ->
            val current = top
            top += height + gap
            current
        }
    }
}
