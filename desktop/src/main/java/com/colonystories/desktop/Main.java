package com.colonystories.desktop;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter;

import java.nio.file.Path;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        Path saves = args.length == 0 ? Path.of("saves") : Path.of(args[0]);
        var game = new ColonyGame(saves);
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
}
