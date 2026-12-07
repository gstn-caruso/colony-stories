package com.colonystories.desktop.map

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.Rectangle
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.SettlerDress
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.colony.Colony.Placement
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.construction.RoomPlan
import com.colonystories.simulation.content.ContentCatalog.BuildingDefinition
import com.colonystories.simulation.economy.trade.TradeConflict.Raid
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldCalendar.Season
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.economy.Designations.StockFilter
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.economy.ReadEconomy.Plot
import com.colonystories.usecases.economy.ReadEconomy.PlotKind
import java.util.HashMap
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Proyecta casillas al espacio de pantalla y dibuja el estado capturado de la colonia. */
internal class MapPainter(
    private val art: PixelArt,
    private val small: BitmapFont,
    private val scenery: Boolean,
) {
    var centerX: Float = 32.5f
    var centerY: Float = 32.5f
    var tile: Float = 36f
    private var right = 0f
    private var bottom = 0f
    private var top = 0f
    private var focusX = 0f
    private var focusY = 0f
    private var worldWidth = 64
    private var worldHeight = 64
    private val colors: MutableMap<String, Color> = HashMap<String, Color>()

    fun layout(right: Float, bottom: Float, top: Float) {
        this.right = right
        this.bottom = bottom
        this.top = top
        focusX = right / 2 + (if (scenery) 75 else 0)
        focusY = (bottom + top) / 2 + (if (scenery) 6 else 0)
        if (!scenery) centerOn(centerX, centerY)
    }

    fun contains(x: Float, y: Float): Boolean {
        return x >= 0 && x < right && y >= bottom && y < top
    }

    fun reset(bounds: MapSnapshot) {
        worldWidth = bounds.width
        worldHeight = bounds.height
        tile = 36f
        centerOn(worldWidth / 2f + .5f, worldHeight / 2f + .5f)
    }

    fun pan(dx: Float, dy: Float) {
        centerOn(centerX + dx, centerY + dy)
    }

    fun setWorldSize(bounds: MapSnapshot?) {
        worldWidth = bounds!!.width
        worldHeight = bounds.height
        centerOn(centerX, centerY)
    }

    fun centerOn(x: Float, y: Float) {
        val halfWidth = min(right / (2 * tile), worldWidth / 2f)
        val halfHeight = min((top - bottom) / (2 * tile), worldHeight / 2f)
        centerX = Math.clamp(x, halfWidth, worldWidth - halfWidth)
        centerY = Math.clamp(y, halfHeight, worldHeight - halfHeight)
    }

    fun visibleCells(bounds: Rectangle) {
        bounds.set(
            centerX - focusX / tile,
            centerY + (bottom - focusY) / tile,
            right / tile,
            (top - bottom) / tile,
        )
    }

    fun cell(x: Float, y: Float): Cell {
        return Cell(
            floor(((x - focusX) / tile + centerX).toDouble()).toInt(),
            floor(((y - focusY) / tile + centerY).toDouble()).toInt(),
        )
    }

    private fun x(c: Cell?): Float {
        return Math.round(focusX + (c!!.x - centerX) * tile).toFloat()
    }

    private fun y(c: Cell): Float {
        return Math.round(focusY + (c.y - centerY) * tile).toFloat()
    }

    private fun color(hex: String): Color {
        return colors.computeIfAbsent(hex) { hex: kotlin.String? ->
            com.badlogic.gdx.graphics.Color.valueOf(hex)
        }
    }

    private fun rect(b: Batch, x: Float, y: Float, w: Float, h: Float, hex: String) {
        b.setColor(color(hex))
        b.draw(art.pixel, x, y, w, h)
    }

    private fun outline(b: Batch, c: Cell?, hex: String, line: Float) {
        val x = x(c)
        val y = y(c!!)
        rect(b, x, y, tile, line, hex)
        rect(b, x, y + tile - line, tile, line, hex)
        rect(b, x, y, line, tile, hex)
        rect(b, x + tile - line, y, line, tile, hex)
    }

    private fun sprite(b: Batch, tex: TextureRegion?, x: Float, y: Float, w: Float, h: Float, tint: Color = Color.WHITE) {
        b.setColor(tint)
        b.draw(tex, x, y, w, h)
    }

    fun draw(
        b: Batch,
        world: WorldSnapshot,
        economy: ReadEconomy.View,
        grid: Boolean,
        showRoofs: Boolean,
        selectedId: Long,
        interiorId: Long,
        selectedCell: Cell?,
    ) {
        val min = cell(-tile, bottom - 2 * tile)
        val max = cell(right + tile, top + tile)
        val colony = checkNotNull(world.colony)
        val map = world.map
        val calendar = world.calendar()
        val x0 = max(0, min.x)
        val y0 = max(0, min.y)
        val x1 = min(map.width - 1, max.x)
        val y1 = min(map.height - 1, max.y)
        val floors: MutableMap<Cell, Building> = HashMap<Cell, Building>()
        for (site in colony.buildings) {
            if (site.type.isFloor) floors.put(site.origin, site)
        }
        for (row in y0..y1) {
            for (col in x0..x1) {
                val c = Cell(col, row)
                val t = map.terrainAt(col, row)
                val noise: Int = variant(world.generationSeed, c)
                sprite(b, art.ground[t.ordinal][noise % 8], x(c), y(c), tile, tile)
                if (t == Terrain.WATER && col > 0 && map.terrainAt(col - 1, row) == Terrain.SAND) {
                    rect(b, x(c), y(c), 2f, tile, "b9ccb1")
                }
                if (
                    t == Terrain.WATER &&
                        col + 1 < map.width &&
                        map.terrainAt(col + 1, row) == Terrain.SAND
                ) {
                    rect(b, x(c) + tile - 2, y(c), 2f, tile, "b9ccb1")
                }
                val wear = map.groundWear[c]?.intensity ?: 0
                if (wear > 0) drawTrail(b, map, c, wear)
                val floor = floors.get(c)
                if (floor != null && floor.complete) drawPiece(b, floor.type, c, 0, Color.WHITE)
                if (grid) {
                    rect(b, x(c), y(c), tile, 1f, "26392c38")
                    rect(b, x(c), y(c), 1f, tile, "26392c38")
                }
                if (c == colony.army.yard) {
                    rect(b, x(c), y(c), tile, tile, "7997bd52")
                    outline(b, c, "a1c2ee", 2f)
                }
                val filter = economy.stockpileAt(c)
                if (filter != null) {
                    val tint =
                        when (filter) {
                            StockFilter.FOOD -> "97556977"
                            StockFilter.STONE -> "747c9c77"
                            else -> "426f6877"
                        }
                    rect(b, x(c), y(c), tile, tile, tint)
                    outline(
                        b,
                        c,
                        if (filter == StockFilter.STONE) "c5d0ed"
                        else if (filter == StockFilter.FOOD) "ebadb3" else "b3d1ab",
                        1f,
                    )
                }
            }
        }
        val graves = colony.population.deceased.values.filter { it.buriedOn != null }.mapTo(mutableSetOf()) { it.location }
        val remains = colony.population.deceased.values.filter { it.buriedOn == null }.mapTo(mutableSetOf()) { it.location }
        val hensByCell = colony.hens.groupBy { it.position }
        val settlersByCell = colony.colonists.groupBy { it.position }
        val raid = colony.tradeRelations.conflict.raid
        val soldiersByCell = raid?.soldiers.orEmpty().groupBy { it.position }
        val selectedEntityCell = colony.colonists.firstOrNull { it.id == selectedId }?.position
            ?: colony.hens.firstOrNull { it.id == selectedId }?.position
        val exteriorsByRow: MutableMap<Int, MutableList<Building>> =
            HashMap<Int, MutableList<Building>>()
        for (site in colony.buildings) {
            val origin = site.origin
            if (
                origin.x > x1 ||
                    origin.x + site.width() <= x0 ||
                    origin.y > y1 ||
                    origin.y + site.height() <= y0
            )
                continue
            if (!site.complete) {
                drawPlan(b, site)
            } else if (site.type.isFloor) {
                continue
            } else if (!site.type.hasRoof()) {
                if (site.type == BuildingType.CEMETERY) {
                    drawCemetery(b, site.layout(), Color.WHITE, graves)
                } else if (site.type == BuildingType.DOOR && colony.doors.getValue(site.id).open()) {
                    drawDoor(b, art.door, origin, site.rotation, Color.WHITE)
                } else {
                    drawPiece(b, site.type, origin, site.rotation, Color.WHITE)
                }
                if (site.needsRepair()) outline(b, origin, "f9a263", 3f)
            } else if (
                !showRoofs ||
                    site.id == interiorId ||
                (selectedEntityCell != null && selectedEntityCell in site.layout().footprint) ||
                site.layout().footprint.any { it in hensByCell || it in soldiersByCell }
            ) {
                drawInterior(b, site, floors, colony.doors.getValue(site.id))
            } else {
                // Sort exteriors with trees and people by the bottom edge of their footprint.
                val baseRow = max(y0, origin.y)
                exteriorsByRow
                    .computeIfAbsent(baseRow) { row: kotlin.Int? ->
                        java.util.ArrayList<Building>()
                    }
                    .add(site)
            }
        }
        for (row in y1 downTo y0) {
            val exteriors = exteriorsByRow.get(row)
            if (exteriors != null) {
                for (site in exteriors) drawExterior(b, site, colony.doors.getValue(site.id))
            }
            for (col in x0..x1) {
                val c = Cell(col, row)
                val tree = economy.treeAt(c)
                if (tree != null) {
                    val variant: Int = variant(world.generationSeed, c) % 9
                    val style = if (variant < 4) 0 else if (variant < 7) 1 else variant - 5
                    sprite(
                        b,
                        art.forest[style],
                        x(c) - tile * .13f,
                        y(c),
                        tile * 1.26f,
                        tile * 1.55f,
                    )
                    if (tree.marked) {
                        rect(b, x(c) + tile * .36f, y(c) + tile * .15f, tile * .32f, 4f, "ffcf72")
                        rect(b, x(c) + tile * .48f, y(c) + tile * .08f, 3f, tile * .24f, "ffcf72")
                    }
                }
                val bush = economy.bushAt(c)
                if (bush != null) {
                    sprite(b, art.bush, x(c) + tile * .03f, y(c), tile * .94f, tile * .7f)
                    if (bush.marked) outline(b, c, "ffcf72", 2f)
                }
                val rock = economy.rockAt(c)
                if (rock != null) {
                    sprite(b, art.boulder, x(c) + tile * .04f, y(c), tile * .92f, tile * .85f)
                    if (rock.marked) outline(b, c, "ffcf72", 2f)
                }
                val plot = economy.plotAt(c)
                if (plot != null) drawFoodPlot(b, c, plot, calendar.day.season)
                val pile = economy.pileAt(c)
                if (pile != null) {
                    sprite(
                        b,
                        art.pile(pile.resource),
                        x(c) + tile * .05f,
                        y(c),
                        tile * .9f,
                        tile * .72f,
                    )
                    if (!scenery && tile >= 30) {
                        small.setColor(Color.WHITE)
                        rect(b, x(c) + tile - 17, y(c), 18f, 16f, "2f4034df")
                        small.draw(b, pile.units.toString(), x(c) + tile - 16, y(c) + 14)
                    }
                }
                if (c in remains) sprite(b, art.shroud, x(c), y(c), tile, tile * .67f)
                val hens = hensByCell[c].orEmpty()
                for ((index, hen) in hens.withIndex()) {
                    if (hen.id == selectedId) outline(b, c, "ffdf93", 2f)
                    drawChicken(b, c, index, hens.size)
                }
                val settlers = settlersByCell[c].orEmpty()
                for ((index, p) in settlers.withIndex()) {
                    if (selectedId == p.id) outline(b, c, "ffdf93", 2f)
                    val offset = settlerOffset(index, settlers.size)
                    val dress = SettlerDress.forResident(colony, p.id, calendar.day.date)
                    sprite(
                        b,
                        art.settlerPortrait(p.gender, dress),
                        x(c) + tile * .12f + offset,
                        y(c) + tile * .05f,
                        tile * .77f,
                        tile,
                    )
                    val carried = economy.cargo(p.id)
                    if (carried.units > 0)
                        sprite(
                            b,
                            art.pile(checkNotNull(carried.resource)),
                            x(c) + tile * .45f + offset,
                            y(c) + tile * .15f,
                            tile * .52f,
                            tile * .4f,
                        )
                    if (p.job.action == ColonySnapshot.Action.REST && c == p.job.destination) {
                        small.setColor(color("f9e7b1"))
                        small.draw(b, "z", x(c) + tile * .73f, y(c) + tile * 1.04f)
                    }
                }
                val soldiers = soldiersByCell[c].orEmpty()
                for ((index, soldier) in soldiers.withIndex()) {
                    val sharing = soldiers.size > 1
                    val offset = if (sharing) -.04f + .52f * index else .12f
                    val width = if (sharing) .56f else .77f
                    val height = if (sharing) .85f else 1f
                    val tint = if (soldier.attacking) "ffb196" else "ffffff"
                    sprite(
                        b, art.valleySoldier(soldier.id), x(c) + tile * offset, y(c) + tile * .05f,
                        tile * width, tile * height, color(tint),
                    )
                }
            }
        }
        if (!scenery) {
            var dark = ((1 - calendar.daylight()) * .48).toFloat()
            if (calendar.day.rainMm > 0) dark += .10f
            if (dark > 0) {
                b.setColor(.10f, .15f, .29f, dark)
                b.draw(art.pixel, 0f, bottom, right, top - bottom)
            }
        }
        if (!scenery && !colony.dismantling.isEmpty()) {
            for (site in colony.buildings) {
                if (!colony.dismantling.containsKey(site.id)) continue
                for (cell in site.layout().footprint) outline(b, cell, "e18d61", 2f)
            }
        }
        if (selectedCell != null) outline(b, selectedCell, "ffdf93", 2f)
        if (!scenery) {
            for (site in colony.buildings) {
                if (site.id != raid?.postId && (site.type != BuildingType.TRADE_POST || site.condition > 0)) continue
                if (site.origin.x in x0..x1 && site.origin.y in y0..y1) drawTradePostStatus(b, site, raid)
            }
        }
        val conversation = colony.lastConversation
        if (!scenery && conversation != null && world.tick - conversation.tick < CHAT_MARKER_TICKS) {
            val position = colony.colonists.firstOrNull { it.id == conversation.initiatorId }?.position
            if (position != null && position.x in x0..x1 && position.y in y0..y1) {
                val settlers = settlersByCell.getValue(position)
                val index = settlers.indexOfFirst { it.id == conversation.initiatorId }
                val center = x(position) + tile * .5f + settlerOffset(index, settlers.size)
                drawChatMarker(b, center, y(position) + tile * 1.13f)
            }
        }
        b.setColor(Color.WHITE)
    }

    private fun drawTradePostStatus(b: Batch, site: Building, raid: Raid?) {
        val cell = site.origin
        val status = when {
            site.condition == 0 -> "Fuera de servicio"
            raid?.enteredAt == null -> "Movilización"
            raid.soldiers.any { it.attacking } -> "Ataque"
            raid.blocked -> "Paso bloqueado"
            else -> "Incursión"
        }
        val tint = if (status == "Movilización") "f6c16f" else "f67a66"
        outline(b, cell, tint, 2f)
        val barWidth = tile * .8f
        val healthWidth = barWidth * site.condition / ColonySnapshot.FULL_CONDITION
        rect(b, x(cell) + tile * .1f, y(cell) + 3f, barWidth, 4f, "34282b")
        rect(b, x(cell) + tile * .1f, y(cell) + 3f, healthWidth, 4f, tint)
        if (tile >= 30f) {
            small.setColor(color(tint))
            small.draw(b, status, x(cell), y(cell) + tile + 14f)
        }
    }

    private fun drawTrail(b: Batch, map: MapSnapshot, cell: Cell, intensity: Int) {
        val north = cell.plus(0, 1)
        val east = cell.plus(1, 0)
        var edges = 0
        if ((map.groundWear[north]?.intensity ?: 0) > 0) edges = edges or PixelArt.TRAIL_NORTH
        if ((map.groundWear[east]?.intensity ?: 0) > 0) edges = edges or PixelArt.TRAIL_EAST
        if ((map.groundWear[cell.plus(0, -1)]?.intensity ?: 0) > 0) edges = edges or PixelArt.TRAIL_SOUTH
        if ((map.groundWear[cell.plus(-1, 0)]?.intensity ?: 0) > 0) edges = edges or PixelArt.TRAIL_WEST
        val tint = when (intensity) {
            1 -> "8b754b58"
            2 -> "8b70448e"
            else -> "8e7041cd"
        }
        b.setColor(color(tint))
        val x = x(cell)
        val y = y(cell)
        b.draw(art.trails[edges], x, y, x(east) - x, y(north) - y)
    }

    private fun settlerOffset(index: Int, count: Int): Float =
        if (count > 1) tile * .22f * index / (count - 1) else 0f

    private fun drawChatMarker(b: Batch, center: Float, base: Float) {
        val unit = (tile / 32f).coerceIn(.75f, 1.5f)
        rect(b, center - 11 * unit, base, 22 * unit, 12 * unit, Theme.DARK)
        rect(b, center - 9 * unit, base + 2 * unit, 18 * unit, 8 * unit, Theme.WHITE)
        rect(b, center - 4 * unit, base - 3 * unit, 4 * unit, 5 * unit, Theme.DARK)
        for (dot in -1..1) {
            rect(b, center + (dot * 5 - 1) * unit, base + 5 * unit, 2 * unit, 2 * unit, Theme.DARK)
        }
    }

    private fun drawFoodPlot(b: Batch, c: Cell, plot: Plot, season: Season) {
        val x = x(c)
        val y = y(c)
        when (plot.kind) {
            PlotKind.VEGETABLE ->
                sprite(b, art.lettuces[if (plot.units > 0) 1 else 0], x, y, tile, tile)
            PlotKind.ORCHARD -> {
                val tree =
                    if (plot.units > 0) art.fruitingTree
                    else
                        when (season) {
                            Season.WINTER -> art.bareTree
                            Season.SPRING -> art.floweringTree
                            else -> art.appleTree
                        }
                sprite(b, tree, x, y, tile, tile * 1.35f)
            }

            PlotKind.COOP -> {
                if (plot.units > 0)
                    sprite(b, art.eggs, x + tile * .07f, y + tile * .12f, tile * .52f, tile * .43f)
            }
        }
    }

    private fun drawPlan(b: Batch, site: Building) {
        val layout = site.layout()
        for (c in layout.footprint) {
            rect(b, x(c), y(c), tile, tile, "476e7599")
            outline(b, c, "cbe3c39a", 1f)
        }
        for (c in layout.walls) rect(
            b,
            x(c) + tile * .15f,
            y(c) + tile * .15f,
            tile * .7f,
            tile * .7f,
            "d3ddbd66",
        )
        if (!site.type.hasRoof())
            drawPiece(b, site.type, site.origin, site.rotation, color("b4dbd1a0"))
        if (layout.door != null) outline(b, layout.door, "ffe5a2", 3f)
    }

    private fun drawExterior(b: Batch, site: Building, door: DoorState) {
        val tint = when (site.type) {
            BuildingType.FAMILY_HOME -> color("efd0bb")
            BuildingType.SCHOOL -> color("bccee8")
            BuildingType.REPAIR_WORKSHOP -> color("e9be86")
            else -> Color.WHITE
        }
        buildingSprite(b, site.type, site.origin, site.rotation, tint, site.definition)
        if (!scenery) outline(b, site.layout().door, if (door.open()) "a8ca99" else "b58f6e", 2f)
        if (site.needsRepair()) outline(b, site.layout().door, "f9a263", 3f)
    }

    private fun buildingSprite(
        b: Batch,
        type: BuildingType,
        origin: Cell?,
        rotation: Int,
        tint: Color,
        definition: BuildingDefinition,
    ) {
        b.setColor(tint)
        b.draw(
            art.building(type, rotation),
            x(origin),
            y(origin!!),
            (if (rotation % 2 == 0) definition.width else definition.height) * tile,
            (if (rotation % 2 == 0) definition.height else definition.width) * tile,
        )
    }

    private fun drawCemetery(b: Batch, layout: BuildingType.Layout, tint: Color, occupied: Set<Cell>) {
        b.setColor(tint)
        for (cell in layout.inside) b.draw(art.stoneFloor, x(cell), y(cell), tile, tile)
        for (cell in layout.blocked) b.draw(if (cell in occupied) art.headstone else art.emptyGrave, x(cell), y(cell), tile, tile)
    }

    private fun drawPiece(
        b: Batch,
        type: BuildingType?,
        origin: Cell?,
        rotation: Int,
        tint: Color,
    ) {
        b.setColor(tint)
        when (type) {
            BuildingType.CEMETERY -> drawCemetery(b, type.layout(checkNotNull(origin), rotation), tint, emptySet())
            BuildingType.WALL -> b.draw(art.wall, x(origin), y(origin!!), tile, tile)
            BuildingType.DOOR -> drawDoor(b, art.closedDoor, origin, rotation, tint)
            BuildingType.WOOD_FLOOR -> b.draw(art.floor, x(origin), y(origin!!), tile, tile)
            BuildingType.STONE_FLOOR -> b.draw(art.stoneFloor, x(origin), y(origin!!), tile, tile)
            BuildingType.TRADE_POST -> b.draw(art.tradePost, x(origin), y(origin!!), tile, tile)
            BuildingType.BED -> {
                val centerX = x(origin) + type.width(rotation) * tile / 2
                val centerY = y(origin!!) + type.height(rotation) * tile / 2
                val width = tile * .9f
                val height = tile * 2
                b.draw(
                    art.berth,
                    centerX - width / 2,
                    centerY - height / 2,
                    width / 2,
                    height / 2,
                    width,
                    height,
                    1f,
                    1f,
                    90f * rotation,
                )
            }

            else -> throw IllegalArgumentException("Pieza de construcción desconocida")
        }
    }

    private fun drawDoor(
        b: Batch,
        texture: TextureRegion?,
        door: Cell?,
        rotation: Int,
        tint: Color,
    ) {
        b.setColor(tint)
        b.draw(texture, x(door), y(door!!), tile / 2, tile / 2, tile, tile, 1f, 1f, 90f * rotation)
    }

    private fun drawInterior(
        b: Batch,
        site: Building,
        floors: MutableMap<Cell, Building>,
        doorState: DoorState,
    ) {
        val layout = site.layout()
        for (c in layout.footprint) {
            val floor = floors.get(c)
            if (floor == null) sprite(b, art.floor, x(c), y(c), tile, tile)
            else if (floor.complete) drawPiece(b, floor.type, c, 0, Color.WHITE)
            else drawPlan(b, floor)
        }
        for (c in layout.walls) sprite(b, art.wall, x(c), y(c), tile, tile)
        val door = layout.door
        drawDoor(
            b,
            if (doorState.open()) art.door else art.closedDoor,
            door,
            site.rotation,
            Color.WHITE,
        )
        if (site.type == BuildingType.CABIN || site.type == BuildingType.FAMILY_HOME) {
            val beds = if (site.type == BuildingType.FAMILY_HOME) layout.inside.take(Population.FAMILY_PLACES) else layout.inside
            for (c in beds) sprite(
                b,
                art.berth,
                x(c) + tile * .15f,
                y(c) + tile * .1f,
                tile * .7f,
                tile * .85f,
            )
        }
        if (site.type == BuildingType.SCHOOL) {
            for ((index, seat) in layout.inside.withIndex()) {
                val inset = if (index == 0) .12f else .22f
                rect(b, x(seat) + tile * inset, y(seat) + tile * .32f, tile * (1 - 2 * inset), tile * .32f, "6f4b35")
                rect(b, x(seat) + tile * inset, y(seat) + tile * .51f, tile * (1 - 2 * inset), tile * .13f, "b7946b")
            }
        }
        if (site.needsRepair()) outline(b, door, "f9a263", 3f)
    }

    private fun drawChicken(b: Batch, cell: Cell, index: Int, count: Int) {
        val offset = if (count == 1) .25f else .05f + .4f * index / (count - 1)
        sprite(b, art.hen, x(cell) + tile * offset, y(cell) + tile * .27f, tile * .50f, tile * .44f)
    }

    fun preview(b: Batch, type: BuildingType, origin: Cell, rotation: Int, placement: Placement, definition: BuildingDefinition) {
        val layout = type.layout(origin, rotation, definition)
        val valid = placement.valid()
        val fill = if (valid) "d2e8a84d" else "dc947a55"
        val edge = if (valid) "fff4ccb3" else "ffc0a8cc"
        for (c in layout.footprint) {
            rect(b, x(c), y(c), tile, tile, fill)
        }
        val tint = color(if (valid) "ffffffad" else "eda08783")
        if (type.hasRoof()) buildingSprite(b, type, origin, rotation, tint, definition)
        else drawPiece(b, type, origin, rotation, tint)
        for (c in layout.footprint) outline(b, c, edge, 1f)
        if (layout.door != null) outline(b, layout.door, "fff2a2", 4f)
        if (layout.approach != null) outline(b, layout.approach, "fff2a2", 2f)
        if (!valid) outline(b, placement.problem, "b03c33", 4f)
        b.setColor(Color.WHITE)
    }

    fun roomPreview(
        b: Batch,
        room: RoomPlan,
        door: Cell?,
        bounds: MapSnapshot?,
        placement: Placement?,
    ) {
        val valid = placement == null || placement.valid()
        for (cell in room.perimeter()) {
            if (!bounds!!.contains(cell.x, cell.y)) continue
            rect(b, x(cell), y(cell), tile, tile, if (valid) "638c8177" else "dc947a77")
            outline(b, cell, if (valid) "cbe3c3" else "ffc0a8", 2f)
        }
        if (door != null && room.doorRotation(door) >= 0) {
            drawPiece(b, BuildingType.DOOR, door, room.doorRotation(door), Color.WHITE)
            outline(b, door, "ffe5a2", 3f)
        }
        if (!valid) outline(b, placement.problem, "b03c33", 4f)
        b.setColor(Color.WHITE)
    }

    fun tracePreview(b: Batch, type: BuildingType, trace: Colony.Trace) {
        val valid = trace.placement.valid()
        val tint = color(if (valid) "ffffffad" else "eda08783")
        val min = cell(-tile, bottom - tile)
        val max = cell(right + tile, top + tile)
        for (cell in trace.cells) {
            if (cell.x < min.x || cell.x > max.x || cell.y < min.y || cell.y > max.y) continue
            drawPiece(b, type, cell, 0, tint)
            outline(b, cell, if (valid) "cbe3c3" else "ffc0a8", 2f)
        }
        if (!valid) outline(b, trace.placement.problem, "b03c33", 4f)
        b.setColor(Color.WHITE)
    }

    fun traceAnchor(b: Batch, cell: Cell) {
        outline(b, cell, "ffdf93", 3f)
        b.setColor(Color.WHITE)
    }

    fun selection(b: Batch, a: Cell, end: Cell, bounds: MapSnapshot?, clearing: Boolean) {
        val tint = if (clearing) "d991744d" else "e7dba04d"
        val edge = if (clearing) "f0af98" else "ede7ad"
        for (row in max(0, min(a.y, end.y))..min(bounds!!.height - 1, max(a.y, end.y))) {
            for (col in max(0, min(a.x, end.x))..min(bounds.width - 1, max(a.x, end.x))) {
                val c = Cell(col, row)
                rect(b, x(c), y(c), tile, tile, tint)
                outline(b, c, edge, 1f)
            }
        }
        b.setColor(Color.WHITE)
    }

    companion object {
        private const val CHAT_MARKER_TICKS = 20
        private fun variant(seed: Long, c: Cell): Int {
            var hash = seed.toInt() xor c.x * 73856093 xor c.y * 19349663
            hash = hash xor (hash ushr 13)
            return hash and Int.MAX_VALUE
        }
    }
}
