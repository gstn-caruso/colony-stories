package com.colonystories.desktop;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.Arrays;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        boolean useXWayland = configureWindowPlatform();
        Path saves = args.length == 0 ? Path.of("saves") : Path.of(args[0]);
        var game = new ColonyGame(saves, useXWayland);
        var config = new Lwjgl3ApplicationConfiguration();
        config.setTitle("Colony Stories");
        config.setWindowedMode(1200, 720);
        config.setWindowSizeLimits(840, 504, -1, -1);
        config.disableAudio(true);
        config.useVsync(true);
        config.setForegroundFPS(60);
        config.setWindowListener(
                new Lwjgl3WindowAdapter() {
                    @Override
                    public boolean closeRequested() {
                        return game.closeWindow();
                    }
                });
        new Lwjgl3Application(game, config);
    }

    private static boolean configureWindowPlatform() {
        if (!"wayland".equals(System.getenv("XDG_SESSION_TYPE"))) return false;
        String display = System.getenv("DISPLAY");
        if (display == null || display.isBlank()) return false;

        String desktop = System.getenv().getOrDefault("XDG_CURRENT_DESKTOP", "");
        boolean gnome = Arrays.stream(desktop.split(":")).anyMatch("GNOME"::equalsIgnoreCase);
        if (!gnome || !GLFW.glfwPlatformSupported(GLFW.GLFW_PLATFORM_X11)) return false;

        // GNOME supplies window frames for XWayland clients when libdecor cannot supply them.
        GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, GLFW.GLFW_PLATFORM_X11);
        return true;
    }
}
