package com.colonystories.desktop;


import com.colonystories.economy.ReadEconomy;
import com.colonystories.economy.ReadEconomy.*;
import com.colonystories.economy.Designations.StockFilter;
import com.badlogic.gdx.graphics.Color;

import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.colonystories.simulation.*;
import com.colonystories.simulation.ColonySnapshot.*;

import java.util.HashMap;
import java.util.Map;

final class MapPainter {
    float centerX = 32.5f, centerY = 32.5f, tile = 36;
    private float right, bottom, top;
    private float focusX, focusY;
    private final PixelArt art;
    private final BitmapFont small;
    private final boolean scenery;
    private final Map<String, Color> colors = new HashMap<>();

    MapPainter(PixelArt art, BitmapFont small, boolean scenery) {
        this.art = art;
        this.small = small;
        this.scenery = scenery;
    }

    void layout(float right, float bottom, float top) {
        this.right = right;
        this.bottom = bottom;
        this.top = top;
        focusX = right / 2 + (scenery ? 75 : 0);
        focusY = (bottom + top) / 2 + (scenery ? 6 : 0);
    }

    boolean contains(float x, float y) {
        return x >= 0 && x < right && y >= bottom && y < top;
    }

    void reset() {
        centerX = 32.5f;
        centerY = 32.5f;
        tile = 36;
    }

    void pan(float dx, float dy) {
        centerX = Math.clamp(centerX + dx, 0, 64);
        centerY = Math.clamp(centerY + dy, 0, 64);
    }

    Cell cell(float x, float y) {
        return new Cell(
                (int) Math.floor((x - focusX) / tile + centerX),
                (int) Math.floor((y - focusY) / tile + centerY));
    }

    private float x(Cell c) {
        return Math.round(focusX + (c.x() - centerX) * tile);
    }

    private float y(Cell c) {
        return Math.round(focusY + (c.y() - centerY) * tile);
    }

    private Color color(String hex) {
        return colors.computeIfAbsent(hex, Color::valueOf);
    }

    private void rect(Batch b, float x, float y, float w, float h, String hex) {
        b.setColor(color(hex));
        b.draw(art.pixel, x, y, w, h);
    }

    private void outline(Batch b, Cell c, String hex, float line) {
        float x = x(c), y = y(c);
        rect(b, x, y, tile, line, hex);
        rect(b, x, y + tile - line, tile, line, hex);
        rect(b, x, y, line, tile, hex);
        rect(b, x + tile - line, y, line, tile, hex);
    }

    private void sprite(Batch b, TextureRegion tex, float x, float y, float w, float h) {
        b.setColor(Color.WHITE);
        b.draw(tex, x, y, w, h);
    }

    void draw(
            Batch b,
            WorldSnapshot world,
            ReadEconomy.View economy,
            boolean grid,
            long selectedId,
            Cell selectedCell) {
        Cell min = cell(-tile, bottom - 2 * tile), max = cell(right + tile, top + tile);
        ColonySnapshot colony = world.colony();
        MapSnapshot map = world.map();
        WorldCalendar.Reading calendar = world.calendar();
        int x0 = Math.max(0, min.x()), y0 = Math.max(0, min.y());
        int x1 = Math.min(map.width() - 1, max.x()), y1 = Math.min(map.height() - 1, max.y());
        for (int row = y0; row <= y1; row++) {
            for (int col = x0; col <= x1; col++) {
                Cell c = new Cell(col, row);
                Terrain t = map.terrainAt(col, row);
                int noise = variant(world.generationSeed(), c);
                sprite(b, art.ground[t.ordinal()][noise % 8], x(c), y(c), tile, tile);
                if (t == Terrain.WATER && col > 0 && map.terrainAt(col - 1, row) == Terrain.SAND) {
                    rect(b, x(c), y(c), 2, tile, "b9ccb1");
                }
                if (t == Terrain.WATER
                        && col + 1 < map.width()
                        && map.terrainAt(col + 1, row) == Terrain.SAND) {
                    rect(b, x(c) + tile - 2, y(c), 2, tile, "b9ccb1");
                }
                if (grid) {
                    rect(b, x(c), y(c), tile, 1, "26392c38");
                    rect(b, x(c), y(c), 1, tile, "26392c38");
                }
                StockFilter filter = economy.stockpileAt(c);
                if (filter != null) {
                    boolean foodOnly = filter == StockFilter.FOOD;
                    rect(b, x(c), y(c), tile, tile, foodOnly ? "97556977" : "426f6877");
                    outline(b, c, foodOnly ? "ebadb3" : "b3d1ab", 1);
                }
            }
        }
        for (Building site : colony.buildings()) drawBuilding(b, site);
        for (int row = y1; row >= y0; row--) {
            for (int col = x0; col <= x1; col++) {
                Cell c = new Cell(col, row);
                Tree tree = economy.treeAt(c);
                if (tree != null) {
                    int variant = variant(world.generationSeed(), c) % 9;
                    int style = variant < 4 ? 0 : variant < 7 ? 1 : variant - 5;
                    sprite(
                            b,
                            art.forest[style],
                            x(c) - tile * .13f,
                            y(c),
                            tile * 1.26f,
                            tile * 1.55f);
                    if (tree.marked()) {
                        rect(b, x(c) + tile * .36f, y(c) + tile * .15f, tile * .32f, 4, "ffcf72");
                        rect(b, x(c) + tile * .48f, y(c) + tile * .08f, 3, tile * .24f, "ffcf72");
                    }
                }
                Bush bush = economy.bushAt(c);
                if (bush != null) {
                    sprite(b, art.bush, x(c) + tile * .03f, y(c), tile * .94f, tile * .7f);
                    if (bush.marked()) outline(b, c, "ffcf72", 2);
                }
                Plot plot = economy.plotAt(c);
                if (plot != null) drawFoodPlot(b, c, plot, calendar.day().season());
                Pile pile = economy.pileAt(c);
                if (pile != null) {
                    sprite(b, art.pile(pile.resource()), x(c) + tile * .05f, y(c), tile * .9f, tile * .72f);
                    if (!scenery && tile >= 30) {
                        small.setColor(Color.WHITE);
                        rect(b, x(c) + tile - 17, y(c), 18, 16, "2f4034df");
                        small.draw(b, Integer.toString(pile.units()), x(c) + tile - 16, y(c) + 14);
                    }
                }
                for (int i = 0; i < colony.colonists().size(); i++) {
                    Colonist p = colony.colonists().get(i);
                    if (!p.position().equals(c)) continue;
                    if (selectedId == p.id()) outline(b, c, "ffdf93", 2);
                    float offset =
                            i == 1 && colony.colonists().getFirst().position().equals(c)
                                    ? tile * .22f
                                    : 0;
                    sprite(
                            b,
                            art.settlers[i],
                            x(c) + tile * .12f + offset,
                            y(c) + tile * .05f,
                            tile * .77f,
                            tile);
                    Cargo carried = economy.cargo(p.id());
                    if (carried.units() > 0)
                        sprite(
                                b,
                                art.pile(carried.resource()),
                                x(c) + tile * .45f + offset,
                                y(c) + tile * .15f,
                                tile * .52f,
                                tile * .4f);
                }
            }
        }
        if (!scenery) {
            float dark = (float) ((1 - calendar.daylight()) * .48);
            if (calendar.day().rainMm() > 0) dark += .10f;
            if (dark > 0) {
                b.setColor(.10f, .15f, .29f, dark);
                b.draw(art.pixel, 0, bottom, right, top - bottom);
            }
        }
        if (selectedCell != null) outline(b, selectedCell, "ffdf93", 2);
        b.setColor(Color.WHITE);
    }

    private void drawFoodPlot(Batch b, Cell c, Plot plot, WorldCalendar.Season season) {
        float x = x(c), y = y(c);
        switch (plot.kind()) {
            case VEGETABLE -> sprite(b, art.lettuces[plot.units() > 0 ? 1 : 0], x, y, tile, tile);
            case ORCHARD -> {
                TextureRegion tree = plot.units() > 0 ? art.fruitingTree : switch (season) {
                    case WINTER -> art.bareTree;
                    case SPRING -> art.floweringTree;
                    default -> art.appleTree;
                };
                sprite(b, tree, x, y, tile, tile * 1.35f);
            }
            case COOP -> {
                if (plot.units() > 0) sprite(b, art.eggs, x + tile * .07f, y + tile * .12f, tile * .52f, tile * .43f);
            }
        }
    }

    private void drawBuilding(Batch b, Building site) {
        var layout = site.layout();
        if (!site.complete()) {
            for (Cell c : layout.footprint()) {
                rect(b, x(c), y(c), tile, tile, "476e7599");
                outline(b, c, "cbe3c39a", 1);
            }
            for (Cell c : layout.walls())
                rect(b, x(c) + tile * .15f, y(c) + tile * .15f, tile * .7f, tile * .7f, "d3ddbd66");
            outline(b, layout.door(), "ffe5a2", 3);
            return;
        }
        for (Cell c : layout.footprint()) sprite(b, art.floor, x(c), y(c), tile, tile);
        for (Cell c : layout.walls()) sprite(b, art.wall, x(c), y(c), tile, tile);
        Cell door = layout.door();
        b.setColor(Color.WHITE);
        b.draw(
                art.door,
                x(door),
                y(door),
                tile / 2,
                tile / 2,
                tile,
                tile,
                1,
                1,
                90f * site.rotation());
        if (site.type() == BuildingType.CABIN) {
            for (Cell c : layout.inside())
                sprite(
                        b,
                        art.berth,
                        x(c) + tile * .15f,
                        y(c) + tile * .1f,
                        tile * .7f,
                        tile * .85f);
        } else if (site.type() == BuildingType.COOP) {
            for (Cell c : layout.inside())
                sprite(b, art.hen, x(c) + tile * .38f, y(c) + tile * .42f, tile * .55f, tile * .48f);
        }
        if (site.needsRepair()) outline(b, door, "f9a263", 3);
    }

    void preview(Batch b, BuildingType.Layout layout, Colony.Placement placement) {
        for (Cell c : layout.footprint()) {
            rect(b, x(c), y(c), tile, tile, placement.valid() ? "d2e8a880" : "dc947a88");
            outline(b, c, "fff4cc", 1);
        }
        for (Cell c : layout.walls())
            rect(b, x(c) + tile * .14f, y(c) + tile * .14f, tile * .72f, tile * .72f, "f3efd285");
        outline(b, layout.door(), "fff2a2", 4);
        outline(b, layout.approach(), "fff2a2", 2);
        if (!placement.valid()) outline(b, placement.problem(), "b03c33", 4);
        b.setColor(Color.WHITE);
    }

    void selection(Batch b, Cell a, Cell end, MapSnapshot bounds, boolean clearing) {
        String tint = clearing ? "d991744d" : "e7dba04d";
        String edge = clearing ? "f0af98" : "ede7ad";
        for (int row = Math.max(0, Math.min(a.y(), end.y()));
                row <= Math.min(bounds.height() - 1, Math.max(a.y(), end.y()));
                row++) {
            for (int col = Math.max(0, Math.min(a.x(), end.x()));
                    col <= Math.min(bounds.width() - 1, Math.max(a.x(), end.x()));
                    col++) {
                Cell c = new Cell(col, row);
                rect(b, x(c), y(c), tile, tile, tint);
                outline(b, c, edge, 1);
            }
        }
        b.setColor(Color.WHITE);
    }

    private static int variant(long seed, Cell c) {
        int hash = (int) seed ^ c.x() * 73856093 ^ c.y() * 19349663;
        hash ^= hash >>> 13;
        return hash & Integer.MAX_VALUE;
    }
}
