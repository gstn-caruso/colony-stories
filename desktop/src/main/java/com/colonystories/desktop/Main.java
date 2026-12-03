package com.colonystories.desktop;

import static com.colonystories.desktop.ColonyGame.MIN_UI_HEIGHT;
import static com.colonystories.desktop.ColonyGame.MIN_UI_WIDTH;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics.Lwjgl3Monitor;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter;
import com.colonystories.UseCases;
import com.colonystories.colonies.Colonies;
import com.colonystories.construction.Blueprints;
import com.colonystories.economy.Designations;
import com.colonystories.economy.ReadEconomy;
import com.colonystories.inspection.Inspection;
import com.colonystories.roles.Colonists;
import com.colonystories.playback.Playback;
import com.colonystories.persistence.H2SaveRepository;
import java.nio.file.Path;
import java.util.Arrays;
import org.lwjgl.glfw.GLFW;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        boolean useXWayland = configureWindowPlatform();
        Path saves = args.length == 0 ? Path.of("saves") : Path.of(args[0]);
        var useCases = new UseCases();
        var repository = new H2SaveRepository();
        Colonies.register(useCases, repository, directory -> repository.colonies(directory).stream()
                .map(saved -> new Colonies.Saved(saved.file(), saved.name(), saved.savedAt())).toList());
        Blueprints.register(useCases);
        Designations.register(useCases);
        ReadEconomy.register(useCases);
        Inspection.register(useCases);
        Colonists.register(useCases);
        Playback.register(useCases);
        var game = new ColonyGame(saves, useXWayland, useCases);

        var config = new Lwjgl3ApplicationConfiguration();
        config.setTitle("Colony Stories");
        configureWindowSize(config);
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

    private static void configureWindowSize(Lwjgl3ApplicationConfiguration config) {
        var monitor = (Lwjgl3Monitor) Lwjgl3ApplicationConfiguration.getPrimaryMonitor();
        float scale = 1f;
        if (usesPixelCoordinates()) {
            float[] contentScale = new float[1];
            int[] workWidth = new int[1];
            int[] workHeight = new int[1];
            GLFW.glfwGetMonitorContentScale(monitor.getMonitorHandle(), contentScale, null);
            GLFW.glfwGetMonitorWorkarea(monitor.getMonitorHandle(), null, null, workWidth, workHeight);
            // Leave room for the window frame when fitting the initial size to the desktop.
            float availableScale = .95f * Math.min(
                    workWidth[0] / (float) MIN_UI_WIDTH, workHeight[0] / (float) MIN_UI_HEIGHT);
            scale = Math.min(Math.max(1f, contentScale[0]), availableScale);
        }
        config.setWindowedMode(Math.round(MIN_UI_WIDTH * scale), Math.round(MIN_UI_HEIGHT * scale));
    }

    static boolean usesPixelCoordinates() {
        // Wayland and macOS already scale the framebuffer relative to the window coordinates.
        int platform = GLFW.glfwGetPlatform();
        return platform == GLFW.GLFW_PLATFORM_X11 || platform == GLFW.GLFW_PLATFORM_WIN32;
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
