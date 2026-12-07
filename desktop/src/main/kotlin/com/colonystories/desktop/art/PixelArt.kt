package com.colonystories.desktop.art

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.GdxRuntimeException
import com.colonystories.simulation.colony.ColonySnapshot.Gender
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.map.Terrain
import com.colonystories.usecases.economy.ReadEconomy.Goods
import java.util.EnumMap
import java.util.Random
import kotlin.math.max
import kotlin.math.sqrt

/** Shared atlas of procedural art and optional, locally installed Cute Fantasy sprites. */
internal class PixelArt : Disposable {
    internal enum class CommandIcon {
        INSPECT,
        CHOP,
        STOCK,
        BUILD,
        CLEAR,
        HARVEST,
        PLANT,
        QUARRY,
        GRID,
        ROOF,
    }

    private val atlas = Pixmap(512, 512, Pixmap.Format.RGBA8888)
    private val texture = Texture(atlas)
    private val buildings = EnumMap<BuildingType, Array<TextureRegion>>(BuildingType::class.java)
    private var nextX = 0
    private var nextY = 0
    private var rowHeight = 0
    private var cuteFantasyLoaded = false
    val ground: Array<Array<TextureRegion>>
    val trails: Array<TextureRegion>
    val forest: Array<TextureRegion>
    private val settlers: Map<SettlerDress, Map<Gender, TextureRegion>>
    private val valleySoldiers: Map<Gender, TextureRegion>

    fun settlerPortrait(gender: Gender, dress: SettlerDress): TextureRegion = settlers.getValue(dress).getValue(gender)

    fun valleySoldier(id: Long): TextureRegion = valleySoldiers.getValue(Gender.forFounder(id))
    val lettuces: Array<TextureRegion>
    val commands: EnumMap<CommandIcon, TextureRegion> =
        EnumMap<CommandIcon, TextureRegion>(CommandIcon::class.java)
    val logs: TextureRegion
    val berries: TextureRegion
    val bush: TextureRegion
    val wall: TextureRegion
    val floor: TextureRegion
    val dirtFloor: TextureRegion
    val door: TextureRegion
    val closedDoor: TextureRegion
    val berth: TextureRegion
    val emblem: TextureRegion
    val pixel: TextureRegion
    val appleTree: TextureRegion
    val floweringTree: TextureRegion
    val fruitingTree: TextureRegion
    val bareTree: TextureRegion
    val hen: TextureRegion
    val eggs: TextureRegion
    val stones: TextureRegion
    val boulder: TextureRegion
    val stoneFloor: TextureRegion
    val tradePost: TextureRegion
    val headstone: TextureRegion
    val emptyGrave: TextureRegion
    val shroud: TextureRegion
    val storageIcon: TextureRegion

    private val alliedUniform = Uniform("324b76", "527eb9", "f1d17c")
    private val opposingUniform = Uniform("812d36", "c75156", "f7aa83")

    init {
        ground =
            Array(Terrain.entries.size) { index ->
                val terrain = Terrain.entries[index]
                val local = localTile(terrain)
                Array(8) { variant -> local ?: tile(terrain, variant) }
            }
        forest = arrayOf(conifer(false), conifer(true), broadleaf(false), broadleaf(true))
        settlers = buildMap {
            for (age in SettlerDress.ages) {
                val civilian = SettlerDress(age, false)
                put(civilian, Gender.entries.associateWith { ageSprite(it, civilian) })
                if (age >= 18) {
                    val uniform = SettlerDress(age, true)
                    put(uniform, Gender.entries.associateWith { ageSprite(it, uniform) })
                }
            }
        }
        valleySoldiers = listOf(Gender.FEMININE, Gender.MASCULINE).associateWith { finish(soldier(it, opposingUniform)) }
        emptyGrave = finish(Canvas(20, 20).apply {
            oval(3, 9, 14, 9, "69513c")
            oval(4, 8, 13, 8, "a78964")
            box(6, 10, 7, 1, "bf9f73")
        })
        headstone = finish(Canvas(20, 20).apply {
            oval(2, 12, 15, 6, "625443")
            box(5, 5, 10, 10, "586466")
            box(6, 3, 8, 11, "bac2ae")
            box(7, 2, 6, 2, "d9dcc5")
            box(7, 7, 5, 1, "788782")
            box(8, 9, 3, 1, "788782")
            box(4, 14, 12, 2, "899687")
            box(13, 15, 2, 2, "e9b46e")
        })
        shroud = finish(Canvas(18, 12).apply {
            oval(1, 5, 16, 6, "555544")
            oval(2, 3, 14, 6, "d1c9ad")
            box(5, 4, 1, 4, "978c72")
            box(11, 4, 1, 4, "978c72")
        })
        logs = wood()
        berries = berries()
        bush = bush()
        wall = timber()
        floor = boards()
        dirtFloor = packedDirt()
        stoneFloor = paving()
        tradePost = marketStall()
        stones = stone(false)
        storageIcon = localSprite("Outdoor decoration/Chest.png", 0, 0, 16, 16) ?: logs
        boulder = stone(true)
        door = entrance()
        closedDoor = closedDoor()
        berth = bed()
        for (type in BuildingType.ROOFED) {
            val sprite = when (type) {
                BuildingType.FAMILY_HOME -> BuildingType.CABIN
                BuildingType.REPAIR_WORKSHOP -> BuildingType.COOP
                BuildingType.SCHOOL -> BuildingType.DEPOT
                else -> type
            }
            buildings[type] = if (sprite in buildings) buildings.getValue(sprite) else loadBuilding(sprite)
        }
        lettuces = arrayOf(lettuce(false), lettuce(true))
        appleTree = appleTree(false, false, false)
        floweringTree = appleTree(true, false, false)
        fruitingTree = appleTree(false, true, false)
        bareTree = appleTree(false, false, true)
        hen = hen()
        eggs = eggs()
        emblem = forest[0]
        for (icon in CommandIcon.entries) commands.put(icon, commandIcon(icon))
        trails = Array(16, ::trail)
        val canvas = Canvas(1, 1)
        canvas.box(0, 0, 1, 1, "ffffff")
        pixel = finish(canvas)
        texture.draw(atlas, 0, 0)
        texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        atlas.dispose()
    }

    fun pile(resource: Goods): TextureRegion {
        return when (resource) {
            Goods.FOOD -> berries
            Goods.WOOD -> logs
            Goods.STONE -> stones
        }
    }

    fun building(type: BuildingType, rotation: Int): TextureRegion {
        return buildings.getValue(type)[rotation]
    }

    fun blueprintSprite(type: BuildingType): TextureRegion = when (type) {
        BuildingType.CABIN, BuildingType.DEPOT, BuildingType.COOP, BuildingType.FAMILY_HOME,
        BuildingType.SCHOOL, BuildingType.REPAIR_WORKSHOP -> building(type, 0)
        BuildingType.CEMETERY -> headstone
        BuildingType.WALL -> wall
        BuildingType.DOOR -> closedDoor
        BuildingType.BED -> berth
        BuildingType.DIRT_FLOOR -> dirtFloor
        BuildingType.WOOD_FLOOR -> floor
        BuildingType.STONE_FLOOR -> stoneFloor
        BuildingType.TRADE_POST -> tradePost
    }

    private fun loadBuilding(type: BuildingType): Array<TextureRegion> {
        val name = type.name.lowercase()
        val sheet = Texture(Gdx.files.classpath("buildings/" + name + ".png"))
        sheet.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        // The four turns sit left to right in square frames, with the footprint at the top left.
        val frame: Int = max(type.width, type.height) * BUILDING_PIXELS_PER_TILE
        return Array(4) { rotation ->
            val width: Int = type.width(rotation) * BUILDING_PIXELS_PER_TILE
            val height: Int = type.height(rotation) * BUILDING_PIXELS_PER_TILE
            TextureRegion(sheet, rotation * frame, 0, width, height)
        }
    }

    fun usesCuteFantasy(): Boolean {
        return cuteFantasyLoaded
    }

    private fun localTile(terrain: Terrain): TextureRegion? {
        val name =
            when (terrain) {
                Terrain.GRASS -> "Grass_Middle"
                Terrain.SOIL -> "Path_Middle"
                Terrain.WATER -> "Water_Middle"
                else -> null
            }
        return if (name == null) null else localSprite("Tiles/" + name + ".png", 0, 0, 16, 16)
    }

    private fun localSprite(path: String, x: Int, y: Int, width: Int, height: Int): TextureRegion? {
        val file = Gdx.files.local("assets-local/cute-fantasy/" + path)
        if (!file.exists()) return null
        val source: Pixmap
        try {
            source = Pixmap(file)
        } catch (failure: GdxRuntimeException) {
            Gdx.app.log("PixelArt", "No se pudo cargar el asset local: " + path)
            return null
        }
        try {
            if (x + width > source.width || y + height > source.height) {
                Gdx.app.log("PixelArt", "Recorte incompatible con el asset local: " + path)
                return null
            }
            val sprite = Canvas(width, height)
            sprite.map.setBlending(Pixmap.Blending.None)
            sprite.map.drawPixmap(source, 0, 0, x, y, width, height)
            val region = finish(sprite)
            cuteFantasyLoaded = true
            return region
        } finally {
            source.dispose()
        }
    }

    private class Canvas(width: Int, height: Int) {
        val map: Pixmap

        init {
            map = Pixmap(width, height, Pixmap.Format.RGBA8888)
        }

        fun box(x: Int, y: Int, w: Int, h: Int, rgb: String) {
            map.setColor(Color.valueOf(rgb))
            map.fillRectangle(x, y, w, h)
        }

        fun line(vararg points: Int) {
            var i = 2
            while (i < points.size) {
                map.drawLine(points[i - 2], points[i - 1], points[i], points[i + 1])
                i += 2
            }
        }

        fun oval(x: Int, y: Int, w: Int, h: Int, color: String) {
            for (row in 0..<h) {
                val dy = (row + 0.5) * 2 / h - 1
                val span = max(1, Math.round(w * sqrt(1 - dy * dy)).toInt())
                box(x + (w - span) / 2, y + row, span, 1, color)
            }
        }

        fun bough(
            center: Int,
            y: Int,
            rows: Int,
            halfWidth: Int,
            shade: String,
            mid: String,
            light: String,
        ) {
            for (i in 0..<rows) {
                val half = (i + 1) * halfWidth / rows
                box(center - half, y + i, half * 2 + 1, 1, shade)
                if (i + 2 < rows) {
                    box(center - half, y + i, half + 1, 1, mid)
                    if (half > 2) box(center - half + 1, y + i, half / 2, 1, light)
                }
            }
        }
    }

    private fun commandIcon(icon: CommandIcon): TextureRegion {
        val c = Canvas(22, 22)
        c.map.setColor(Color.WHITE)
        when (icon) {
            CommandIcon.INSPECT -> {
                c.map.drawCircle(9, 9, 5)
                c.line(13, 13, 18, 18)
                c.line(14, 13, 19, 18)
            }

            CommandIcon.CHOP -> {
                c.line(5, 18, 16, 5, 19, 7, 8, 20, 5, 18)
                c.line(16, 5, 12, 3, 8, 4, 5, 8, 7, 12, 11, 11)
            }

            CommandIcon.STOCK -> {
                c.line(3, 6, 11, 3, 19, 6, 19, 15, 11, 19, 3, 15, 3, 6, 11, 10, 19, 6)
                c.line(11, 10, 11, 19)
            }

            CommandIcon.BUILD -> {
                c.line(3, 10, 11, 3, 19, 10)
                c.line(5, 9, 5, 18, 17, 18, 17, 9)
                c.line(9, 18, 9, 13, 13, 13, 13, 18)
            }

            CommandIcon.CLEAR -> {
                c.line(3, 13, 13, 3, 19, 9, 10, 18, 8, 18, 3, 13)
                c.line(8, 8, 14, 14)
                c.line(10, 18, 20, 18)
            }

            CommandIcon.HARVEST -> {
                c.line(11, 10, 12, 4, 16, 3)
                c.map.drawCircle(8, 12, 4)
                c.map.drawCircle(15, 13, 3)
                c.map.drawCircle(11, 17, 3)
            }

            CommandIcon.PLANT -> {
                c.line(3, 18, 19, 18)
                c.line(11, 18, 11, 8, 15, 4, 19, 4, 18, 8, 14, 11, 11, 11)
                c.line(11, 14, 7, 13, 4, 10, 3, 6, 7, 7, 10, 10, 11, 13)
            }

            CommandIcon.QUARRY -> {
                c.line(4, 16, 6, 10, 10, 8, 14, 10, 17, 15, 15, 18, 6, 18, 4, 16)
                c.line(10, 8, 10, 4, 15, 3, 19, 6)
                c.line(14, 10, 15, 6)
            }

            CommandIcon.GRID -> {
                c.map.drawRectangle(3, 3, 16, 16)
                c.line(10, 3, 10, 18)
                c.line(3, 10, 18, 10)
            }

            CommandIcon.ROOF -> c.line(2, 12, 6, 5, 16, 5, 20, 12, 2, 12)
        }
        return finish(c)
    }

    private fun lettuce(ripe: Boolean): TextureRegion {
        val c = Canvas(24, 24)
        c.box(1, 3, 22, 18, "836449")
        var row = 5
        while (row < 20) {
            c.box(2, row + 3, 20, 2, "5b422f")
            var leaf = 5
            while (leaf < 21) {
                c.oval(
                    leaf - (if (ripe) 2 else 1),
                    row - 1,
                    if (ripe) 6 else 4,
                    if (ripe) 5 else 3,
                    "426646",
                )
                c.oval(leaf, row - 1, if (ripe) 4 else 2, 3, "b2c570")
                leaf += 7
            }
            row += 6
        }
        return finish(c)
    }

    private fun appleTree(flowering: Boolean, fruiting: Boolean, bare: Boolean): TextureRegion {
        val c = Canvas(24, 32)
        c.oval(4, 26, 17, 5, "2e4339a0")
        c.box(10, 12, 4, 17, "76503d")
        c.box(12, 14, 2, 15, "aa7950")
        c.map.setColor(Color.valueOf("76503d"))
        c.line(11, 24, 5, 13, 5, 7)
        c.line(12, 19, 17, 11, 19, 5)
        c.line(12, 14, 10, 5, 12, 1)
        if (!bare) {
            c.oval(1, 5, 16, 17, "47643d")
            c.oval(9, 6, 14, 15, "4c6a44")
            c.oval(4, 2, 17, 13, "718a50")
            c.oval(7, 3, 10, 8, "8f9d5b")
        }
        if (flowering || fruiting) {
            val color = if (flowering) "f8d4cc" else "d57457"
            c.oval(4, 11, 3, 3, color)
            c.oval(10, 5, 3, 3, color)
            c.oval(11, 14, 3, 3, color)
            c.oval(17, 10, 3, 3, color)
        }
        return finish(c)
    }

    private fun hen(): TextureRegion {
        val local = localSprite("Animals/Chicken/Chicken.png", 10, 10, 13, 14)
        if (local != null) return local
        val c = Canvas(16, 14)
        c.oval(1, 10, 13, 3, "2e433990")
        c.box(6, 9, 1, 4, "d88b51")
        c.box(9, 9, 1, 4, "d88b51")
        c.oval(2, 4, 11, 7, "cfb48f")
        c.oval(8, 2, 6, 6, "f5dfb7")
        c.oval(4, 5, 6, 4, "e9cc9b")
        c.box(9, 1, 3, 2, "b95344")
        c.box(12, 4, 1, 1, "302e29")
        c.box(14, 5, 2, 1, "eeb65e")
        return finish(c)
    }

    private fun eggs(): TextureRegion {
        val c = Canvas(16, 13)
        c.oval(1, 4, 14, 8, "af8858")
        c.oval(4, 3, 4, 6, "fbdfb1")
        c.oval(8, 2, 4, 6, "f7e7c9")
        c.oval(9, 6, 4, 5, "edc6a0")
        return finish(c)
    }

    private fun finish(canvas: Canvas): TextureRegion {
        val sprite = canvas.map
        val width = sprite.width
        val height = sprite.height
        val packedWidth = width + 2
        val packedHeight = height + 2
        if (nextX + packedWidth > atlas.width) {
            nextY += rowHeight
            nextX = 0
            rowHeight = 0
        }
        check(nextY + packedHeight <= atlas.height) { "Atlas lleno" }
        val x = nextX + 1
        val y = nextY + 1
        atlas.drawPixmap(sprite, x, y)
        // Repeat edge texels so scaled viewports cannot sample neighboring sprites.
        atlas.drawPixmap(sprite, x, y - 1, 0, 0, width, 1)
        atlas.drawPixmap(sprite, x, y + height, 0, height - 1, width, 1)
        atlas.drawPixmap(sprite, x - 1, y, 0, 0, 1, height)
        atlas.drawPixmap(sprite, x + width, y, width - 1, 0, 1, height)
        atlas.drawPixel(x - 1, y - 1, sprite.getPixel(0, 0))
        atlas.drawPixel(x + width, y - 1, sprite.getPixel(width - 1, 0))
        atlas.drawPixel(x - 1, y + height, sprite.getPixel(0, height - 1))
        atlas.drawPixel(x + width, y + height, sprite.getPixel(width - 1, height - 1))
        sprite.dispose()
        val region = TextureRegion(texture, x, y, width, height)
        nextX += packedWidth
        rowHeight = max(rowHeight, packedHeight)
        return region
    }

    private fun tile(terrain: Terrain, variant: Int): TextureRegion {
        val c = Canvas(24, 24)
        val random = Random(351L * variant + terrain.ordinal)
        val colors: Array<String> =
            when (terrain) {
                Terrain.WATER -> arrayOf<String>("548b89", "679c95", "4f8584")
                Terrain.SAND -> arrayOf<String>("c7b77f", "d8c992", "bbaa75")
                Terrain.SOIL -> arrayOf<String>("a5a06a", "bbb17b", "959360")
                Terrain.STONE -> arrayOf<String>("858e7f", "a5ac94", "747e73")
                Terrain.GRASS -> arrayOf<String>("94a769", "abba79", "849c62")
            }
        c.box(0, 0, 24, 24, colors[0])
        for (i in 0..11) {
            val x = random.nextInt(24)
            val y = random.nextInt(24)
            c.box(
                x,
                y,
                if (terrain == Terrain.WATER) 3 + random.nextInt(4) else 1 + random.nextInt(3),
                1,
                colors[1 + i % 2],
            )
        }
        if (terrain == Terrain.GRASS && variant % 3 == 0) {
            c.box(9, 12, 3, 1, "6f8b59")
            c.box(8, 10, 1, 2, "78905a")
            c.box(10, 9, 1, 3, "82975e")
            if (variant == 6) c.box(10, 8, 2, 2, "ece0a5")
        }
        return finish(c)
    }

    private fun trail(edges: Int): TextureRegion {
        val c = Canvas(16, 16)
        c.map.setBlending(Pixmap.Blending.None)
        if (edges == 0) {
            c.oval(4, 7, 3, 5, "ffffffc8")
            c.oval(9, 4, 3, 5, "ffffffe8")
            c.box(4, 11, 2, 1, "ffffff90")
            c.box(10, 3, 2, 1, "ffffff90")
        } else {
            val edge = "ffffff90"
            val center = "ffffffe8"
            c.oval(3, 3, 10, 10, edge)
            if (edges and TRAIL_NORTH != 0) c.box(5, 0, 6, 8, edge)
            if (edges and TRAIL_EAST != 0) c.box(8, 5, 8, 6, edge)
            if (edges and TRAIL_SOUTH != 0) c.box(5, 8, 6, 8, edge)
            if (edges and TRAIL_WEST != 0) c.box(0, 5, 8, 6, edge)
            c.oval(4, 4, 8, 8, center)
            if (edges and TRAIL_NORTH != 0) c.box(6, 0, 4, 8, center)
            if (edges and TRAIL_EAST != 0) c.box(8, 6, 8, 4, center)
            if (edges and TRAIL_SOUTH != 0) c.box(6, 8, 4, 8, center)
            if (edges and TRAIL_WEST != 0) c.box(0, 6, 8, 4, center)
            c.box(5, 8, 2, 1, "ffffff9a")
            c.box(8, 5, 2, 1, "ffffffad")
            c.box(8, 9, 3, 1, "ffffffb8")
        }
        return finish(c)
    }

    private fun conifer(blue: Boolean): TextureRegion {
        val c = Canvas(30, 39)
        c.oval(3, 31, 25, 7, "455c465e")
        c.box(13, 24, 5, 12, "504c35")
        c.box(14, 25, 2, 10, "877348")
        val dark = if (blue) "2d5448" else "345442"
        val mid = if (blue) "437866" else "526f49"
        val light = if (blue) "628b6b" else "708752"
        c.bough(15, 11, 19, 14, dark, mid, light)
        c.bough(14, 5, 16, 11, dark, mid, light)
        c.bough(15, 0, 13, 7, dark, mid, light)
        return finish(c)
    }

    private fun broadleaf(gold: Boolean): TextureRegion {
        val local =
            if (gold) localSprite("Outdoor decoration/Oak_Tree_Small.png", 37, 3, 23, 34)
            else localSprite("Outdoor decoration/Oak_Tree.png", 11, 9, 41, 63)
        if (local != null) return local
        val c = Canvas(31, 36)
        val dark = if (gold) "68703e" else "3c6247"
        val mid = if (gold) "a1a451" else "6f914e"
        val top = if (gold) "c5bd68" else "9aad60"
        c.oval(3, 28, 27, 7, "41584166")
        c.box(13, 18, 5, 15, "5a5037")
        c.box(14, 25, 2, 7, "97744a")
        c.oval(1, 7, 29, 19, dark)
        c.oval(4, 3, 21, 18, mid)
        c.oval(1, 10, 13, 12, mid)
        c.oval(12, 8, 16, 14, mid)
        c.oval(7, 1, 14, 12, top)
        c.oval(2, 9, 9, 7, top)
        c.box(18, 12, 4, 2, top)
        c.box(11, 20, 4, 2, dark)
        return finish(c)
    }

    private fun civilian(gender: Gender): Canvas {
        val c = Canvas(18, 23)
        c.oval(1, 18, 16, 4, "37483980")
        c.box(5, 15, 8, 6, "3d443d")
        c.box(4, 20, 4, 2, "514437")
        c.box(10, 20, 4, 2, "514437")
        c.box(3, 12, 2, 4, "d69f75")
        c.box(13, 12, 2, 4, "edbd8c")
        when (gender) {
            Gender.MASCULINE -> {
                c.box(4, 9, 10, 8, "345e68")
                c.box(5, 10, 7, 5, "61929a")
                c.box(5, 15, 7, 2, "735840")
                c.box(6, 3, 7, 7, "e6b689")
                c.box(5, 4, 2, 4, "855d42")
                c.box(11, 6, 1, 2, "514437")
                c.box(4, 2, 10, 3, "82643f")
                c.box(6, 0, 6, 3, "b49059")
                c.box(7, 4, 8, 1, "634d33")
            }
            Gender.FEMININE -> {
                c.box(5, 9, 8, 7, "a4773f")
                c.box(4, 15, 10, 4, "a4773f")
                c.box(6, 11, 6, 7, "d8b76b")
                c.box(5, 3, 8, 6, "e6b689")
                c.box(4, 2, 8, 3, "674535")
                c.box(4, 4, 2, 5, "674535")
                c.box(3, 7, 2, 6, "89553d")
                c.box(3, 12, 2, 1, "e4bc6d")
                c.box(11, 5, 1, 2, "514437")
            }
            Gender.NON_BINARY -> {
                c.box(4, 9, 10, 9, "515477")
                c.box(6, 12, 7, 5, "8285a5")
                c.box(5, 9, 7, 2, "d8aa6f")
                c.box(7, 10, 2, 5, "d8aa6f")
                c.box(6, 3, 7, 6, "e6b689")
                c.box(5, 3, 2, 4, "513b36")
                c.box(5, 2, 8, 2, "78604d")
                c.box(7, 0, 4, 2, "78604d")
                c.box(11, 5, 1, 2, "514437")
            }
        }
        return c
    }

    private fun child(gender: Gender): Canvas {
        val c = Canvas(18, 23)
        c.oval(3, 19, 12, 3, "37483980")
        c.box(6, 17, 2, 4, "655649")
        c.box(10, 17, 2, 4, "655649")
        c.box(6, 14, 6, 4, "e6b689")
        c.box(5, 8, 8, 6, "edbd8c")
        c.box(11, 10, 1, 2, "514437")
        when (gender) {
            Gender.MASCULINE -> {
                c.box(5, 13, 8, 4, "527445")
                c.box(6, 13, 6, 2, "97ad61")
                c.box(4, 14, 2, 3, "a2794c")
                c.box(5, 7, 7, 2, "63472f")
                c.box(7, 6, 3, 2, "926545")
            }
            Gender.FEMININE -> {
                c.box(6, 13, 6, 3, "755781")
                c.box(5, 16, 8, 3, "755781")
                c.box(7, 14, 4, 4, "b397c0")
                c.box(5, 7, 8, 2, "553d36")
                c.box(4, 8, 2, 6, "765442")
                c.box(12, 8, 2, 5, "765442")
                c.box(4, 12, 2, 1, "d8b4d5")
                c.box(12, 11, 2, 1, "d8b4d5")
            }
            Gender.NON_BINARY -> {
                c.box(5, 13, 8, 5, "6a623d")
                c.box(6, 13, 6, 3, "c9a253")
                c.box(9, 15, 1, 2, "f1d588")
                c.box(5, 8, 2, 4, "504243")
                c.box(6, 6, 6, 3, "6e5652")
                c.box(8, 5, 2, 2, "6e5652")
            }
        }
        return c
    }

    private fun ageSprite(gender: Gender, look: SettlerDress): TextureRegion {
        val age = look.age
        val source = when {
            look.military -> soldier(gender, alliedUniform)
            age < 13 -> child(gender)
            else -> civilian(gender)
        }
        val result = Canvas(18, 23)
        val hair = if (look.military || gender == Gender.MASCULINE) 5 else 4
        if (age >= 35) source.box(hair, 5, 1, 1, "ac9980")
        if (age >= 50) source.box(hair, 5, 2, 3, "b6afa1")
        if (age >= 65) source.box(hair - 1, 4, 3, 3, "d0cdba")
        if (age >= 75) source.box(hair, 3, 5, 2, "dad8cc")
        if (age >= 85) source.box(hair - 1, 4, 4, 4, "eee8d6")

        val height = when (age) {
            0 -> 8
            1 -> 10
            3 -> 12
            6 -> 15
            10 -> 17
            13 -> 19
            16, 65 -> 21
            75 -> 20
            85 -> 18
            else -> 22
        }
        val child = age < 13
        val headTop = if (child) 5 else 0
        val shoulders = if (child) 13 else 10
        val headHeight = if (child) minOf(height - 3, 7) else 10
        val width = if (child) minOf(18, height + 4) else 18
        val lean = when (age) { 65 -> 1; 75, 85 -> 2; else -> 0 }
        val top = 22 - height
        val left = (18 - width) / 2
        result.map.setFilter(Pixmap.Filter.NearestNeighbour)
        result.map.drawPixmap(source.map, 0, headTop, 18, shoulders - headTop, left + lean, top, width, headHeight)
        if (age == 0) {
            result.oval(4, 17, 10, 5, "c7bd99")
            result.box(6, 17, 6, 2, "f1e4c4")
        } else {
            result.map.drawPixmap(source.map, 0, shoulders, 18, 23 - shoulders, left, top + headHeight, width, height - headHeight)
        }
        if (age >= 75 && !look.military) {
            result.box(14, 14, 2, 1, "8c7450")
            result.box(15, 15, 1, 7, "715d43")
        }
        source.map.dispose()
        return finish(result)
    }

    private fun wood(): TextureRegion {
        val c = Canvas(20, 15)
        c.oval(0, 8, 20, 7, "41514165")
        for (i in 0..2) {
            val x = if (i == 2) 5 else 2 + i * 6
            val y = if (i == 2) 1 else 6
            c.box(x, y, 10, 6, "624b35")
            c.box(x + 1, y, 8, 2, "a77a49")
            c.box(x + 8, y + 1, 3, 4, "dbad6b")
            c.box(x + 9, y + 2, 1, 2, "a67845")
        }
        return finish(c)
    }

    private data class Uniform(val coat: String, val facing: String, val emblem: String)

    private fun soldier(gender: Gender, uniform: Uniform): Canvas {
        val c = Canvas(18, 23)
        c.oval(1, 19, 16, 4, "34363780")
        c.box(5, 15, 8, 7, "323a45")
        c.box(5, 19, 3, 3, "58606a")
        c.box(11, 19, 3, 3, "58606a")
        c.box(4, 9, 11, 8, uniform.coat)
        c.box(8, 10, 6, 5, uniform.facing)
        c.box(5, 5, 8, 5, "d5a47e")
        c.box(11, 7, 1, 2, "433235")
        when (gender) {
            Gender.FEMININE -> {
                c.box(6, 1, 6, 2, "a7b0bc")
                c.box(4, 3, 10, 3, "64717f")
                c.box(4, 5, 3, 5, "523d3b")
                c.box(3, 8, 3, 5, "745149")
                c.box(4, 12, 2, 1, uniform.emblem)
            }
            Gender.MASCULINE -> {
                c.box(5, 1, 8, 2, "a7b0bc")
                c.box(3, 3, 11, 4, "64717f")
                c.box(4, 6, 2, 3, "64717f")
            }
            Gender.NON_BINARY -> {
                c.box(6, 0, 4, 2, uniform.emblem)
                c.box(5, 2, 8, 2, "a7b0bc")
                c.box(4, 4, 10, 2, "64717f")
                c.box(3, 6, 3, 3, "55423c")
            }
        }
        c.box(1, 12, 7, 7, "323a45")
        c.box(2, 13, 5, 5, uniform.facing)
        c.box(4, 13, 1, 3, uniform.emblem)
        c.box(3, 14, 3, 1, uniform.emblem)
        c.box(15, 2, 1, 16, "96795f")
        c.box(15, 0, 1, 4, "cbd2d2")
        return c
    }

    private fun berries(): TextureRegion {
        val c = Canvas(20, 15)
        c.oval(1, 9, 18, 6, "41514165")
        c.oval(2, 5, 8, 7, "692c46")
        c.oval(10, 5, 8, 7, "802f47")
        c.oval(6, 1, 9, 8, "a84359")
        c.box(8, 3, 3, 2, "ed9277")
        c.box(13, 8, 2, 1, "dc7466")
        c.box(4, 8, 2, 1, "bc5a63")
        return finish(c)
    }

    private fun bush(): TextureRegion {
        val c = Canvas(25, 18)
        c.oval(0, 12, 25, 6, "41514165")
        c.oval(1, 5, 17, 12, "345039")
        c.oval(9, 4, 15, 13, "3f6143")
        c.oval(5, 1, 15, 13, "587b49")
        c.box(5, 8, 4, 3, "be4e65")
        c.box(12, 4, 4, 3, "d96571")
        c.box(17, 10, 4, 3, "cf5965")
        c.box(11, 12, 3, 2, "d96a71")
        return finish(c)
    }

    private fun boards(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "bda273")
        var y = 0
        while (y < 24) {
            c.box(0, y, 24, 1, "9f855e")
            c.box((y * 3 + 4) % 24, y + 1, 1, 5, "a88b62")
            c.box((y + 8) % 24, y + 3, 5, 1, "ccaf7b")
            y += 6
        }
        return finish(c)
    }

    private fun marketStall(): TextureRegion {
        val stall = Canvas(24, 24)
        stall.oval(1, 17, 22, 7, "41514165")
        stall.box(4, 6, 3, 16, "624b35")
        stall.box(17, 6, 3, 16, "624b35")
        stall.box(3, 14, 18, 4, "a77a49")
        stall.box(3, 17, 18, 2, "7d5939")
        stall.box(2, 4, 20, 6, "4c7778")
        stall.box(5, 4, 4, 6, "e5c791")
        stall.box(15, 4, 4, 6, "e5c791")
        stall.box(2, 9, 20, 2, "325358")
        return finish(stall)
    }

    private fun packedDirt(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "987353")
        c.box(3, 4, 5, 1, "af8963")
        c.box(14, 5, 3, 2, "836244")
        c.box(9, 11, 6, 1, "a9825b")
        c.box(18, 13, 3, 1, "b18b63")
        c.box(5, 18, 3, 2, "866446")
        c.box(13, 20, 6, 1, "aa805c")
        return finish(c)
    }

    private fun paving(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "626a67")
        c.box(1, 1, 10, 10, "a4a79b")
        c.box(12, 1, 11, 10, "909991")
        c.box(1, 12, 12, 11, "8d978d")
        c.box(14, 12, 9, 11, "a6aca0")
        c.box(2, 2, 8, 1, "bdc0b2")
        c.box(15, 13, 7, 1, "bdc0b2")
        return finish(c)
    }

    private fun stone(large: Boolean): TextureRegion {
        val c = Canvas(24, 20)
        c.oval(0, 13, 24, 7, "41514165")
        if (large) {
            c.oval(2, 4, 20, 14, "505c5d")
            c.oval(4, 2, 15, 12, "7d8986")
            c.oval(6, 2, 11, 7, "b2b9aa")
            c.line(10, 8, 13, 11, 12, 14)
        } else {
            c.oval(2, 9, 11, 8, "64716f")
            c.oval(11, 9, 11, 8, "82908a")
            c.oval(6, 4, 11, 9, "a9b2a6")
        }
        return finish(c)
    }

    private fun timber(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "614e39")
        var y = 1
        while (y < 21) {
            c.box(1, y, 22, 5, "947047")
            c.box(2, y, 20, 2, "bb965d")
            c.box(5, y + 3, 8, 1, "a6804e")
            y += 7
        }
        c.box(2, 1, 2, 20, "866741")
        c.box(20, 1, 2, 20, "71593b")
        return finish(c)
    }

    private fun entrance(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "ab8e63")
        c.box(1, 0, 4, 24, "685138")
        c.box(19, 0, 4, 24, "685138")
        c.box(2, 0, 2, 24, "c39760")
        c.box(20, 0, 2, 24, "c39760")
        c.box(5, 18, 14, 3, "ceb181")
        return finish(c)
    }

    private fun closedDoor(): TextureRegion {
        val c = Canvas(24, 24)
        c.box(0, 0, 24, 24, "ab8e63")
        c.box(2, 4, 20, 16, "604634")
        var x = 3
        while (x < 21) {
            c.box(x, 5, 4, 14, "9b6e48")
            c.box(x, 6, 1, 12, "b48556")
            x += 5
        }
        c.box(2, 18, 20, 2, "d9b577")
        c.box(17, 10, 2, 2, "efca7e")
        return finish(c)
    }

    private fun bed(): TextureRegion {
        val c = Canvas(16, 21)
        c.box(1, 1, 14, 19, "76593c")
        c.box(2, 2, 12, 6, "edded0")
        c.box(2, 8, 12, 10, "6f9280")
        c.box(3, 8, 10, 2, "a7b39a")
        return finish(c)
    }

    override fun dispose() {
        for (turns in buildings.values) turns!![0].getTexture().dispose()
        texture.dispose()
    }

    companion object {
        private const val BUILDING_PIXELS_PER_TILE = 16
        const val TRAIL_NORTH = 1
        const val TRAIL_EAST = 2
        const val TRAIL_SOUTH = 4
        const val TRAIL_WEST = 8
    }
}
