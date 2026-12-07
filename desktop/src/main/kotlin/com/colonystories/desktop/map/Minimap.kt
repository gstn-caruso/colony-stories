package com.colonystories.desktop.map

import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.utils.Disposable
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot

internal class Minimap(private val camera: MapPainter, private val pixel: TextureRegion?) :
    Actor(), Disposable {
    private val visible = Rectangle()
    private var world: WorldSnapshot? = null
    private var terrain: MapSnapshot? = null
    private var trees: Set<Cell> = emptySet()
    private var background: Texture? = null

    init {
        addListener(
            object : InputListener() {
                override fun touchDown(
                    event: InputEvent?,
                    x: Float,
                    y: Float,
                    pointer: Int,
                    button: Int,
                ): Boolean {
                    if (button != Input.Buttons.LEFT || terrain == null) return false
                    navigate(x, y)
                    return true
                }

                override fun touchDragged(event: InputEvent?, x: Float, y: Float, pointer: Int) {
                    navigate(x, y)
                }
            }
        )
    }

    private fun navigate(x: Float, y: Float) {
        camera.centerOn(x * terrain!!.width / getWidth(), y * terrain!!.height / getHeight())
    }

    fun show(snapshot: WorldSnapshot) {
        world = snapshot
        val currentTrees = checkNotNull(snapshot.colony).trees.keys
        if (snapshot.map == terrain && currentTrees.equals(trees)) return
        terrain = snapshot.map
        trees = currentTrees
        val pixels = Pixmap(terrain!!.width, terrain!!.height, Pixmap.Format.RGBA8888)
        try {
            for (y in 0..<terrain!!.height) {
                for (x in 0..<terrain!!.width) {
                    val color =
                        when (terrain!!.terrainAt(x, y)) {
                            Terrain.WATER -> 0x476d72ff
                            Terrain.SAND -> -0x4e5f8801
                            Terrain.GRASS -> 0x687e51ff
                            Terrain.SOIL -> -0x6a7ca801
                            Terrain.STONE -> -0x716f7b01
                        }
                    pixels.drawPixel(x, terrain!!.height - 1 - y, color)
                }
            }
            for (tree in trees) pixels.drawPixel(tree.x, terrain!!.height - 1 - tree.y, 0x3c553cff)
            if (
                background == null ||
                    background!!.width != pixels.width ||
                    background!!.height != pixels.height
            ) {
                dispose()
                background = Texture(pixels)
                background!!.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            } else {
                background!!.draw(pixels, 0, 0)
            }
        } finally {
            pixels.dispose()
        }
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        if (background == null) return
        val x = this.x
        val y = this.y
        val width = this.width
        val height = this.height
        val cellWidth = width / terrain!!.width
        val cellHeight = height / terrain!!.height
        batch.setColor(Color.WHITE)
        batch.draw(background, x, y, width, height)
        val colony = checkNotNull(world?.colony)
        for (site in colony.buildings) {
            batch.setColor(
                if (site.complete)
                    when (site.type) {
                        BuildingType.CABIN, BuildingType.FAMILY_HOME -> CABIN
                        BuildingType.CEMETERY, BuildingType.SCHOOL -> DEPOT
                        BuildingType.DEPOT -> DEPOT
                        BuildingType.COOP -> COOP
                        BuildingType.TRADE_POST, BuildingType.REPAIR_WORKSHOP -> TRADE_POST
                        BuildingType.WALL,
                        BuildingType.DOOR,
                        BuildingType.BED,
                        BuildingType.WOOD_FLOOR -> CABIN
                        BuildingType.STONE_FLOOR -> DEPOT
                        BuildingType.DIRT_FLOOR -> DIRT
                    }
                else PLAN
            )
            batch.draw(
                pixel,
                x + site.origin.x * cellWidth,
                y + site.origin.y * cellHeight,
                site.width() * cellWidth,
                site.height() * cellHeight,
            )
        }

        batch.setColor(PERSON)
        for (person in colony.colonists) {
            batch.draw(
                pixel,
                x + (person.position.x + .5f) * cellWidth - 1.5f,
                y + (person.position.y + .5f) * cellHeight - 1.5f,
                3f,
                3f,
            )
        }
        batch.setColor(RAIDER)
        for (soldier in colony.tradeRelations.conflict.raid?.soldiers.orEmpty()) {
            batch.draw(
                pixel,
                x + (soldier.position.x + .5f) * cellWidth - 2f,
                y + (soldier.position.y + .5f) * cellHeight - 2f,
                4f,
                4f,
            )
        }

        camera.visibleCells(visible)
        val left = Math.clamp(visible.x * cellWidth, 0f, width - 1)
        val right = Math.clamp((visible.x + visible.width) * cellWidth, left + 1, width)
        val bottom = Math.clamp(visible.y * cellHeight, 0f, height - 1)
        val top = Math.clamp((visible.y + visible.height) * cellHeight, bottom + 1, height)
        batch.setColor(CAMERA)
        batch.draw(pixel, x + left, y + bottom, right - left, 1f)
        batch.draw(pixel, x + left, y + top - 1, right - left, 1f)
        batch.draw(pixel, x + left, y + bottom, 1f, top - bottom)
        batch.draw(pixel, x + right - 1, y + bottom, 1f, top - bottom)
        batch.setColor(Color.WHITE)
    }

    override fun dispose() {
        if (background != null) background!!.dispose()
    }

    companion object {
        private val CAMERA: Color? = Color.valueOf("ead8a2")
        private val PERSON: Color? = Color.valueOf("fff5d2")
        private val RAIDER: Color = Color.valueOf("f67a66")
        private val CABIN: Color? = Color.valueOf("c7825d")
        private val DEPOT: Color? = Color.valueOf("a3b5b1")
        private val DIRT: Color = Color.valueOf("987353")
        private val COOP: Color? = Color.valueOf("c6a168")
        private val TRADE_POST: Color? = Color.valueOf("6db3ae")
        private val PLAN: Color? = Color.valueOf("7faaa7")
    }
}
