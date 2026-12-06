package com.colonystories.desktop.hud

import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.scenes.scene2d.Actor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class HudPanelPositionTest {
    @Test
    fun movingAndResizingKeepsTheHeadingInThePlayableArea() {
        val position = HudPanelPosition(1f, 1f)
        val panel = Actor().apply { setSize(300f, 200f) }
        val bounds = Rectangle(10f, 60f, 1000f, 600f)

        position.move(panel, bounds, 410f, 540f)
        panel.height = 350f
        position.place(panel, bounds)
        assertEquals(410f, panel.x)
        assertEquals(540f, panel.top)

        val smaller = Rectangle(10f, 60f, 500f, 300f)
        panel.height = 250f
        position.place(panel, smaller)
        assertEquals(210f, panel.x)
        assertEquals(310f, panel.top)

        position.move(panel, smaller, -200f, 700f)
        assertEquals(10f, panel.x)
        assertEquals(360f, panel.top)
    }
}
