package app.clipforge.ui

import kotlin.math.roundToInt

internal const val EDITOR_BUTTON_GAP_DP = 4
internal const val EDITOR_TOUCH_TARGET_DP = 48

internal fun editorTransportMinWidth(fontScale: Float): Int =
    (32 * fontScale).roundToInt().coerceIn(32, EDITOR_TOUCH_TARGET_DP)

internal fun editorToolbarColumns(
    widthDp: Int,
    count: Int,
    minButtonWidthDp: Int = EDITOR_TOUCH_TARGET_DP,
): Int {
    val capacity = ((widthDp + EDITOR_BUTTON_GAP_DP) / (minButtonWidthDp + EDITOR_BUTTON_GAP_DP)).coerceIn(1, count)
    return if (capacity == count) count else minOf(capacity, (count + 1) / 2)
}

internal fun editorPreviewHeight(heightDp: Int, widthDp: Int, fontScale: Float): Int {
    val extraRows = listOf(8, 6, 5).sumOf { count ->
        val minimumWidth = if (count == 8) editorTransportMinWidth(fontScale) else EDITOR_TOUCH_TARGET_DP
        val columns = editorToolbarColumns(widthDp, count, minimumWidth)
        ((count + columns - 1) / columns - 1) * (EDITOR_TOUCH_TARGET_DP + EDITOR_BUTTON_GAP_DP)
    }
    val textAllowance = ((fontScale - 1f).coerceAtLeast(0f) * 100).toInt()
    return (heightDp - 580 - extraRows - textAllowance).coerceIn(120, 240)
}

internal enum class EditorToolMode {
    CUT, SPLIT;

    fun canSave(rangeCount: Int, splitCount: Int): Boolean =
        if (this == CUT) rangeCount > 0 else splitCount > 0
}
