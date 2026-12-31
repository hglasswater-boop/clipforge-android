package app.clipforge.ui

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class EditorGlyph(val path: String) {
    BACK("M19 12H5 M12 5L5 12L12 19"),
    START("M5 5V19 M19 5L9 12L19 19Z"),
    END("M19 5V19 M5 5L15 12L5 19Z"),
    LEFT("M15 5L7 12L15 19Z"),
    RIGHT("M9 5L17 12L9 19Z"),
    KEY("M14 3A6 6 0 1 1 10 13L4 19V22H7V19H10V16L14 12 M17 6A1 1 0 1 1 17 8A1 1 0 1 1 17 6"),
    FILM("M3 3H21V21H3Z M7 3V21 M17 3V21 M3 8H7 M3 16H7 M17 8H21 M17 16H21 M7 12H17"),
    BLACK("M3 5H21V19H3Z"),
    CUT("M6 4A3 3 0 1 1 6 10A3 3 0 1 1 6 4 M6 14A3 3 0 1 1 6 20A3 3 0 1 1 6 14 M8 9L21 20 M8 15L21 4"),
    SPLIT("M12 3V21 M2 12H9 M15 12H22 M6 9L9 12L6 15 M18 9L15 12L18 15"),
    TRASH("M3 6H21 M9 6V3H15V6 M6 6L7 21H17L18 6 M10 10V17 M14 10V17"),
    LINK("M10 8L13 5A4 4 0 0 1 19 11L16 14 M14 16L11 19A4 4 0 0 1 5 13L8 10 M9 15L15 9"),
    CONVERT("M13 3H4V21H13 M13 3L19 9H13Z M13 3V9 M12 15H22 M18 11L22 15L18 19"),
    INFO("M12 2A10 10 0 1 1 12 22A10 10 0 1 1 12 2 M12 11V17 M12 7V8"),
    SETTINGS("M12 2V5 M12 19V22 M2 12H5 M19 12H22 M5 5L7 7 M17 17L19 19 M5 19L7 17 M17 7L19 5 M12 5A7 7 0 1 1 12 19A7 7 0 1 1 12 5 M12 9A3 3 0 1 1 12 15A3 3 0 1 1 12 9"),
    MORE("M12 4V5 M12 11V12 M12 18V19"),
    FULLSCREEN("M3 9V3H9 M15 3H21V9 M21 15V21H15 M9 21H3V15"),
    ADD("M12 4V20 M4 12H20"),
    SAVE("M4 3H17L21 7V21H3V3Z M7 3V10H16V3 M7 21V15H17V21"),
    WAND("M3 19L15 7L19 11L7 23Z M7 2V8 M4 5H10 M19 1V5 M17 3H21"),
}

internal data class EditorAction(
    val label: String,
    val glyph: EditorGlyph,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val isSelected: Boolean = false,
    val seconds: Int? = null,
    val forward: Boolean? = null,
)

@Composable
internal fun EditorIcon(glyph: EditorGlyph, modifier: Modifier = Modifier.size(24.dp)) {
    val color = LocalContentColor.current
    val path = remember(glyph) { PathParser().parsePathString(glyph.path).toPath() }
    Canvas(modifier) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun EditorIconButton(
    action: EditorAction,
    modifier: Modifier = Modifier,
    minButtonWidthDp: Int = EDITOR_TOUCH_TARGET_DP,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .heightIn(min = EDITOR_TOUCH_TARGET_DP.dp)
            .widthIn(min = minButtonWidthDp.dp)
            .clip(shape)
            .background(if (action.isSelected) scheme.secondaryContainer else scheme.surfaceVariant)
            .border(1.dp, if (action.isSelected) scheme.primary else scheme.outlineVariant, shape)
            .combinedClickable(
                enabled = action.enabled,
                role = Role.Button,
                onLongClickLabel = "操作の説明",
                onLongClick = { Toast.makeText(context, action.label, Toast.LENGTH_SHORT).show() },
                onClick = action.onClick,
            )
            .semantics {
                contentDescription = action.label
                if (action.isSelected) selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.alpha(if (action.enabled) 1f else .38f), verticalAlignment = Alignment.CenterVertically) {
            if (action.forward == false) EditorIcon(EditorGlyph.LEFT, Modifier.size(12.dp))
            if (action.seconds != null) {
                Text(action.seconds.toString(), style = MaterialTheme.typography.labelLarge)
            } else {
                EditorIcon(action.glyph, Modifier.size(if (action.forward == null) 24.dp else 20.dp))
            }
            if (action.forward == true) EditorIcon(EditorGlyph.RIGHT, Modifier.size(12.dp))
        }
    }
}

@Composable
internal fun EditorToolbar(
    actions: List<EditorAction>,
    widthDp: Int,
    minButtonWidthDp: Int = EDITOR_TOUCH_TARGET_DP,
) {
    val columns = editorToolbarColumns(widthDp, actions.size, minButtonWidthDp)
    Column(verticalArrangement = Arrangement.spacedBy(EDITOR_BUTTON_GAP_DP.dp)) {
        actions.chunked(columns).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EDITOR_BUTTON_GAP_DP.dp)) {
                group.forEach { action ->
                    EditorIconButton(action, Modifier.weight(1f), minButtonWidthDp)
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
