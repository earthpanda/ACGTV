package com.earthpanda.acgtv

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class GridBoundaryPolicyTest {
    @Test fun lastLoadedRowIsABoundaryEvenIfMorePagesExist() {
        assertTrue(GridBoundaryPolicy.blocked(17, 18, 6, KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse(GridBoundaryPolicy.blocked(11, 18, 6, KeyEvent.KEYCODE_DPAD_DOWN))
    }
    @Test fun incompleteLastRowAndHorizontalEdgesAreRecognized() {
        assertTrue(GridBoundaryPolicy.blocked(18, 19, 6, KeyEvent.KEYCODE_DPAD_DOWN))
        assertTrue(GridBoundaryPolicy.blocked(18, 19, 6, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(GridBoundaryPolicy.blocked(5, 19, 6, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(GridBoundaryPolicy.blocked(6, 19, 6, KeyEvent.KEYCODE_DPAD_LEFT))
    }
    @Test fun fourColumnDirectoriesUseTheirOwnBoundaries() {
        assertTrue(GridBoundaryPolicy.blocked(8, 9, 4, KeyEvent.KEYCODE_DPAD_DOWN))
        assertTrue(GridBoundaryPolicy.blocked(3, 9, 4, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(GridBoundaryPolicy.blocked(2, 9, 4, KeyEvent.KEYCODE_DPAD_UP))
        assertFalse(GridBoundaryPolicy.blocked(5, 9, 4, KeyEvent.KEYCODE_DPAD_DOWN))
    }
    @Test fun emptyAndInvalidPositionsDoNotCreateFocusTargets() {
        assertFalse(GridBoundaryPolicy.blocked(0, 0, 6, KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse(GridBoundaryPolicy.blocked(-1, 5, 6, KeyEvent.KEYCODE_DPAD_UP))
        assertFalse(GridBoundaryPolicy.blocked(5, 5, 6, KeyEvent.KEYCODE_DPAD_RIGHT))
    }
}
