package com.colonystories.desktop;

import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.utils.Disposable;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.MapSnapshot;
import com.colonystories.simulation.WorldSnapshot;

import java.util.Set;

final class Minimap extends Actor implements Disposable {
    private static final Color CAMERA = Color.valueOf("ead8a2"), PERSON = Color.valueOf("fff5d2"),
            CABIN = Color.valueOf("c7825d"), DEPOT = Color.valueOf("a3b5b1"),
            COOP = Color.valueOf("c6a168"), PLAN = Color.valueOf("7faaa7");
    private final MapPainter camera;
    private final TextureRegion pixel;
    private final Rectangle visible = new Rectangle();
    private WorldSnapshot world;
    private MapSnapshot terrain;
    private Set<Cell> trees = Set.of();
    private Texture background;

    Minimap(MapPainter camera, TextureRegion pixel) {
        this.camera = camera;
        this.pixel = pixel;
        addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
                if (button != Input.Buttons.LEFT || terrain == null) return false;
                navigate(x, y);
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                navigate(x, y);
            }
        });
    }

    private void navigate(float x, float y) {
        camera.centerOn(x * terrain.width() / getWidth(), y * terrain.height() / getHeight());
    }

    void show(WorldSnapshot snapshot) {
        world = snapshot;
        var currentTrees = world.colony().trees().keySet();
        if (world.map().equals(terrain) && currentTrees.equals(trees)) return;
        terrain = world.map();
        trees = currentTrees;
        var pixels = new Pixmap(terrain.width(), terrain.height(), Pixmap.Format.RGBA8888);
        try {
            for (int y = 0; y < terrain.height(); y++) {
                for (int x = 0; x < terrain.width(); x++) {
                    int color = switch (terrain.terrainAt(x, y)) {
                        case WATER -> 0x476d72ff;
                        case SAND -> 0xb1a077ff;
                        case GRASS -> 0x687e51ff;
                        case SOIL -> 0x958357ff;
                        case STONE -> 0x8e9084ff;
                    };
                    pixels.drawPixel(x, terrain.height() - 1 - y, color);
                }
            }
            for (Cell tree : trees) pixels.drawPixel(tree.x(), terrain.height() - 1 - tree.y(), 0x3c553cff);
            if (background == null || background.getWidth() != pixels.getWidth()
                    || background.getHeight() != pixels.getHeight()) {
                dispose();
                background = new Texture(pixels);
                background.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
            } else {
                background.draw(pixels, 0, 0);
            }
        } finally {
            pixels.dispose();
        }
    }

    @Override
    public void draw(Batch batch, float parentAlpha) {
        if (background == null) return;
        float x = getX(), y = getY();
        float width = getWidth(), height = getHeight();
        float cellWidth = width / terrain.width(), cellHeight = height / terrain.height();
        batch.setColor(Color.WHITE);
        batch.draw(background, x, y, width, height);
        for (var site : world.colony().buildings()) {
            batch.setColor(site.complete() ? switch (site.type()) {
                case CABIN -> CABIN;
                case DEPOT -> DEPOT;
                case COOP -> COOP;
                case WALL, DOOR, BED, WOOD_FLOOR -> CABIN;
                case STONE_FLOOR -> DEPOT;
            } : PLAN);
            batch.draw(pixel, x + site.origin().x() * cellWidth, y + site.origin().y() * cellHeight,
                    site.type().width(site.rotation()) * cellWidth, site.type().height(site.rotation()) * cellHeight);
        }

        batch.setColor(PERSON);
        for (var person : world.colony().colonists()) {
            batch.draw(pixel, x + (person.position().x() + .5f) * cellWidth - 1.5f,
                    y + (person.position().y() + .5f) * cellHeight - 1.5f, 3, 3);
        }

        camera.visibleCells(visible);
        float left = Math.clamp(visible.x * cellWidth, 0, width - 1);
        float right = Math.clamp((visible.x + visible.width) * cellWidth, left + 1, width);
        float bottom = Math.clamp(visible.y * cellHeight, 0, height - 1);
        float top = Math.clamp((visible.y + visible.height) * cellHeight, bottom + 1, height);
        batch.setColor(CAMERA);
        batch.draw(pixel, x + left, y + bottom, right - left, 1);
        batch.draw(pixel, x + left, y + top - 1, right - left, 1);
        batch.draw(pixel, x + left, y + bottom, 1, top - bottom);
        batch.draw(pixel, x + right - 1, y + bottom, 1, top - bottom);
        batch.setColor(Color.WHITE);
    }

    @Override
    public void dispose() {
        if (background != null) background.dispose();
    }
}
