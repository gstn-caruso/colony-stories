package com.colonystories.simulation;

import com.colonystories.simulation.ColonySnapshot.Action;
import com.colonystories.simulation.ColonySnapshot.Job;
import com.colonystories.simulation.ColonySnapshot.JobReason;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** The contents a colonist can recall, learned ideals, and the latest decisions. */
public record MindState(List<FoodMemory> food, Duty duty, long solidarityGuiltTick, long keptMealTick,
        Trace ration, Trace work, Trace rest, Dynamics dynamics) {
    public static final int FOOD_MEMORY_LIMIT = 4;
    public static final int PERCEPTION_RADIUS = 6;
    public static final MindState EMPTY = new MindState(List.of(), Duty.EMPTY, 0, 0, null, null, null);

    public MindState(List<FoodMemory> food, Duty duty, long solidarityGuiltTick, long keptMealTick,
            Trace ration, Trace work, Trace rest) {
        this(food, duty, solidarityGuiltTick, keptMealTick, ration, work, rest, Dynamics.EMPTY);
    }

    public MindState {
        food = List.copyOf(food);
        Objects.requireNonNull(duty);
        Objects.requireNonNull(dynamics);
        if (food.size() > FOOD_MEMORY_LIMIT || solidarityGuiltTick < 0 || keptMealTick < 0
                || new HashSet<>(food.stream().map(FoodMemory::cell).toList()).size() != food.size()) {
            throw new IllegalArgumentException("Estado mental inválido");
        }
    }

    /** Identified trait and the fate of the representation of keeping food for oneself. */
    public record Dynamics(long repressionTick, Cell substitutionTarget, long identificationFigure, long identificationTick) {
        public static final Dynamics EMPTY = new Dynamics(0, null, 0, 0);

        public Dynamics {
            if (repressionTick < 0 || (repressionTick == 0 && substitutionTarget != null) || identificationFigure < 0
                    || identificationTick < 0 || (identificationFigure == 0) != (identificationTick == 0)) {
                throw new IllegalArgumentException("Conflicto o identificación inválidos");
            }
        }

        boolean isRepressed(long tick) {
            return repressionTick > 0 && repressionTick < tick;
        }
    }

    public record FoodMemory(Cell cell, long seenTick) {
        public FoodMemory {
            Objects.requireNonNull(cell);
            if (seenTick < 1) throw new IllegalArgumentException("Recuerdo sin momento de observación");
        }
    }

    public record Duty(int gains, Job postponed, boolean learned, boolean resting, long guiltTick) {
        private static final Duty EMPTY = new Duty(0, Job.IDLE, false, false, 0);

        public Duty {
            Objects.requireNonNull(postponed);
            if (gains < 0 || gains > 2 || guiltTick < 0
                    || (postponed.action() != Action.IDLE && postponed.reason() != JobReason.OWN_PROFESSION)) {
                throw new IllegalArgumentException("Estado inválido del ideal del oficio");
            }
        }

        boolean matches(Job job) {
            if (postponed.action() == Action.IDLE) return false;
            if (postponed.equals(job)) return true;
            return postponed.action() == Action.PICK_UP && job.action() == Action.DELIVER
                    && postponed.buildingId() == job.buildingId()
                    && postponed.destination().equals(job.destination())
                    && postponed.resource() == job.resource() && postponed.units() == job.units()
                    && postponed.reason() == job.reason();
        }
    }

    public enum Decision {
        RATION, WORK, REST
    }

    public record Trace(long tick, String conscious, String preconscious, String unconscious,
            String calculation, String outcome) {
        public Trace {
            if (tick < 1) throw new IllegalArgumentException("Decisión sin momento");
            Objects.requireNonNull(conscious);
            Objects.requireNonNull(preconscious);
            Objects.requireNonNull(unconscious);
            Objects.requireNonNull(calculation);
            Objects.requireNonNull(outcome);
        }

        Trace withOutcome(String event) {
            return new Trace(tick, conscious, preconscious, unconscious, calculation, outcome + "\n" + event);
        }
    }

    MindState observeFood(List<Cell> visible, Cell position, long tick) {
        var observations = new ArrayList<FoodMemory>(FOOD_MEMORY_LIMIT);
        for (Cell cell : visible) observations.add(new FoodMemory(cell, tick));
        for (FoodMemory memory : food) {
            if (observations.size() == FOOD_MEMORY_LIMIT) break;
            if (withinDay(memory.seenTick(), tick) && position.distanceTo(memory.cell()) > PERCEPTION_RADIUS) {
                observations.add(memory);
            }
        }
        if (observations.equals(food)) return this;
        return new MindState(observations, duty, solidarityGuiltTick, keptMealTick, ration, work, rest, dynamics);
    }

    int solidarityGuilt(long tick) {
        return withinDay(solidarityGuiltTick, tick) ? 1 : 0;
    }

    int dutyGuilt(long tick) {
        return withinDay(duty.guiltTick(), tick) ? 1 : 0;
    }

    private static boolean withinDay(long eventTick, long tick) {
        return eventTick > 0 && tick - eventTick < WorldCalendar.TICKS_PER_DAY;
    }

    MindState withTrace(Decision decision, Trace trace) {
        return switch (decision) {
            case RATION -> new MindState(food, duty, solidarityGuiltTick, keptMealTick, trace, work, rest, dynamics);
            case WORK -> new MindState(food, duty, solidarityGuiltTick, keptMealTick, ration, trace, rest, dynamics);
            case REST -> new MindState(food, duty, solidarityGuiltTick, keptMealTick, ration, work, trace, dynamics);
        };
    }

    MindState note(Decision decision, String event) {
        Trace trace = switch (decision) {
            case RATION -> ration;
            case WORK -> work;
            case REST -> rest;
        };
        return trace == null ? this : withTrace(decision, trace.withOutcome(event));
    }

    MindState reserveOwnRation(long tick) {
        return new MindState(food, duty, solidarityGuiltTick, tick, ration, work, rest, dynamics);
    }

    MindState settleOwnRation(boolean ate, boolean otherHungrier, long tick) {
        if (keptMealTick == 0) return this;
        long guilt = ate && otherHungrier ? tick : solidarityGuiltTick;
        String outcome = ate ? (otherHungrier ? "Comió la ración. Aumentó la culpa ligada al ideal de compartir."
                : "Comió la ración.")
                : "Perdió la reserva de comida.";
        return new MindState(food, duty, guilt, 0, ration, work, rest, dynamics).note(Decision.RATION, outcome);
    }

    MindState resolveShare(boolean ate) {
        long guilt = ate ? 0 : solidarityGuiltTick;
        return new MindState(food, duty, guilt, keptMealTick, ration, work, rest, dynamics).note(Decision.RATION,
                ate ? "La otra persona comió. Se reforzó el ideal de compartir." : "Se canceló la cesión.");
    }

    MindState postpone(Job job) {
        if (duty.matches(job)) return this;
        return withDuty(new Duty(duty.gains(), job, duty.learned(), duty.resting(), duty.guiltTick()));
    }

    MindState beginRest(boolean leftCommitment, long tick) {
        if (duty.resting()) return this;
        long guilt = leftCommitment ? tick : duty.guiltTick();
        String outcome = leftCommitment ? "Empezó a descansar. El trabajo pendiente despertó culpa."
                : "Empezó a descansar.";
        return withDuty(new Duty(duty.gains(), Job.IDLE, duty.learned(), true, guilt)).note(Decision.REST, outcome);
    }

    MindState leaveRest(boolean recovered) {
        if (!duty.resting() && !recovered) return this;
        if (recovered) {
            return withDuty(new Duty(duty.gains(), Job.IDLE, false, false, duty.guiltTick()))
                    .note(Decision.REST, "Se recuperó y terminó el descanso.");
        }
        return withDuty(new Duty(duty.gains(), duty.postponed(), duty.learned(), false, duty.guiltTick()))
                .note(Decision.REST, "Interrumpió el descanso.");
    }

    MindState completeWork(Job job, int initialDuty) {
        if (!duty.matches(job)) {
            if (duty.guiltTick() == 0 || job.reason() != JobReason.OWN_PROFESSION) return this;
            return withDuty(new Duty(duty.gains(), duty.postponed(), duty.learned(), duty.resting(), 0))
                    .note(Decision.REST, "Cumplir con su oficio alivió la culpa.");
        }
        int gains = duty.learned() ? duty.gains() : Math.min(3 - initialDuty, duty.gains() + 1);
        String outcome = gains > duty.gains() ? "Terminó el trabajo. Se reforzó el ideal de cumplir con su oficio."
                : "Terminó el trabajo por el que había postergado el descanso.";
        return withDuty(new Duty(gains, Job.IDLE, true, duty.resting(), 0)).note(Decision.REST, outcome);
    }

    MindState abandonWork() {
        if (duty.postponed().action() == Action.IDLE) return this;
        return withDuty(new Duty(duty.gains(), Job.IDLE, duty.learned(), duty.resting(), duty.guiltTick()))
                .note(Decision.REST, "El trabajo comprometido dejó de estar disponible.");
    }

    private MindState withDuty(Duty next) {
        return new MindState(food, next, solidarityGuiltTick, keptMealTick, ration, work, rest, dynamics);
    }

    MindState withRepressedWish(long tick) {
        if (dynamics.repressionTick() != 0) return this;
        return withDynamics(new Dynamics(tick, null, dynamics.identificationFigure(), dynamics.identificationTick()))
                .note(Decision.RATION, "El yo reprimió la representación de guardar la ración para sí.");
    }

    MindState withIdentification(long figure, long tick) {
        return withDynamics(new Dynamics(dynamics.repressionTick(), dynamics.substitutionTarget(), figure, tick));
    }

    MindState pursueSubstitution(Cell target) {
        return withDynamics(new Dynamics(dynamics.repressionTick(), target,
                dynamics.identificationFigure(), dynamics.identificationTick()));
    }

    boolean isSubstitute(Job job) {
        return dynamics.substitutionTarget() != null && job.action() == Action.HARVEST && job.buildingId() == 0
                && job.reason() != JobReason.EMERGENCY_HARVEST && dynamics.substitutionTarget().equals(job.destination());
    }

    MindState finishSubstitution(Cell target) {
        if (!target.equals(dynamics.substitutionTarget())) return this;
        return withDynamics(new Dynamics(0, null, dynamics.identificationFigure(), dynamics.identificationTick()))
                .note(Decision.WORK, "La recolección dio una salida sustitutiva al deseo reprimido.");
    }

    MindState abandonSubstitution() {
        return pursueSubstitution(null);
    }

    private MindState withDynamics(Dynamics next) {
        return new MindState(food, duty, solidarityGuiltTick, keptMealTick, ration, work, rest, next);
    }
}
