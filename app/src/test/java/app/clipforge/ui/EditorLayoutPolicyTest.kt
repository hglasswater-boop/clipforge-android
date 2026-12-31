package app.clipforge.ui

import org.junit.Assert.*
import org.junit.Test

class EditorLayoutPolicyTest {
    @Test fun otherToolbarsUseOneRowOnlyWhenTargetsFit() {
        assertEquals(6, editorToolbarColumns(360, 6))
        assertEquals(3, editorToolbarColumns(240, 6))
        assertEquals(5, editorToolbarColumns(256, 5))
        assertEquals(3, editorToolbarColumns(255, 5))
        assertEquals(6, editorToolbarColumns(308, 6))
        assertEquals(3, editorToolbarColumns(307, 6))
    }

    @Test fun transportFitsOnNormalPhonesInOneRow() {
        val minimum = editorTransportMinWidth(1f)
        assertEquals(32, minimum)
        for (width in listOf(284, 312, 352, 360, 384, 400, 412)) {
            assertEquals(8, editorToolbarColumns(width, 8, minimum))
        }
        assertEquals(4, editorToolbarColumns(283, 8, minimum))
        assertEquals(48, editorTransportMinWidth(2f))
        assertEquals(4, editorToolbarColumns(352, 8, editorTransportMinWidth(2f)))
        assertEquals(8, editorToolbarColumns(352, 8, editorTransportMinWidth(1.2f)))
    }

    @Test fun toolbarTargetsNeverShrinkBelow48Dp() {
        for (width in 240..600) for (count in listOf(5, 6, 8)) {
            val columns = editorToolbarColumns(width, count)
            assertTrue((width - (columns - 1) * 4) / columns >= 48)
        }
    }

    @Test fun previewFitsTallScreensAndStaysUsableOnShortScreens() {
        assertEquals(200, editorPreviewHeight(780, 412, 1f))
        assertEquals(200, editorPreviewHeight(780, 411, 1f))
        assertEquals(200, editorPreviewHeight(780, 360, 1f))
        assertEquals(200, editorPreviewHeight(780, 400, 1f))
        assertEquals(200, editorPreviewHeight(780, 352, 1f))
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
