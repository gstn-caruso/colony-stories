package com.colonystories.desktop;


import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.GdxRuntimeException;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Terrain;
import com.colonystories.economy.ReadEconomy.Goods;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Random;

/**
 * Shared atlas of procedural art and optional, locally installed Cute Fantasy sprites.
 */
final class PixelArt implements Disposable {
    private static final int BUILDING_PIXELS_PER_TILE = 16;

    enum CommandIcon {
        INSPECT, CHOP, STOCK, BUILD, CLEAR, HARVEST, PLANT, QUARRY, GRID, ROOF
    }

    private final Pixmap atlas = new Pixmap(512, 256, Pixmap.Format.RGBA8888);
    private final Texture texture = new Texture(atlas);
    private final EnumMap<BuildingType, TextureRegion[]> buildings = new EnumMap<>(BuildingType.class);
    private int nextX, nextY, rowHeight;
    private boolean cuteFantasyLoaded;
    final TextureRegion[][] ground = new TextureRegion[Terrain.values().length][8];
    final TextureRegion[] forest = new TextureRegion[4];
    final TextureRegion[] settlers = new TextureRegion[2];
    final TextureRegion[] lettuces = new TextureRegion[2];
    final EnumMap<CommandIcon, TextureRegion> commands = new EnumMap<>(CommandIcon.class);
    final TextureRegion logs, berries, bush, wall, floor, door, closedDoor, berth, emblem, pixel;
    final TextureRegion appleTree, floweringTree, fruitingTree, bareTree, hen, eggs;
    final TextureRegion stones, boulder, stoneFloor;

    PixelArt() {
        for (Terrain terrain : Terrain.values()) {
            TextureRegion localTile = localTile(terrain);
            for (int variant = 0; variant < 8; variant++)
                ground[terrain.ordinal()][variant] = localTile == null ? tile(terrain, variant) : localTile;
        }
        forest[0] = conifer(false);
        forest[1] = conifer(true);
        forest[2] = broadleaf(false);
        forest[3] = broadleaf(true);
        settlers[0] = settler(false);
        settlers[1] = settler(true);
        logs = wood();
        berries = berries();
        bush = bush();
        wall = timber();
        floor = boards();
        stoneFloor = paving();
        stones = stone(false);
        boulder = stone(true);
        door = entrance();
        closedDoor = closedDoor();
        berth = bed();
        for (BuildingType type : BuildingType.ROOFED) buildings.put(type, loadBuilding(type));
        lettuces[0] = lettuce(false);
        lettuces[1] = lettuce(true);
        appleTree = appleTree(false, false, false);
        floweringTree = appleTree(true, false, false);
        fruitingTree = appleTree(false, true, false);
        bareTree = appleTree(false, false, true);
        hen = hen();
        eggs = eggs();
        emblem = forest[0];
        for (CommandIcon icon : CommandIcon.values()) commands.put(icon, commandIcon(icon));
        Canvas canvas = new Canvas(1, 1);
        canvas.box(0, 0, 1, 1, "ffffff");
        pixel = finish(canvas);
        texture.draw(atlas, 0, 0);
        texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        atlas.dispose();
    }

    TextureRegion pile(Goods resource) {
        return switch (resource) {
            case FOOD -> berries;
            case WOOD -> logs;
            case STONE -> stones;
        };
    }

    TextureRegion building(BuildingType type, int rotation) {
        return buildings.get(type)[rotation];
    }

    private TextureRegion[] loadBuilding(BuildingType type) {
        String name = type.name().toLowerCase(Locale.ROOT);
        Texture sheet = new Texture(Gdx.files.classpath("buildings/" + name + ".png"));
        sheet.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        // The four turns sit left to right in square frames, with the footprint at the top left.
        int frame = Math.max(type.width, type.height) * BUILDING_PIXELS_PER_TILE;
        TextureRegion[] turns = new TextureRegion[4];
        for (int rotation = 0; rotation < turns.length; rotation++) {
            int width = type.width(rotation) * BUILDING_PIXELS_PER_TILE;
            int height = type.height(rotation) * BUILDING_PIXELS_PER_TILE;
            turns[rotation] = new TextureRegion(sheet, rotation * frame, 0, width, height);
        }
        return turns;
    }

    boolean usesCuteFantasy() {
        return cuteFantasyLoaded;
    }

    private TextureRegion localTile(Terrain terrain) {
        String name = switch (terrain) {
            case GRASS -> "Grass_Middle";
            case SOIL -> "Path_Middle";
            case WATER -> "Water_Middle";
            default -> null;
        };
        return name == null ? null : localSprite("Tiles/" + name + ".png", 0, 0, 16, 16);
    }

    private TextureRegion localSprite(String path, int x, int y, int width, int height) {
        FileHandle file = Gdx.files.local("assets-local/cute-fantasy/" + path);
        if (!file.exists()) return null;
        Pixmap source;
        try {
            source = new Pixmap(file);
        } catch (GdxRuntimeException failure) {
            Gdx.app.log("PixelArt", "No se pudo cargar el asset local: " + path);
            return null;
        }
        try {
            if (x + width > source.getWidth() || y + height > source.getHeight()) {
                Gdx.app.log("PixelArt", "Recorte incompatible con el asset local: " + path);
                return null;
            }
            Canvas sprite = new Canvas(width, height);
            sprite.map.setBlending(Pixmap.Blending.None);
            sprite.map.drawPixmap(source, 0, 0, x, y, width, height);
            TextureRegion region = finish(sprite);
            cuteFantasyLoaded = true;
            return region;
        } finally {
            source.dispose();
        }
    }

    private static final class Canvas {
        final Pixmap map;

        Canvas(int width, int height) {
            map = new Pixmap(width, height, Pixmap.Format.RGBA8888);
        }

        void box(int x, int y, int w, int h, String rgb) {
            map.setColor(Color.valueOf(rgb));
            map.fillRectangle(x, y, w, h);
        }

        void line(int... points) {
            for (int i = 2; i < points.length; i += 2)
                map.drawLine(points[i - 2], points[i - 1], points[i], points[i + 1]);
        }

        void oval(int x, int y, int w, int h, String color) {
            for (int row = 0; row < h; row++) {
                double dy = (row + 0.5) * 2 / h - 1;
                int span = Math.max(1, (int) Math.round(w * Math.sqrt(1 - dy * dy)));
                box(x + (w - span) / 2, y + row, span, 1, color);
            }
        }

        void bough(
                int center,
                int y,
                int rows,
                int halfWidth,
                String shade,
                String mid,
                String light) {
            for (int i = 0; i < rows; i++) {
                int half = (i + 1) * halfWidth / rows;
                box(center - half, y + i, half * 2 + 1, 1, shade);
                if (i + 2 < rows) {
                    box(center - half, y + i, half + 1, 1, mid);
                    if (half > 2) box(center - half + 1, y + i, half / 2, 1, light);
                }
            }
        }
    }

    private TextureRegion commandIcon(CommandIcon icon) {
        Canvas c = new Canvas(22, 22);
        c.map.setColor(Color.WHITE);
        switch (icon) {
            case INSPECT -> {
                c.map.drawCircle(9, 9, 5);
                c.line(13, 13, 18, 18);
                c.line(14, 13, 19, 18);
            }
            case CHOP -> {
                c.line(5, 18, 16, 5, 19, 7, 8, 20, 5, 18);
                c.line(16, 5, 12, 3, 8, 4, 5, 8, 7, 12, 11, 11);
            }
            case STOCK -> {
                c.line(3, 6, 11, 3, 19, 6, 19, 15, 11, 19, 3, 15, 3, 6, 11, 10, 19, 6);
                c.line(11, 10, 11, 19);
            }
            case BUILD -> {
                c.line(3, 10, 11, 3, 19, 10);
                c.line(5, 9, 5, 18, 17, 18, 17, 9);
                c.line(9, 18, 9, 13, 13, 13, 13, 18);
            }
            case CLEAR -> {
                c.line(3, 13, 13, 3, 19, 9, 10, 18, 8, 18, 3, 13);
                c.line(8, 8, 14, 14);
                c.line(10, 18, 20, 18);
            }
            case HARVEST -> {
                c.line(11, 10, 12, 4, 16, 3);
                c.map.drawCircle(8, 12, 4);
                c.map.drawCircle(15, 13, 3);
                c.map.drawCircle(11, 17, 3);
            }
            case PLANT -> {
                c.line(3, 18, 19, 18);
                c.line(11, 18, 11, 8, 15, 4, 19, 4, 18, 8, 14, 11, 11, 11);
                c.line(11, 14, 7, 13, 4, 10, 3, 6, 7, 7, 10, 10, 11, 13);
            }
            case QUARRY -> {
                c.line(4, 16, 6, 10, 10, 8, 14, 10, 17, 15, 15, 18, 6, 18, 4, 16);
                c.line(10, 8, 10, 4, 15, 3, 19, 6);
                c.line(14, 10, 15, 6);
            }
            case GRID -> {
                c.map.drawRectangle(3, 3, 16, 16);
                c.line(10, 3, 10, 18);
                c.line(3, 10, 18, 10);
            }
            case ROOF -> c.line(2, 12, 6, 5, 16, 5, 20, 12, 2, 12);
        }
        return finish(c);
    }

    private TextureRegion lettuce(boolean ripe) {
        Canvas c = new Canvas(24, 24);
        c.box(1, 3, 22, 18, "836449");
        for (int row = 5; row < 20; row += 6) {
            c.box(2, row + 3, 20, 2, "5b422f");
            for (int leaf = 5; leaf < 21; leaf += 7) {
                c.oval(leaf - (ripe ? 2 : 1), row - 1, ripe ? 6 : 4, ripe ? 5 : 3, "426646");
                c.oval(leaf, row - 1, ripe ? 4 : 2, 3, "b2c570");
            }
        }
        return finish(c);
    }

    private TextureRegion appleTree(boolean flowering, boolean fruiting, boolean bare) {
        Canvas c = new Canvas(24, 32);
        c.oval(4, 26, 17, 5, "2e4339a0");
        c.box(10, 12, 4, 17, "76503d");
        c.box(12, 14, 2, 15, "aa7950");
        c.map.setColor(Color.valueOf("76503d"));
        c.line(11, 24, 5, 13, 5, 7);
        c.line(12, 19, 17, 11, 19, 5);
        c.line(12, 14, 10, 5, 12, 1);
        if (!bare) {
            c.oval(1, 5, 16, 17, "47643d");
            c.oval(9, 6, 14, 15, "4c6a44");
            c.oval(4, 2, 17, 13, "718a50");
            c.oval(7, 3, 10, 8, "8f9d5b");
        }
        if (flowering || fruiting) {
            String color = flowering ? "f8d4cc" : "d57457";
            c.oval(4, 11, 3, 3, color);
            c.oval(10, 5, 3, 3, color);
            c.oval(11, 14, 3, 3, color);
            c.oval(17, 10, 3, 3, color);
        }
        return finish(c);
    }

    private TextureRegion hen() {
        TextureRegion local = localSprite("Animals/Chicken/Chicken.png", 10, 10, 13, 14);
        if (local != null) return local;
        Canvas c = new Canvas(16, 14);
        c.oval(1, 10, 13, 3, "2e433990");
        c.box(6, 9, 1, 4, "d88b51");
        c.box(9, 9, 1, 4, "d88b51");
        c.oval(2, 4, 11, 7, "cfb48f");
        c.oval(8, 2, 6, 6, "f5dfb7");
        c.oval(4, 5, 6, 4, "e9cc9b");
        c.box(9, 1, 3, 2, "b95344");
        c.box(12, 4, 1, 1, "302e29");
        c.box(14, 5, 2, 1, "eeb65e");
        return finish(c);
    }

    private TextureRegion eggs() {
        Canvas c = new Canvas(16, 13);
        c.oval(1, 4, 14, 8, "af8858");
        c.oval(4, 3, 4, 6, "fbdfb1");
        c.oval(8, 2, 4, 6, "f7e7c9");
        c.oval(9, 6, 4, 5, "edc6a0");
        return finish(c);
    }

    private TextureRegion finish(Canvas canvas) {
        Pixmap sprite = canvas.map;
        int width = sprite.getWidth(), height = sprite.getHeight();
        int packedWidth = width + 2, packedHeight = height + 2;
        if (nextX + packedWidth > atlas.getWidth()) {
            nextY += rowHeight;
            nextX = 0;
            rowHeight = 0;
        }
        if (nextY + packedHeight > atlas.getHeight()) throw new IllegalStateException("Atlas lleno");
        int x = nextX + 1, y = nextY + 1;
        atlas.drawPixmap(sprite, x, y);
        // Repeat edge texels so scaled viewports cannot sample neighboring sprites.
        atlas.drawPixmap(sprite, x, y - 1, 0, 0, width, 1);
        atlas.drawPixmap(sprite, x, y + height, 0, height - 1, width, 1);
        atlas.drawPixmap(sprite, x - 1, y, 0, 0, 1, height);
        atlas.drawPixmap(sprite, x + width, y, width - 1, 0, 1, height);
        atlas.drawPixel(x - 1, y - 1, sprite.getPixel(0, 0));
        atlas.drawPixel(x + width, y - 1, sprite.getPixel(width - 1, 0));
        atlas.drawPixel(x - 1, y + height, sprite.getPixel(0, height - 1));
        atlas.drawPixel(x + width, y + height, sprite.getPixel(width - 1, height - 1));
        sprite.dispose();
        TextureRegion region = new TextureRegion(texture, x, y, width, height);
        nextX += packedWidth;
        rowHeight = Math.max(rowHeight, packedHeight);
        return region;
    }

    private TextureRegion tile(Terrain terrain, int variant) {
        Canvas c = new Canvas(24, 24);
        Random random = new Random(351L * variant + terrain.ordinal());
        String[] colors =
                switch (terrain) {
                    case WATER -> new String[] {"548b89", "679c95", "4f8584"};
                    case SAND -> new String[] {"c7b77f", "d8c992", "bbaa75"};
                    case SOIL -> new String[] {"a5a06a", "bbb17b", "959360"};
                    case STONE -> new String[] {"858e7f", "a5ac94", "747e73"};
                    case GRASS -> new String[] {"94a769", "abba79", "849c62"};
                };
        c.box(0, 0, 24, 24, colors[0]);
        for (int i = 0; i < 12; i++) {
            int x = random.nextInt(24), y = random.nextInt(24);
            c.box(
                    x,
                    y,
                    terrain == Terrain.WATER ? 3 + random.nextInt(4) : 1 + random.nextInt(3),
                    1,
                    colors[1 + i % 2]);
        }
        if (terrain == Terrain.GRASS && variant % 3 == 0) {
            c.box(9, 12, 3, 1, "6f8b59");
            c.box(8, 10, 1, 2, "78905a");
            c.box(10, 9, 1, 3, "82975e");
            if (variant == 6) c.box(10, 8, 2, 2, "ece0a5");
        }
        return finish(c);
    }

    private TextureRegion conifer(boolean blue) {
        Canvas c = new Canvas(30, 39);
        c.oval(3, 31, 25, 7, "455c465e");
        c.box(13, 24, 5, 12, "504c35");
        c.box(14, 25, 2, 10, "877348");
        String dark = blue ? "2d5448" : "345442";
        String mid = blue ? "437866" : "526f49";
        String light = blue ? "628b6b" : "708752";
        c.bough(15, 11, 19, 14, dark, mid, light);
        c.bough(14, 5, 16, 11, dark, mid, light);
        c.bough(15, 0, 13, 7, dark, mid, light);
        return finish(c);
    }

    private TextureRegion broadleaf(boolean gold) {
        TextureRegion local = gold
                ? localSprite("Outdoor decoration/Oak_Tree_Small.png", 37, 3, 23, 34)
                : localSprite("Outdoor decoration/Oak_Tree.png", 11, 9, 41, 63);
        if (local != null) return local;
        Canvas c = new Canvas(31, 36);
        String dark = gold ? "68703e" : "3c6247";
        String mid = gold ? "a1a451" : "6f914e";
        String top = gold ? "c5bd68" : "9aad60";
        c.oval(3, 28, 27, 7, "41584166");
        c.box(13, 18, 5, 15, "5a5037");
        c.box(14, 25, 2, 7, "97744a");
        c.oval(1, 7, 29, 19, dark);
        c.oval(4, 3, 21, 18, mid);
        c.oval(1, 10, 13, 12, mid);
        c.oval(12, 8, 16, 14, mid);
        c.oval(7, 1, 14, 12, top);
        c.oval(2, 9, 9, 7, top);
        c.box(18, 12, 4, 2, top);
        c.box(11, 20, 4, 2, dark);
        return finish(c);
    }

    private TextureRegion settler(boolean blue) {
        Canvas c = new Canvas(18, 23);
        c.oval(1, 18, 16, 4, "37483980");
        c.box(5, 14, 8, 7, "3d443d");
        c.box(7, 17, 3, 4, "75815d");
        c.box(4, 20, 4, 2, "514437");
        c.box(10, 20, 4, 2, "514437");
        c.box(4, 9, 10, 8, blue ? "45676d" : "a05942");
        c.box(5, 10, 7, 5, blue ? "71a29e" : "d58556");
        c.box(3, 13, 2, 3, "d69f75");
        c.box(13, 12, 2, 4, "edbd8c");
        c.box(6, 3, 7, 7, "e6b689");
        c.box(5, 4, 2, 5, "855d42");
        c.box(11, 5, 1, 2, "514437");
        c.box(4, 2, 10, 3, blue ? "553f31" : "c5a25f");
        c.box(6, 0, 6, 3, blue ? "6d4a35" : "ead08b");
        if (!blue) c.box(2, 4, 14, 2, "a67e48");
        return finish(c);
    }

    private TextureRegion wood() {
        Canvas c = new Canvas(20, 15);
        c.oval(0, 8, 20, 7, "41514165");
        for (int i = 0; i < 3; i++) {
            int x = i == 2 ? 5 : 2 + i * 6;
            int y = i == 2 ? 1 : 6;
            c.box(x, y, 10, 6, "624b35");
            c.box(x + 1, y, 8, 2, "a77a49");
            c.box(x + 8, y + 1, 3, 4, "dbad6b");
            c.box(x + 9, y + 2, 1, 2, "a67845");
        }
        return finish(c);
    }

    private TextureRegion berries() {
        Canvas c = new Canvas(20, 15);
        c.oval(1, 9, 18, 6, "41514165");
        c.oval(2, 5, 8, 7, "692c46");
        c.oval(10, 5, 8, 7, "802f47");
        c.oval(6, 1, 9, 8, "a84359");
        c.box(8, 3, 3, 2, "ed9277");
        c.box(13, 8, 2, 1, "dc7466");
        c.box(4, 8, 2, 1, "bc5a63");
        return finish(c);
    }

    private TextureRegion bush() {
        Canvas c = new Canvas(25, 18);
        c.oval(0, 12, 25, 6, "41514165");
        c.oval(1, 5, 17, 12, "345039");
        c.oval(9, 4, 15, 13, "3f6143");
        c.oval(5, 1, 15, 13, "587b49");
        c.box(5, 8, 4, 3, "be4e65");
        c.box(12, 4, 4, 3, "d96571");
        c.box(17, 10, 4, 3, "cf5965");
        c.box(11, 12, 3, 2, "d96a71");
        return finish(c);
    }

    private TextureRegion boards() {
        Canvas c = new Canvas(24, 24);
        c.box(0, 0, 24, 24, "bda273");
        for (int y = 0; y < 24; y += 6) {
            c.box(0, y, 24, 1, "9f855e");
            c.box((y * 3 + 4) % 24, y + 1, 1, 5, "a88b62");
            c.box((y + 8) % 24, y + 3, 5, 1, "ccaf7b");
        }
        return finish(c);
    }

    private TextureRegion paving() {
        Canvas c = new Canvas(24, 24);
        c.box(0, 0, 24, 24, "626a67");
        c.box(1, 1, 10, 10, "a4a79b");
        c.box(12, 1, 11, 10, "909991");
        c.box(1, 12, 12, 11, "8d978d");
        c.box(14, 12, 9, 11, "a6aca0");
        c.box(2, 2, 8, 1, "bdc0b2");
        c.box(15, 13, 7, 1, "bdc0b2");
        return finish(c);
    }

    private TextureRegion stone(boolean large) {
        Canvas c = new Canvas(24, 20);
        c.oval(0, 13, 24, 7, "41514165");
        if (large) {
            c.oval(2, 4, 20, 14, "505c5d");
            c.oval(4, 2, 15, 12, "7d8986");
            c.oval(6, 2, 11, 7, "b2b9aa");
            c.line(10, 8, 13, 11, 12, 14);
        } else {
            c.oval(2, 9, 11, 8, "64716f");
            c.oval(11, 9, 11, 8, "82908a");
            c.oval(6, 4, 11, 9, "a9b2a6");
        }
        return finish(c);
    }

    private TextureRegion timber() {
        Canvas c = new Canvas(24, 24);
        c.box(0, 0, 24, 24, "614e39");
        for (int y = 1; y < 21; y += 7) {
            c.box(1, y, 22, 5, "947047");
            c.box(2, y, 20, 2, "bb965d");
            c.box(5, y + 3, 8, 1, "a6804e");
        }
        c.box(2, 1, 2, 20, "866741");
        c.box(20, 1, 2, 20, "71593b");
        return finish(c);
    }

    private TextureRegion entrance() {
        Canvas c = new Canvas(24, 24);
        c.box(0, 0, 24, 24, "ab8e63");
        c.box(1, 0, 4, 24, "685138");
        c.box(19, 0, 4, 24, "685138");
        c.box(2, 0, 2, 24, "c39760");
        c.box(20, 0, 2, 24, "c39760");
        c.box(5, 18, 14, 3, "ceb181");
        return finish(c);
    }

    private TextureRegion closedDoor() {
        Canvas c = new Canvas(24, 24);
        c.box(0, 0, 24, 24, "ab8e63");
        c.box(2, 4, 20, 16, "604634");
        for (int x = 3; x < 21; x += 5) {
            c.box(x, 5, 4, 14, "9b6e48");
            c.box(x, 6, 1, 12, "b48556");
        }
        c.box(2, 18, 20, 2, "d9b577");
        c.box(17, 10, 2, 2, "efca7e");
        return finish(c);
    }

    private TextureRegion bed() {
        Canvas c = new Canvas(16, 21);
        c.box(1, 1, 14, 19, "76593c");
        c.box(2, 2, 12, 6, "edded0");
        c.box(2, 8, 12, 10, "6f9280");
        c.box(3, 8, 10, 2, "a7b39a");
        return finish(c);
    }

    @Override
    public void dispose() {
        for (TextureRegion[] turns : buildings.values()) turns[0].getTexture().dispose();
        texture.dispose();
    }
}
