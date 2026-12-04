package com.colonystories.desktop;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Disposable;

import java.util.List;

final class Theme implements Disposable {
    static final String DARK = "20241f",
            PANEL = "292e27",
            ROW = "333a31",
            LINE = "494d40",
            SOFT = "b9beb0",
            GOLD = "d9b477",
            WHITE = "f3efe4",
            INK = "221c15";
    private static final int FONT_RASTER_SCALE = 2;
    final BitmapFont body, button, small, hudTitle, heading, title;
    private final PixelArt art;

    Theme(PixelArt art) {
        this.art = art;
        body = font("Barlow-Regular", 19);
        button = font("Barlow-SemiBold", 18);
        small = font("Barlow-SemiBold", 15);
        hudTitle = font("Barlow-SemiBold", 23);
        heading = font("YoungSerif-Regular", 29);
        title = font("YoungSerif-Regular", 66);
    }

    private BitmapFont font(String file, int size) {
        var generator = new FreeTypeFontGenerator(Gdx.files.classpath("fonts/" + file + ".ttf"));
        var p = new FreeTypeFontGenerator.FreeTypeFontParameter();
        p.size = size * FONT_RASTER_SCALE;
        p.characters = FreeTypeFontGenerator.DEFAULT_CHARS + "áéíóúüñÁÉÍÓÚÜÑ¿¡·×–−";
        p.minFilter = com.badlogic.gdx.graphics.Texture.TextureFilter.Linear;
        p.magFilter = p.minFilter;
        BitmapFont result = generator.generateFont(p);
        result.getData().setScale(1f / FONT_RASTER_SCALE);
        result.setUseIntegerPositions(false);
        generator.dispose();
        return result;
    }

    Drawable fill(String color) {
        return new TextureRegionDrawable(art.pixel).tint(Color.valueOf(color));
    }

    private Drawable frame(String color, String edge) {
        Drawable border = fill(edge);
        Drawable face = fill(color);
        return new BaseDrawable() {
            @Override
            public void draw(Batch batch, float x, float y, float width, float height) {
                border.draw(batch, x, y, width, height);
                face.draw(batch, x + 1, y + 1, width - 2, height - 2);
            }
        };
    }

    Label label(String text, BitmapFont font, String color) {
        return new Label(text, new Label.LabelStyle(font, Color.valueOf(color)));
    }

    Table panel(String color) {
        Table t = new Table();
        t.setBackground(fill(color));
        return t;
    }

    Table hudPanel(String color) {
        Table table = new Table();
        table.setBackground(frame(color, LINE));
        return table;
    }

    TextButton button(String text, boolean accent, Runnable action) {
        return button(text, accent, action, button, 12);
    }

    TextButton compactButton(String text, boolean accent, Runnable action) {
        return button(text, accent, action, small, 6);
    }

    private TextButton button(String text, boolean accent, Runnable action, BitmapFont font, int padding) {
        var style = new TextButton.TextButtonStyle();
        style.up = frame(accent ? GOLD : ROW, accent ? "efcc94" : LINE);
        style.over = frame(accent ? "e8c995" : "414a3c", accent ? "f4d9aa" : "6d7461");
        style.down = frame(accent ? "c7a069" : "47503f", accent ? GOLD : "85886e");
        style.font = font;
        style.fontColor = Color.valueOf(accent ? INK : WHITE);
        TextButton result = new TextButton(text, style);
        result.pad(5, padding, 5, padding);
        onClick(result, action);
        return result;
    }

    Button command(
            String text, PixelArt.CommandIcon icon, String key, boolean active, Runnable action) {
        Button result = new Button(new Button.ButtonStyle(
                frame(active ? "42392b" : ROW, active ? GOLD : LINE),
                frame("514633", GOLD),
                frame(active ? "514633" : "414a3c", active ? GOLD : "6d7461")));
        String color = active ? GOLD : WHITE;
        Image image = new Image(art.commands.get(icon));
        image.setColor(Color.valueOf(color));
        result.pad(0, 5, 0, 5);
        result.add(image).size(18).padRight(5);
        result.add(label(text, button, color)).left().expandX();
        if (key != null) {
            Label shortcut = label(key, small, active ? GOLD : SOFT);
            shortcut.setAlignment(Align.center);
            shortcut.getStyle().background = fill(DARK);
            result.add(shortcut).size(18).padLeft(5);
        }
        onClick(result, action);
        return result;
    }

    private void onClick(Button target, Runnable action) {
        target.addListener(
                new ChangeListener() {
                    @Override
                    public void changed(ChangeEvent e, Actor actor) {
                        action.run();
                    }
                });
    }

    TextButton displayOption(String text, Runnable action) {
        return checkable(button(text, false, action));
    }

    TextButton compactOption(String text, Runnable action) {
        return checkable(compactButton(text, false, action));
    }

    private TextButton checkable(TextButton result) {
        var style = result.getStyle();
        style.checked = fill(GOLD);
        style.checkedOver = fill("f3d597");
        style.checkedFontColor = Color.valueOf(INK);
        style.checkedOverFontColor = style.checkedFontColor;
        result.setProgrammaticChangeEvents(false);
        return result;
    }

    TextField field(String text) {
        var style =
                new TextField.TextFieldStyle(
                        body, Color.valueOf(WHITE), fill(GOLD), fill("66563d"), frame(ROW, LINE));
        style.background.setLeftWidth(12);
        style.background.setRightWidth(12);
        return new TextField(text, style);
    }

    @Override
    public void dispose() {
        List.of(body, button, small, hudTitle, heading, title).forEach(BitmapFont::dispose);
    }
}
