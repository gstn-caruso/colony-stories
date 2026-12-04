package com.colonystories.simulation;

import com.colonystories.simulation.ColonySnapshot.Colonist;
import java.util.Objects;

public record RationDecision(long tick, long otherId, Cell ration, Status status, int predisposition, int generosity,
        int sharingBonus, int reciprocityBonus, boolean otherHungrier, int hungerPenalty, boolean urgent) {
    private static final int HUNGER_DIFF = 60;
    private static final int KEEP_HUNGER = 480;
    private static final int SHARING_THRESHOLD = 2;

    public enum Status { KEPT, PENDING, SHARED, CANCELLED }

    public RationDecision {
        Objects.requireNonNull(ration);
        Objects.requireNonNull(status);
        if (tick < 1 || otherId < 1 || predisposition < 1 || predisposition > 2 || generosity < 0 || generosity > 4
                || sharingBonus < 0 || sharingBonus > 2 || reciprocityBonus < 0 || reciprocityBonus > 2
                || hungerPenalty < 0 || hungerPenalty > 2) {
            throw new IllegalArgumentException("Decisión sobre la última ración inválida");
        }
    }

    static RationDecision evaluate(long tick, long seed, Colonist person, Colonist other, Cell ration) {
        int predisposition = person.sharingPredisposition(seed);
        int generosity = person.generosity(seed);
        int sharingBonus = person.scarcity().sharingBonus();
        int reciprocityBonus = person.scarcity().reciprocityBonus(other.id());
        boolean otherHungrier = other.hunger() - person.hunger() >= HUNGER_DIFF;
        int hungerPenalty = person.scarcity().hungerPenalty(tick);
        boolean urgent = person.hunger() >= KEEP_HUNGER;
        int score = generosity + sharingBonus + reciprocityBonus + (otherHungrier ? 1 : 0);
        Status status = !urgent && score >= SHARING_THRESHOLD + hungerPenalty ? Status.PENDING : Status.KEPT;
        return new RationDecision(tick, other.id(), ration, status, predisposition, generosity, sharingBonus,
                reciprocityBonus, otherHungrier, hungerPenalty, urgent);
    }

    RationDecision resolveShare(boolean eaten) {
        return new RationDecision(tick, otherId, ration, eaten ? Status.SHARED : Status.CANCELLED,
                predisposition, generosity, sharingBonus, reciprocityBonus, otherHungrier, hungerPenalty, urgent);
    }
}
