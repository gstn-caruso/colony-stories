package com.colonystories.desktop.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator.FreeTypeFontParameter
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.Button.ButtonStyle
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Label.LabelStyle
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.TextButton.TextButtonStyle
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.ui.TextField.TextFieldStyle
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.Scaling
import com.colonystories.desktop.art.PixelArt
import com.colonystories.desktop.art.PixelArt.CommandIcon

internal class Theme(private val art: PixelArt) : Disposable {
    val body: BitmapFont
    val button: BitmapFont
    val small: BitmapFont
    val hudTitle: BitmapFont
    val heading: BitmapFont
    val title: BitmapFont

    init {
        body = font("Barlow-Regular", 19)
        button = font("Barlow-SemiBold", 18)
        small = font("Barlow-SemiBold", 15)
        hudTitle = font("Barlow-SemiBold", 23)
        heading = font("YoungSerif-Regular", 29)
        title = font("YoungSerif-Regular", 66)
    }

    private fun font(file: String, size: Int): BitmapFont {
        val generator = FreeTypeFontGenerator(Gdx.files.classpath("fonts/" + file + ".ttf"))
        val p = FreeTypeFontParameter()
        p.size = size * FONT_RASTER_SCALE
        p.characters = FreeTypeFontGenerator.DEFAULT_CHARS + "áéíóúüñÁÉÍÓÚÜÑ¿¡·×–−…"
        p.minFilter = Texture.TextureFilter.Linear
        p.magFilter = p.minFilter
        val result = generator.generateFont(p)
        result.getData().setScale(1f / FONT_RASTER_SCALE)
        result.setUseIntegerPositions(false)
        generator.dispose()
        return result
    }

    fun fill(color: String): Drawable {
        return TextureRegionDrawable(art.pixel).tint(Color.valueOf(color))
    }

    private fun frame(color: String, edge: String): Drawable {
        val border = fill(edge)
        val face = fill(color)
        return object : BaseDrawable() {
            override fun draw(batch: Batch?, x: Float, y: Float, width: Float, height: Float) {
                border.draw(batch, x, y, width, height)
                face.draw(batch, x + 1, y + 1, width - 2, height - 2)
            }
        }
    }

    fun label(text: String?, font: BitmapFont?, color: String): Label {
        return Label(text, LabelStyle(font, Color.valueOf(color)))
    }

    fun panel(color: String): Table {
        val t = Table()
        t.setBackground(fill(color))
        return t
    }

    fun hudPanel(color: String): Table {
        val table = Table()
        table.setBackground(frame(color, LINE))
        return table
    }

    fun button(text: String?, accent: Boolean, action: () -> Unit): TextButton {
        return button(text, accent, action, button, 12)
    }

    fun compactButton(text: String?, accent: Boolean, action: () -> Unit): TextButton {
        return button(text, accent, action, small, 6)
    }

    private fun button(
        text: String?,
        accent: Boolean,
        action: () -> Unit,
        font: BitmapFont,
        padding: Int,
    ): TextButton {
        val style = TextButtonStyle()
        style.up = frame(if (accent) GOLD else ROW, if (accent) "efcc94" else LINE)
        style.over = frame(if (accent) "e8c995" else "414a3c", if (accent) "f4d9aa" else "6d7461")
        style.down = frame(if (accent) "c7a069" else "47503f", if (accent) GOLD else "85886e")
        style.font = font
        style.fontColor = Color.valueOf(if (accent) INK else WHITE)
        val result = TextButton(text, style)
        result.pad(5f, padding.toFloat(), 5f, padding.toFloat())
        onClick(result, action)
        return result
    }

    fun command(
        text: String?,
        icon: CommandIcon?,
        key: String?,
        active: Boolean,
        action: () -> Unit,
    ): Button {
        val result = selectionButton(active, action)
        val color: String = if (active) GOLD else WHITE
        val image = Image(art.commands.get(icon))
        image.setColor(Color.valueOf(color))
        result.pad(0f, 8f, 0f, 8f)
        result.add<Image?>(image).size(18f).padRight(5f)
        result.add<Label?>(label(text, button, color)).left().expandX()
        if (key != null) {
            val shortcut = label(key, small, if (active) GOLD else SOFT)
            shortcut.setAlignment(Align.center)
            shortcut.getStyle().background = fill(DARK)
            result.add<Label?>(shortcut).size(18f).padLeft(5f)
        }
        return result
    }

    fun illustratedChoice(
        title: String,
        detail: Label,
        sprite: TextureRegion,
        active: Boolean,
        action: () -> Unit,
    ): Button {
        val result = selectionButton(active, action)
        result.pad(5f, 8f, 5f, 8f)
        val image = Image(sprite).apply { setScaling(Scaling.fit) }
        result.add(image).size(32f).padRight(8f)
        val text = Table().left()
        text.add(label(title, button, if (active) GOLD else WHITE).apply { setEllipsis(true) })
            .minWidth(0f).growX().row()
        detail.setEllipsis(true)
        text.add(detail).minWidth(0f).growX()
        result.add(text).minWidth(0f).growX()
        return result
    }

    private fun selectionButton(active: Boolean, action: () -> Unit): Button {
        val result = Button(
            ButtonStyle(
                frame(if (active) "42392b" else ROW, if (active) GOLD else LINE),
                frame("514633", GOLD),
                frame(if (active) "514633" else "414a3c", if (active) GOLD else "6d7461"),
            )
        )
        onClick(result, action)
        return result
    }

    fun verticalScroll(content: Actor): ScrollPane {
        val style = ScrollPane.ScrollPaneStyle().apply {
            vScrollKnob = fill(SOFT).apply { minWidth = 4f }
        }
        return ScrollPane(content, style).apply {
            setScrollingDisabled(true, false)
            setScrollbarsOnTop(true)
            setFadeScrollBars(false)
            setFlickScroll(false)
        }
    }

    private fun onClick(target: Button, action: () -> Unit) {
        target.addListener(
            object : ChangeListener() {
                override fun changed(e: ChangeEvent?, actor: Actor?) {
                    action()
                }
            }
        )
    }

    fun displayOption(text: String, action: () -> Unit): TextButton {
        return checkable(button(text, false, action))
    }

    fun compactOption(text: String?, action: () -> Unit): TextButton {
        return checkable(compactButton(text, false, action))
    }

    private fun checkable(result: TextButton): TextButton {
        val style = result.getStyle()
        style.checked = fill(GOLD)
        style.checkedOver = fill("f3d597")
        style.checkedFontColor = Color.valueOf(INK)
        style.checkedOverFontColor = style.checkedFontColor
        result.setProgrammaticChangeEvents(false)
        return result
    }

    fun field(text: String): TextField {
        val style =
            TextFieldStyle(
                body,
                Color.valueOf(WHITE),
                fill(GOLD),
                fill("66563d"),
                frame(ROW, LINE),
            )
        style.background.setLeftWidth(12f)
        style.background.setRightWidth(12f)
        return TextField(text, style)
    }

    override fun dispose() {
        for (font in listOf(body, button, small, hudTitle, heading, title)) {
            font.dispose()
        }
    }

    companion object {
        const val DARK: String = "20241f"
        const val PANEL: String = "292e27"
        const val ROW: String = "333a31"
        const val LINE: String = "494d40"
        const val SOFT: String = "b9beb0"
        const val GOLD: String = "d9b477"
        const val WHITE: String = "f3efe4"
        const val INK: String = "221c15"
        const val ALERT: String = "efaa91"
        private const val FONT_RASTER_SCALE = 2
    }
}
