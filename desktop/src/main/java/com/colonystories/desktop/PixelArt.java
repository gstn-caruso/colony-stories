package com.colonystories.desktop;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import com.colonystories.simulation.Terrain;

import java.util.Random;

/**
 * Original pixel tiles and characters, drawn on a small integer grid with a shared woodland
 * palette.
 */
final class PixelArt implements Disposable {
    private final Pixmap atlas = new Pixmap(512, 256, Pixmap.Format.RGBA8888);
    private final Texture texture = new Texture(atlas);
    private int nextX, nextY, rowHeight;
    final TextureRegion[][] ground = new TextureRegion[Terrain.values().length][8];
    final TextureRegion[] forest = new TextureRegion[4];
    final TextureRegion[] settlers = new TextureRegion[2];
    final TextureRegion logs, wall, floor, door, berth, emblem, pixel;

    PixelArt() {
        for (Terrain terrain : Terrain.values()) {
            for (int variant = 0; variant < 8; variant++)
                ground[terrain.ordinal()][variant] = tile(terrain, variant);
        }
        forest[0] = conifer(false);
        forest[1] = conifer(true);
        forest[2] = broadleaf(false);
        forest[3] = broadleaf(true);
        settlers[0] = settler(false);
        settlers[1] = settler(true);
        logs = wood();
        wall = timber();
        floor = boards();
        door = entrance();
        berth = bed();
        emblem = forest[0];
        Canvas canvas = new Canvas(1, 1);
        canvas.box(0, 0, 1, 1, "ffffff");
        pixel = finish(canvas);
        texture.draw(atlas, 0, 0);
        texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        atlas.dispose();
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

    private TextureRegion finish(Canvas canvas) {
        int width = canvas.map.getWidth();
        int height = canvas.map.getHeight();
        if (nextX + width > atlas.getWidth()) {
            nextY += rowHeight;
            nextX = 0;
            rowHeight = 0;
        }
        if (nextY + height > atlas.getHeight()) throw new IllegalStateException("Atlas lleno");
        atlas.drawPixmap(canvas.map, nextX, nextY);
        canvas.map.dispose();
        TextureRegion region = new TextureRegion(texture, nextX, nextY, width, height);
        nextX += width;
        rowHeight = Math.max(rowHeight, height);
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
        texture.dispose();
    }
}
