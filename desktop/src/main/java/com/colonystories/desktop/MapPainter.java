package com.colonystories.desktop;


import com.colonystories.economy.ReadEconomy;
import com.colonystories.economy.ReadEconomy.*;
import com.colonystories.economy.Designations.StockFilter;
import com.badlogic.gdx.graphics.Color;

import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.colonystories.simulation.*;
import com.colonystories.simulation.ColonySnapshot.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class MapPainter {
    float centerX = 32.5f, centerY = 32.5f, tile = 36;
    private float right, bottom, top;
    private float focusX, focusY;
    private int worldWidth = 64, worldHeight = 64;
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
        if (!scenery) centerOn(centerX, centerY);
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
        centerOn(centerX + dx, centerY + dy);
    }

    void setWorldSize(MapSnapshot bounds) {
        worldWidth = bounds.width();
        worldHeight = bounds.height();
        centerOn(centerX, centerY);
    }

    void centerOn(float x, float y) {
        float halfWidth = Math.min(right / (2 * tile), worldWidth / 2f);
        float halfHeight = Math.min((top - bottom) / (2 * tile), worldHeight / 2f);
        centerX = Math.clamp(x, halfWidth, worldWidth - halfWidth);
        centerY = Math.clamp(y, halfHeight, worldHeight - halfHeight);
    }

    void visibleCells(Rectangle bounds) {
        bounds.set(centerX - focusX / tile, centerY + (bottom - focusY) / tile,
                right / tile, (top - bottom) / tile);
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
            boolean showRoofs,
            long selectedId,
            long interiorId,
            Cell selectedCell) {
        Cell min = cell(-tile, bottom - 2 * tile), max = cell(right + tile, top + tile);
        ColonySnapshot colony = world.colony();
        MapSnapshot map = world.map();
        WorldCalendar.Reading calendar = world.calendar();
        int x0 = Math.max(0, min.x()), y0 = Math.max(0, min.y());
        int x1 = Math.min(map.width() - 1, max.x()), y1 = Math.min(map.height() - 1, max.y());
        Map<Cell, Building> floors = new HashMap<>();
        for (Building site : colony.buildings()) {
            if (site.type().isFloor()) floors.put(site.origin(), site);
        }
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
                Building floor = floors.get(c);
                if (floor != null && floor.complete()) drawPiece(b, floor.type(), c, 0, Color.WHITE);
                if (grid) {
                    rect(b, x(c), y(c), tile, 1, "26392c38");
                    rect(b, x(c), y(c), 1, tile, "26392c38");
                }
                StockFilter filter = economy.stockpileAt(c);
                if (filter != null) {
                    String tint = switch (filter) {
                        case FOOD -> "97556977";
                        case STONE -> "747c9c77";
                        default -> "426f6877";
                    };
                    rect(b, x(c), y(c), tile, tile, tint);
                    outline(b, c, filter == StockFilter.STONE ? "c5d0ed"
                            : filter == StockFilter.FOOD ? "ebadb3" : "b3d1ab", 1);
                }
            }
        }
        Cell selectedPersonCell = colony.colonists().stream()
                .filter(person -> person.id() == selectedId)
                .map(Colonist::position)
                .findFirst().orElse(null);
        Map<Integer, List<Building>> exteriorsByRow = new HashMap<>();
        for (Building site : colony.buildings()) {
            Cell origin = site.origin();
            if (origin.x() > x1 || origin.x() + site.type().width(site.rotation()) <= x0
                    || origin.y() > y1 || origin.y() + site.type().height(site.rotation()) <= y0) continue;
            if (!site.complete()) {
                drawPlan(b, site);
            } else if (site.type().isFloor()) {
                continue;
            } else if (!site.type().hasRoof()) {
                if (site.type() == BuildingType.DOOR && colony.doors().get(site.id()).open()) {
                    drawDoor(b, art.door, origin, site.rotation(), Color.WHITE);
                } else {
                    drawPiece(b, site.type(), origin, site.rotation(), Color.WHITE);
                }
                if (site.needsRepair()) outline(b, origin, "f9a263", 3);
            } else if (!showRoofs || site.id() == interiorId
                    || selectedPersonCell != null && site.layout().footprint().contains(selectedPersonCell)) {
                drawInterior(b, site, floors, colony.doors().get(site.id()));
            } else {
                // Sort exteriors with trees and people by the bottom edge of their footprint.
                int baseRow = Math.max(y0, origin.y());
                exteriorsByRow.computeIfAbsent(baseRow, row -> new ArrayList<>()).add(site);
            }
        }
        for (int row = y1; row >= y0; row--) {
            List<Building> exteriors = exteriorsByRow.get(row);
            if (exteriors != null) {
                for (Building site : exteriors) drawExterior(b, site, colony.doors().get(site.id()));
            }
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
                Rock rock = economy.rockAt(c);
                if (rock != null) {
                    sprite(b, art.boulder, x(c) + tile * .04f, y(c), tile * .92f, tile * .85f);
                    if (rock.marked()) outline(b, c, "ffcf72", 2);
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
                    if (p.job().action() == Action.REST && c.equals(p.job().destination())) {
                        small.setColor(color("f9e7b1"));
                        small.draw(b, "z", x(c) + tile * .73f, y(c) + tile * 1.04f);
                    }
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
        if (!scenery && !colony.dismantling().isEmpty()) {
            for (Building site : colony.buildings()) {
                if (!colony.dismantling().containsKey(site.id())) continue;
                for (Cell cell : site.layout().footprint()) outline(b, cell, "e18d61", 2);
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

    private void drawPlan(Batch b, Building site) {
        var layout = site.layout();
        for (Cell c : layout.footprint()) {
            rect(b, x(c), y(c), tile, tile, "476e7599");
            outline(b, c, "cbe3c39a", 1);
        }
        for (Cell c : layout.walls())
            rect(b, x(c) + tile * .15f, y(c) + tile * .15f, tile * .7f, tile * .7f, "d3ddbd66");
        if (!site.type().hasRoof())
            drawPiece(b, site.type(), site.origin(), site.rotation(), color("b4dbd1a0"));
        if (layout.door() != null) outline(b, layout.door(), "ffe5a2", 3);
    }

    private void drawExterior(Batch b, Building site, DoorState door) {
        buildingSprite(b, site.type(), site.origin(), site.rotation(), Color.WHITE);
        if (!scenery) outline(b, site.layout().door(), door.open() ? "a8ca99" : "b58f6e", 2);
        if (site.type() == BuildingType.COOP || site.needsRepair()) {
            var layout = site.layout();
            if (site.type() == BuildingType.COOP) drawChicken(b, layout.inside().getFirst());
            if (site.needsRepair()) outline(b, layout.door(), "f9a263", 3);
        }
    }

    private void buildingSprite(Batch b, BuildingType type, Cell origin, int rotation, Color tint) {
        b.setColor(tint);
        b.draw(art.building(type, rotation), x(origin), y(origin),
                type.width(rotation) * tile, type.height(rotation) * tile);
    }

    private void drawPiece(Batch b, BuildingType type, Cell origin, int rotation, Color tint) {
        b.setColor(tint);
        switch (type) {
            case WALL -> b.draw(art.wall, x(origin), y(origin), tile, tile);
            case DOOR -> drawDoor(b, art.closedDoor, origin, rotation, tint);
            case WOOD_FLOOR -> b.draw(art.floor, x(origin), y(origin), tile, tile);
            case STONE_FLOOR -> b.draw(art.stoneFloor, x(origin), y(origin), tile, tile);
            case BED -> {
                float centerX = x(origin) + type.width(rotation) * tile / 2;
                float centerY = y(origin) + type.height(rotation) * tile / 2;
                float width = tile * .9f, height = tile * 2;
                b.draw(art.berth, centerX - width / 2, centerY - height / 2, width / 2, height / 2,
                        width, height, 1, 1, 90f * rotation);
            }
            default -> throw new IllegalArgumentException("Pieza de construcción desconocida");
        }
    }

    private void drawDoor(Batch b, TextureRegion texture, Cell door, int rotation, Color tint) {
        b.setColor(tint);
        b.draw(texture, x(door), y(door), tile / 2, tile / 2, tile, tile, 1, 1, 90f * rotation);
    }

    private void drawInterior(Batch b, Building site, Map<Cell, Building> floors, DoorState doorState) {
        var layout = site.layout();
        for (Cell c : layout.footprint()) {
            Building floor = floors.get(c);
            if (floor == null) sprite(b, art.floor, x(c), y(c), tile, tile);
            else if (floor.complete()) drawPiece(b, floor.type(), c, 0, Color.WHITE);
            else drawPlan(b, floor);
        }
        for (Cell c : layout.walls()) sprite(b, art.wall, x(c), y(c), tile, tile);
        Cell door = layout.door();
        drawDoor(b, doorState.open() ? art.door : art.closedDoor, door, site.rotation(), Color.WHITE);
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
            for (Cell c : layout.inside()) drawChicken(b, c);
        }
        if (site.needsRepair()) outline(b, door, "f9a263", 3);
    }

    private void drawChicken(Batch b, Cell c) {
        sprite(b, art.hen, x(c) + tile * .38f, y(c) + tile * .42f, tile * .55f, tile * .48f);
    }

    void preview(Batch b, BuildingType type, Cell origin, int rotation, Colony.Placement placement) {
        BuildingType.Layout layout = type.layout(origin, rotation);
        boolean valid = placement.valid();
        String fill = valid ? "d2e8a84d" : "dc947a55";
        String edge = valid ? "fff4ccb3" : "ffc0a8cc";
        for (Cell c : layout.footprint()) {
            rect(b, x(c), y(c), tile, tile, fill);
        }
        Color tint = color(valid ? "ffffffad" : "eda08783");
        if (type.hasRoof()) buildingSprite(b, type, origin, rotation, tint);
        else drawPiece(b, type, origin, rotation, tint);
        for (Cell c : layout.footprint()) outline(b, c, edge, 1);
        if (layout.door() != null) outline(b, layout.door(), "fff2a2", 4);
        if (layout.approach() != null) outline(b, layout.approach(), "fff2a2", 2);
        if (!valid) outline(b, placement.problem(), "b03c33", 4);
        b.setColor(Color.WHITE);
    }

    void roomPreview(Batch b, RoomPlan room, Cell door, MapSnapshot bounds, Colony.Placement placement) {
        boolean valid = placement == null || placement.valid();
        for (Cell cell : room.perimeter()) {
            if (!bounds.contains(cell.x(), cell.y())) continue;
            rect(b, x(cell), y(cell), tile, tile, valid ? "638c8177" : "dc947a77");
            outline(b, cell, valid ? "cbe3c3" : "ffc0a8", 2);
        }
        if (door != null && room.doorRotation(door) >= 0) {
            drawPiece(b, BuildingType.DOOR, door, room.doorRotation(door), Color.WHITE);
            outline(b, door, "ffe5a2", 3);
        }
        if (!valid) outline(b, placement.problem(), "b03c33", 4);
        b.setColor(Color.WHITE);
    }

    void tracePreview(Batch b, BuildingType type, Colony.Trace trace) {
        boolean valid = trace.placement().valid();
        Color tint = color(valid ? "ffffffad" : "eda08783");
        Cell min = cell(-tile, bottom - tile);
        Cell max = cell(right + tile, top + tile);
        for (Cell cell : trace.cells()) {
            if (cell.x() < min.x() || cell.x() > max.x() || cell.y() < min.y() || cell.y() > max.y()) continue;
            drawPiece(b, type, cell, 0, tint);
            outline(b, cell, valid ? "cbe3c3" : "ffc0a8", 2);
        }
        if (!valid) outline(b, trace.placement().problem(), "b03c33", 4);
        b.setColor(Color.WHITE);
    }

    void traceAnchor(Batch b, Cell cell) {
        outline(b, cell, "ffdf93", 3);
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
