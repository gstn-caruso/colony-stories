package com.colonystories.application.acceptance

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.simulation.world.WorldCalendar
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Controls the installed game on its render thread. The runner sends the native close messages. */
object WindowsSmokeAgent {
    private const val LOCK_NOTICE = "Esta partida está abierta en otra instancia. Cerrala y volvé a intentar"
    private const val RECOVERED_NOTICE = "Partida recuperada en pausa."
    private const val AUTOSAVE_TICKS = 60L
    private val clockText = Regex("[0-9]{2}:[0-9]{2}")

    @JvmStatic
    fun premain(role: String) {
        thread(name = "desktop-save-smoke", isDaemon = true) {
            try {
                val signals = Path.of(System.getProperty("colony.smoke.signals"))
                await("initializing libGDX") { Gdx.app != null }
                await("showing the main menu") { inGame { button("Nueva partida") != null } }
                val renderer = inGame { Gdx.gl.glGetString(GL20.GL_RENDERER) }
                println("OpenGL renderer: $renderer")
                if (System.getProperty("os.name").startsWith("Windows")) {
                    check(renderer.contains("llvmpipe", ignoreCase = true)) { "Expected Mesa llvmpipe, got $renderer" }
                }
                when (role) {
                    "owner" -> foundAndAdvance(signals)
                    "reader" -> recoverAfterClose(signals)
                    else -> error("Unknown smoke role: $role")
                }
            } catch (failure: Throwable) {
                failure.printStackTrace()
                exitProcess(1)
            }
        }
    }

    private fun foundAndAdvance(signals: Path) {
        val initialTick = inGame {
            click("Nueva partida")
            click("Fundar colonia")
            tick()
        }
        check(initialTick == 0L)
        inGame {
            click("Menú")
            click("Guardar partida")
        }
        await("confirming the initial save") { inGame { hasLabel("Partida guardada.") } }
        inGame { click("Seguir jugando") }
        signal(signals, "owner-saved", ProcessHandle.current().pid())

        await("the second instance seeing the lock") { Files.exists(signals.resolve("reader-locked")) }
        inGame { click("Reanudar") }
        await("the colony advancing at least three ticks") { inGame { tick() >= 3 } }
        val lastTick = inGame {
            click("Pausar")
            tick()
        }
        check(lastTick in 3 until AUTOSAVE_TICKS) { "Reached tick $lastTick before native close" }
        signal(signals, "owner-advanced", lastTick)
    }

    private fun recoverAfterClose(signals: Path) {
        inGame {
            click("Recuperar partida")
            click("Claro del Sur\n", prefix = true)
            check(hasLabel(LOCK_NOTICE)) { "Expected the lock notice when the first instance holds the save" }
        }
        signal(signals, "reader-locked", ProcessHandle.current().pid())

        await("the first instance exiting normally") { Files.exists(signals.resolve("owner-closed")) }
        val expected = Files.readString(signals.resolve("owner-advanced")).toLong()
        inGame {
            click("Claro del Sur\n", prefix = true)
            check(hasLabel(RECOVERED_NOTICE)) { "Expected the recovered colony notice" }
            check(button("Reanudar") != null && tick() == expected) { "Expected to recover paused at tick $expected" }
        }
        Thread.sleep(700)
        inGame { check(tick() == expected && button("Reanudar") != null) { "The recovered colony advanced" } }
        signal(signals, "reader-recovered", expected)
    }

    private fun tick(): Long {
        val labels = stage().root.descendants().filterIsInstance<Label>()
        val time = labels.single { clockText.matches(it.text) }.text.toString()
        // The whole smoke run is below the first midnight and the next autosave.
        val initialTime = WorldCalendar.at(0, 0).time
        return ChronoUnit.MINUTES.between(initialTime, LocalTime.parse(time)) * WorldCalendar.TICKS_PER_DAY / (24 * 60)
    }

    private fun hasLabel(text: String): Boolean =
        stage().root.descendants().filterIsInstance<Label>().any { text.contentEquals(it.text) }

    private fun button(text: String, prefix: Boolean = false): TextButton? =
        stage().root.descendants().filterIsInstance<TextButton>().singleOrNull {
            if (prefix) it.text.startsWith(text) else text.contentEquals(it.text)
        }

    private fun click(text: String, prefix: Boolean = false) {
        val button = checkNotNull(button(text, prefix)) { "Button unavailable: $text" }
        // Menus can be replaced within the same frame. Lay out the new controls before clicking.
        fun validateParents(actor: Actor) {
            actor.parent?.let(::validateParents)
            (actor as? com.badlogic.gdx.scenes.scene2d.utils.Layout)?.validate()
        }
        validateParents(button)
        val point = button.localToScreenCoordinates(Vector2(button.width / 2, button.height / 2))
        val input = Gdx.input.inputProcessor
        val x = point.x.toInt()
        val y = point.y.toInt()
        check(input.touchDown(x, y, 0, Input.Buttons.LEFT)) { "Click missed: $text at $point" }
        input.touchUp(x, y, 0, Input.Buttons.LEFT)
    }

    private fun stage(): Stage = (Gdx.input.inputProcessor as InputMultiplexer).processors.first() as Stage

    private fun Group.descendants(): Sequence<Actor> = sequence {
        for (child in children) {
            yield(child)
            if (child is Group) yieldAll(child.descendants())
        }
    }

    private fun <T> inGame(action: () -> T): T {
        val task = FutureTask(action)
        Gdx.app.postRunnable(task)
        return task.get(30, SECONDS)
    }

    private fun await(description: String, ready: () -> Boolean) {
        val deadline = System.nanoTime() + SECONDS.toNanos(60)
        while (!ready()) {
            check(System.nanoTime() < deadline) { "Timed out while $description" }
            Thread.sleep(50)
        }
    }

    private fun signal(directory: Path, name: String, value: Long) {
        val pending = Files.createTempFile(directory, name, ".tmp")
        Files.writeString(pending, value.toString())
        Files.move(pending, directory.resolve(name), ATOMIC_MOVE)
    }
}
