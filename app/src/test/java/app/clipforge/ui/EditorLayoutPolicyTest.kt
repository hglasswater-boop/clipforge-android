package app.clipforge.ui

import org.junit.Assert.*
import org.junit.Test

class EditorLayoutPolicyTest {
    @Test fun transportUsesOneRowOnlyWhenTargetsFit() {
        assertEquals(8, editorToolbarColumns(400, 8))
        assertEquals(8, editorToolbarColumns(384, 8))
        assertEquals(4, editorToolbarColumns(360, 8))
        assertEquals(6, editorToolbarColumns(360, 6))
        assertEquals(3, editorToolbarColumns(240, 6))
        assertEquals(5, editorToolbarColumns(240, 5))
        assertEquals(3, editorToolbarColumns(239, 5))
    }

    @Test fun toolbarTargetsNeverShrinkBelow48Dp() {
        for (width in 240..600) for (count in listOf(5, 6, 8)) {
            assertTrue(width / editorToolbarColumns(width, count) >= 48)
        }
    }

    @Test fun previewFitsTallScreensAndStaysUsableOnShortScreens() {
        assertEquals(200, editorPreviewHeight(780, 400, 1f))
        assertEquals(152, editorPreviewHeight(780, 360, 1f))
        assertEquals(120, editorPreviewHeight(520, 360, 1f))
        assertEquals(120, editorPreviewHeight(780, 360, 2f))
    }

    @Test fun saveAvailabilityDependsOnlyOnCurrentMode() {
        assertTrue(EditorToolMode.CUT.canSave(1, 0))
        assertFalse(EditorToolMode.CUT.canSave(0, 1))
        assertTrue(EditorToolMode.SPLIT.canSave(0, 1))
        assertFalse(EditorToolMode.SPLIT.canSave(1, 0))
    }
}
