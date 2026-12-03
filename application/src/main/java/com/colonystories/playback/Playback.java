package com.colonystories.playback;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.WorldState;

/** Session playback state shared by pause, speed and frame commands. */
public final class Playback {
    public record Frame(WorldState world, float seconds) {}
    public record Status(boolean paused, int speed) {}
    public static final UseCases.Key<Void, Void> START_SESSION = new UseCases.Key<>("playback.startSession");
    public static final UseCases.Key<Void, Void> TOGGLE_PAUSE = new UseCases.Key<>("playback.togglePause");
    public static final UseCases.Key<Void, Void> PAUSE = new UseCases.Key<>("playback.pause");
    public static final UseCases.Key<Void, Void> CYCLE_SPEED = new UseCases.Key<>("playback.cycleSpeed");
    public static final UseCases.Key<Frame, Integer> ADVANCE_FRAME = new UseCases.Key<>("playback.advanceFrame");
    public static final UseCases.Key<Void, Status> STATUS = new UseCases.Key<>("playback.status");

    private boolean paused;
    private int speed = 1;
    private float accumulator;

    private Playback() {}

    public static void register(UseCases useCases) {
        Playback playback = new Playback();
        useCases.register(START_SESSION, new StartSession(playback));
        useCases.register(TOGGLE_PAUSE, new TogglePause(playback));
        useCases.register(PAUSE, new Pause(playback));
        useCases.register(CYCLE_SPEED, new CycleSpeed(playback));
        useCases.register(ADVANCE_FRAME, new AdvanceFrame(playback));
        useCases.register(STATUS, ignored -> new Status(playback.paused, playback.speed));
    }

    private record StartSession(Playback playback) implements UseCase<Void, Void> {
        @Override
        public Void execute(Void ignored) {
            playback.paused = true;
            playback.speed = 1;
            playback.accumulator = 0;
            return null;
        }
    }

    private record TogglePause(Playback playback) implements UseCase<Void, Void> {
        @Override
        public Void execute(Void ignored) {
            playback.paused = !playback.paused;
            playback.accumulator = 0;
            return null;
        }
    }

    private record Pause(Playback playback) implements UseCase<Void, Void> {
        @Override
        public Void execute(Void ignored) {
            playback.paused = true;
            playback.accumulator = 0;
            return null;
        }
    }

    private record CycleSpeed(Playback playback) implements UseCase<Void, Void> {
        @Override
        public Void execute(Void ignored) {
            playback.speed = playback.speed == 32 ? 1 : playback.speed * 2;
            return null;
        }
    }

    private record AdvanceFrame(Playback playback) implements UseCase<Frame, Integer> {
        @Override
        public Integer execute(Frame input) {
            if (playback.paused) return 0;
            playback.accumulator += input.seconds() * 5 * playback.speed;
            int ticks = (int) playback.accumulator;
            if (ticks > 0) {
                input.world().advanceTicks(ticks);
                playback.accumulator -= ticks;
            }
            return ticks;
        }
    }
}
