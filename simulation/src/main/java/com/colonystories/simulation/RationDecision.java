package com.colonystories.simulation;

import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.MindState.Trace;
import java.util.Objects;

public record RationDecision(long tick, long otherId, Cell ration, Status status, int predisposition, int generosity,
        int sharingBonus, int reciprocityBonus, boolean otherHungrier, int hungerPenalty, boolean urgent) {
    private static final int HUNGER_DIFF = 60;
    static final int KEEP_HUNGER = 480;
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

    record Evaluation(RationDecision decision, boolean harvest, boolean repression, Trace trace) {}

    static Evaluation evaluate(long tick, long seed, Colonist person, Colonist other, Cell ration,
            Cell alternative, int travelTicks, String unavailable) {
        int predisposition = person.sharingPredisposition(seed);
        int generosity = person.generosity(seed);
        int sharingBonus = person.scarcity().sharingBonus();
        int reciprocityBonus = person.scarcity().reciprocityBonus(other.id());
        boolean otherHungrier = other.hunger() - person.hunger() >= HUNGER_DIFF;
        int hungerPenalty = person.scarcity().hungerPenalty(tick);
        int guilt = person.mind().solidarityGuilt(tick);
        boolean urgent = person.hunger() >= KEEP_HUNGER;
        int otherHungerBonus = otherHungrier ? 1 : 0;
        int shareScore = generosity + sharingBonus + reciprocityBonus + otherHungerBonus + guilt
                - SHARING_THRESHOLD - hungerPenalty;
        boolean harvest = !urgent && alternative != null && shareScore + 1 >= 0;
        boolean share = !urgent && (shareScore >= 0 || harvest);
        boolean conflict = share && !harvest && generosity >= SHARING_THRESHOLD && other.hunger() >= person.hunger()
                && (person.hunger() >= (KEEP_HUNGER + ColonySnapshot.HUNGER_CRITICAL) / 2 || hungerPenalty > 0);
        Status status = share ? Status.PENDING : Status.KEPT;
        var decision = new RationDecision(tick, other.id(), ration, status, predisposition, generosity, sharingBonus,
                reciprocityBonus, otherHungrier, hungerPenalty, urgent);
        boolean visible = alternative != null
                && person.position().distanceTo(alternative) <= MindState.PERCEPTION_RADIUS;
        String conscious = "Hambre propia " + person.hunger() + " · " + other.name() + " " + other.hunger()
                + " · Una ración en " + coordinates(ration);
        if (visible) conscious += " · Comida visible en " + coordinates(alternative);
        String recalled = alternative != null && !visible
                ? "Evocó la representación de una fuente de comida en " + coordinates(alternative) : "";
        String unconscious = "Ello · satisfacción inmediata según el principio de placer"
                + "\nHuellas mnémicas de privación −" + hungerPenalty
                + "\nSuperyó · ideal de compartir " + generosity + " + culpa inconsciente " + guilt;
        String calculation = "Quedarse con la ración 0"
                + "\nCeder " + shareScore + " = ideal de compartir " + generosity + " + ayuda recibida " + sharingBonus
                + " + reciprocidad " + reciprocityBonus + " + hambre ajena " + otherHungerBonus
                + " + culpa " + guilt + " − umbral " + SHARING_THRESHOLD + " − huellas de privación " + hungerPenalty;
        if (alternative == null) calculation += "\nCeder y recolectar · " + unavailable;
        else calculation += "\nCeder y recolectar " + (shareScore + 1) + " · ruta de " + travelTicks + " ticks";
        calculation += urgent ? "\nComer tiene prioridad con hambre propia de al menos " + KEEP_HUNGER
                : "\nDesempate · recolectar, ceder, quedarse";
        String outcome = harvest ? "Cedió la ración y salió a recolectar."
                : share ? "Cedió la ración. Espera que " + other.name() + " la coma." : "Se reservó la ración.";
        return new Evaluation(decision, harvest, conflict, new Trace(tick, conscious, recalled, unconscious,
                calculation, outcome));
    }

    private static String coordinates(Cell cell) {
        return "(" + cell.x() + ", " + cell.y() + ")";
    }

    RationDecision resolveShare(boolean eaten) {
        return new RationDecision(tick, otherId, ration, eaten ? Status.SHARED : Status.CANCELLED,
                predisposition, generosity, sharingBonus, reciprocityBonus, otherHungrier, hungerPenalty, urgent);
    }
}
