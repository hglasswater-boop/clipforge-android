package app.clipforge.ui

internal fun editorToolbarColumns(widthDp: Int, count: Int): Int {
    val capacity = (widthDp / 48).coerceIn(1, count)
    return if (capacity == count) count else minOf(capacity, (count + 1) / 2)
}

internal fun editorPreviewHeight(heightDp: Int, widthDp: Int, fontScale: Float): Int {
    val extraRows = listOf(8, 6, 5).sumOf { count ->
        val columns = editorToolbarColumns(widthDp, count)
        ((count + columns - 1) / columns - 1) * 48
    }
    val textAllowance = ((fontScale - 1f).coerceAtLeast(0f) * 100).toInt()
    return (heightDp - 580 - extraRows - textAllowance).coerceIn(120, 240)
}

internal enum class EditorToolMode {
    CUT, SPLIT;

    fun canSave(rangeCount: Int, splitCount: Int): Boolean =
        if (this == CUT) rangeCount > 0 else splitCount > 0
}
