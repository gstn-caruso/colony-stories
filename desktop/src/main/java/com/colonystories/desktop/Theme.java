package com.colonystories.desktop;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable;
import com.badlogic.gdx.utils.Disposable;

import java.util.List;

final class Theme implements Disposable {
    static final String DARK = "243b34",
            PANEL = "2d453b",
            ROW = "385246",
            SOFT = "adc2a8",
            GOLD = "e9be75",
            WHITE = "f4efd9",
            INK = "24392f";
    final BitmapFont body, button, small, heading, title;
    private final PixelArt art;

    Theme(PixelArt art) {
        this.art = art;
        body = font("Barlow-Regular", 19);
        button = font("Barlow-SemiBold", 18);
        small = font("Barlow-SemiBold", 15);
        heading = font("YoungSerif-Regular", 29);
        title = font("YoungSerif-Regular", 66);
    }

    private BitmapFont font(String file, int size) {
        var generator = new FreeTypeFontGenerator(Gdx.files.classpath("fonts/" + file + ".ttf"));
        var p = new FreeTypeFontGenerator.FreeTypeFontParameter();
        p.size = size;
        p.characters = FreeTypeFontGenerator.DEFAULT_CHARS + "áéíóúüñÁÉÍÓÚÜÑ¿¡·×–";
        p.minFilter = com.badlogic.gdx.graphics.Texture.TextureFilter.Linear;
        p.magFilter = p.minFilter;
        BitmapFont result = generator.generateFont(p);
        generator.dispose();
        return result;
    }

    Drawable fill(String color) {
        return new TextureRegionDrawable(art.pixel).tint(Color.valueOf(color));
    }

    Label label(String text, BitmapFont font, String color) {
        return new Label(text, new Label.LabelStyle(font, Color.valueOf(color)));
    }

    Table panel(String color) {
        Table t = new Table();
        t.setBackground(fill(color));
        return t;
    }

    TextButton button(String text, boolean accent, Runnable action) {
        var style = new TextButton.TextButtonStyle();
        style.up = fill(accent ? GOLD : ROW);
        style.over = fill(accent ? "f3d597" : "496355");
        style.down = fill(accent ? "d4ad69" : "54715e");
        style.font = button;
        style.fontColor = Color.valueOf(accent ? INK : WHITE);
        TextButton result = new TextButton(text, style);
        result.pad(5, 12, 5, 12);
        result.addListener(
                new ChangeListener() {
                    @Override
                    public void changed(ChangeEvent e, Actor actor) {
                        action.run();
                    }
                });
        return result;
    }

    TextField field(String text) {
        var style =
                new TextField.TextFieldStyle(
                        body, Color.valueOf(WHITE), fill(GOLD), fill("64836b"), fill("3a5347"));
        style.background.setLeftWidth(12);
        style.background.setRightWidth(12);
        return new TextField(text, style);
    }

    @Override
    public void dispose() {
        List.of(body, button, small, heading, title).forEach(BitmapFont::dispose);
    }
}
