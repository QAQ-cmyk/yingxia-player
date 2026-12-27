package cn.yingxia.player

import cn.yingxia.player.core.*
import org.junit.Assert.assertEquals
import org.junit.Test

class PortraitGestureTest {
    @Test fun verticalSwitchKeepsHorizontalSeekAndEdgeControls() {
        assertEquals(GestureMode.SWITCH_VIDEO, chooseDrag(4f, 90f, 10f, true, true, true))
        assertEquals(GestureMode.PENDING, chooseDrag(4f, 90f, 10f, false, true, true))
        assertEquals(GestureMode.SEEK, chooseDrag(90f, 10f, 10f, true, true, true))
        assertEquals(GestureMode.BRIGHTNESS, chooseDrag(0f, 90f, 10f, true, true, false))
        assertEquals(GestureMode.VOLUME, chooseDrag(0f, 90f, 10f, true, false, false))
    }

    @Test fun switchRequiresDeliberateVerticalMotion() {
        assertEquals(0, swipeStep(0f, 111f, 800, 2f))
        assertEquals(0, swipeStep(0f, 150f, 1600, 2f))
        assertEquals(0, swipeStep(200f, -200f, 1600, 2f))
        assertEquals(1, swipeStep(10f, -180f, 1600, 2f))
        assertEquals(-1, swipeStep(10f, 180f, 1600, 2f))
    }
}
