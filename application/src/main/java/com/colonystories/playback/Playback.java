package com.colonystories.playback;

import com.colonystories.UseCase;
import com.colonystories.simulation.WorldState;

/** Session playback state shared by pause, speed and frame commands. */
public final class Playback {
    private boolean paused;
    private int speed = 1;
    private float accumulator;

    public boolean paused() {
        return paused;
    }

    public int speed() {
        return speed;
    }

    public static final class StartSession implements UseCase<Playback, Void> {
        @Override
        public Void execute(Playback playback) {
            playback.paused = true;
            playback.speed = 1;
            playback.accumulator = 0;
            return null;
        }
    }

    public static final class TogglePause implements UseCase<Playback, Void> {
        @Override
        public Void execute(Playback playback) {
            playback.paused = !playback.paused;
            playback.accumulator = 0;
            return null;
        }
    }

    public static final class Pause implements UseCase<Playback, Void> {
        @Override
        public Void execute(Playback playback) {
            playback.paused = true;
            playback.accumulator = 0;
            return null;
        }
    }

    public static final class CycleSpeed implements UseCase<Playback, Void> {
        @Override
        public Void execute(Playback playback) {
            playback.speed = playback.speed == 32 ? 1 : playback.speed * 2;
            return null;
        }
    }

    public record AdvanceFrame(WorldState world, float seconds) implements UseCase<Playback, Integer> {
        @Override
        public Integer execute(Playback playback) {
            if (playback.paused) return 0;
            playback.accumulator += seconds * 5 * playback.speed;
            int ticks = (int) playback.accumulator;
            if (ticks > 0) {
                world.advanceTicks(ticks);
                playback.accumulator -= ticks;
            }
            return ticks;
        }
    }
}
