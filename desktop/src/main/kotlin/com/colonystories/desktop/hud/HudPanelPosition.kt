package com.colonystories.desktop.hud

import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.scenes.scene2d.Actor

/** Keeps the heading near the same place as its panel grows or the viewport resizes. */
internal class HudPanelPosition(private var horizontal: Float, private var vertical: Float) {
    fun place(panel: Actor, bounds: Rectangle) {
        val left = clampLeft(panel, bounds, bounds.x + horizontal * bounds.width)
        val top = clampTop(panel, bounds, bounds.y + vertical * bounds.height)
        panel.setPosition(left, top - panel.height)
    }

    fun move(panel: Actor, bounds: Rectangle, x: Float, topY: Float) {
        val left = clampLeft(panel, bounds, x)
        val top = clampTop(panel, bounds, topY)
        if (bounds.width > panel.width) horizontal = (left - bounds.x) / bounds.width
        if (bounds.height > panel.height) vertical = (top - bounds.y) / bounds.height
        panel.setPosition(left, top - panel.height)
    }

    private fun clampLeft(panel: Actor, bounds: Rectangle, x: Float) =
        x.coerceIn(bounds.x, bounds.x + (bounds.width - panel.width).coerceAtLeast(0f))

    private fun clampTop(panel: Actor, bounds: Rectangle, y: Float) =
        y.coerceIn(bounds.y + panel.height, bounds.y + maxOf(bounds.height, panel.height))
}
