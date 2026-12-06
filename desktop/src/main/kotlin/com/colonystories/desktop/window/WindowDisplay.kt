package com.colonystories.desktop.window

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics
import org.lwjgl.glfw.GLFW
import org.lwjgl.glfw.GLFWWindowContentScaleCallbackI
import kotlin.math.max

/** Sigue la escala del monitor y restaura los límites de la ventana al salir de pantalla completa. */
internal class WindowDisplay(private val useXWayland: Boolean) {
    var scale = 1f
        private set

    private var windowedWidth = 0
    private var windowedHeight = 0
    private var windowedX = 0
    private var windowedY = 0
    private var restoreWindowedBounds = false

    fun watchScale(onChange: (width: Int, height: Int) -> Unit) {
        if (!usesPixelCoordinates()) return
        val handle = (Gdx.graphics as Lwjgl3Graphics).window.windowHandle
        val contentScale = FloatArray(1)
        GLFW.glfwGetWindowContentScale(handle, contentScale, null)
        scale = max(1f, contentScale[0])
        GLFW.glfwSetWindowContentScaleCallback(
            handle,
            GLFWWindowContentScaleCallbackI { _, xScale, _ ->
                Gdx.app.postRunnable {
                    scale = max(1f, xScale)
                    onChange(Gdx.graphics.width, Gdx.graphics.height)
                }
            },
        )
    }

    fun setFullscreen(fullscreen: Boolean): Boolean {
        val graphics = Gdx.graphics
        if (fullscreen == graphics.isFullscreen) return true
        if (fullscreen) {
            restoreWindowedBounds = false
            windowedWidth = graphics.width
            windowedHeight = graphics.height
            if (useXWayland) {
                val window = (graphics as Lwjgl3Graphics).window
                windowedX = window.positionX
                windowedY = window.positionY
            }
            return graphics.setFullscreenMode(graphics.displayMode)
        }
        val switched = graphics.setWindowedMode(windowedWidth, windowedHeight)
        restoreWindowedBounds = useXWayland && switched
        return switched
    }

    fun restoreBoundsOnResize() {
        if (!restoreWindowedBounds || Gdx.graphics.isFullscreen) return
        restoreWindowedBounds = false
        // Reapply the client bounds after Mutter attaches the frame.
        Gdx.app.postRunnable {
            if (Gdx.graphics.isFullscreen) return@postRunnable
            val window = (Gdx.graphics as Lwjgl3Graphics).window
            GLFW.glfwSetWindowSize(window.windowHandle, windowedWidth, windowedHeight)
            window.setPosition(windowedX, windowedY)
        }
    }

    fun dispose() {
        if (!usesPixelCoordinates()) return
        val handle = (Gdx.graphics as Lwjgl3Graphics).window.windowHandle
        GLFW.glfwSetWindowContentScaleCallback(handle, null)?.free()
    }
}

internal fun usesPixelCoordinates(): Boolean {
    // Wayland and macOS already scale the framebuffer relative to the window coordinates.
    val platform = GLFW.glfwGetPlatform()
    return platform == GLFW.GLFW_PLATFORM_X11 || platform == GLFW.GLFW_PLATFORM_WIN32
}
