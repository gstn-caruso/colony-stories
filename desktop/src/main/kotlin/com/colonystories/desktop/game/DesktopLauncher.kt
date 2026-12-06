package com.colonystories.desktop.game

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics.Lwjgl3Monitor
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter
import com.colonystories.desktop.game.ColonyGame.Companion.MIN_UI_HEIGHT
import com.colonystories.desktop.game.ColonyGame.Companion.MIN_UI_WIDTH
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.saves.AutosaveInterval
import com.colonystories.desktop.window.usesPixelCoordinates
import java.nio.file.Path
import kotlin.math.roundToInt
import org.lwjgl.glfw.GLFW

/** Inicia libGDX y adapta el tamaño y el cierre de la ventana al sistema gráfico. */
fun launchDesktop(saves: Path, useCases: UseCases, autosaveTicks: Long = AutosaveInterval.DEFAULT_TICKS) {
    val useXWayland = configureWindowPlatform()
    val game = ColonyGame(saves, useXWayland, useCases, autosaveTicks)

    val config =
        Lwjgl3ApplicationConfiguration().apply {
            setTitle("Colony Stories")
            configureWindowSize(this)
            setWindowSizeLimits(840, 504, -1, -1)
            disableAudio(true)
            useVsync(true)
            setForegroundFPS(60)
            setWindowListener(
                object : Lwjgl3WindowAdapter() {
                    override fun closeRequested(): Boolean = game.closeWindow()
                }
            )
        }
    Lwjgl3Application(game, config)
}

private fun configureWindowSize(config: Lwjgl3ApplicationConfiguration) {
    val monitor = Lwjgl3ApplicationConfiguration.getPrimaryMonitor() as Lwjgl3Monitor
    val scale =
        if (usesPixelCoordinates()) {
            val contentScale = FloatArray(1)
            val workWidth = IntArray(1)
            val workHeight = IntArray(1)
            GLFW.glfwGetMonitorContentScale(monitor.monitorHandle, contentScale, null)
            GLFW.glfwGetMonitorWorkarea(monitor.monitorHandle, null, null, workWidth, workHeight)
            // Leave room for the window frame when fitting the initial size to the desktop.
            val availableScale =
                0.95f *
                    minOf(
                        workWidth[0].toFloat() / MIN_UI_WIDTH,
                        workHeight[0].toFloat() / MIN_UI_HEIGHT,
                    )
            minOf(maxOf(1f, contentScale[0]), availableScale)
        } else {
            1f
        }
    config.setWindowedMode(
        (MIN_UI_WIDTH * scale).roundToInt(),
        (MIN_UI_HEIGHT * scale).roundToInt(),
    )
}

private fun configureWindowPlatform(): Boolean {
    if (System.getenv("XDG_SESSION_TYPE") != "wayland") return false
    if (System.getenv("DISPLAY").isNullOrBlank()) return false
    val gnome =
        System.getenv("XDG_CURRENT_DESKTOP").orEmpty().split(':').any {
            it.equals("GNOME", ignoreCase = true)
        }
    if (!gnome || !GLFW.glfwPlatformSupported(GLFW.GLFW_PLATFORM_X11)) return false

    // GNOME supplies window frames for XWayland clients when libdecor cannot supply them.
    GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, GLFW.GLFW_PLATFORM_X11)
    return true
}
