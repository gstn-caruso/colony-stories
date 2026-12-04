package com.colonystories.inspection;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony.Activity;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.Building;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.MindState.Trace;
import com.colonystories.simulation.RationDecision;
import com.colonystories.simulation.WorldState;
import java.util.ArrayList;
import java.util.Optional;

public final class Inspection {
    public record CellRequest(WorldState world, Cell cell, long previousPersonId, ColonySnapshot view) {}
    public record ActivityRequest(WorldState world, Colonist person) {}
    public record LastRationRequest(ColonySnapshot colony, Colonist person) {}
    public record RationReport(RationDecision.Status status, String summary, int sharingIdeal, String reasons) {}
    public record MindRequest(ColonySnapshot colony, Colonist person, long seed) {}
    public record MindReport(int sharingIdeal, int workIdeal, String identification, boolean repressed,
            Trace ration, Trace work, Trace rest) {}
    public static final UseCases.Key<CellRequest, Selection> INSPECT_CELL = new UseCases.Key<>("inspection.cell");
    public static final UseCases.Key<ActivityRequest, Activity> ACTIVITY = new UseCases.Key<>("inspection.activity");
    public static final UseCases.Key<LastRationRequest, Optional<RationReport>> LAST_RATION =
            new UseCases.Key<>("inspection.lastRation");
    public static final UseCases.Key<MindRequest, MindReport> MIND = new UseCases.Key<>("inspection.mind");

    public static void register(UseCases useCases) {
        useCases.register(INSPECT_CELL, new InspectCell());
        useCases.register(ACTIVITY, input -> input.world().colony().activityDetails(input.person()));
        useCases.register(LAST_RATION, Inspection::lastRation);
        useCases.register(MIND, Inspection::mind);
    }

    private Inspection() {}

    public record Selection(long personId, long buildingId, Cell cell) {}

    private static MindReport mind(MindRequest input) {
        Colonist person = input.person();
        var dynamics = person.mind().dynamics();
        String identification = "";
        if (dynamics.identificationFigure() > 0) {
            identification = input.colony().colonists().stream()
                    .filter(candidate -> candidate.id() == dynamics.identificationFigure())
                    .findFirst().orElseThrow().name();
        }
        return new MindReport(person.generosity(input.seed()), person.duty(input.seed()),
                identification, dynamics.repressionTick() != 0, person.mind().ration(),
                person.mind().work(), person.mind().rest());
    }

    private static Optional<RationReport> lastRation(LastRationRequest input) {
        Colonist chooser = input.person();
        RationDecision decision = chooser.scarcity().lastDecision();
        for (Colonist candidate : input.colony().colonists()) {
            RationDecision recent = candidate.scarcity().lastDecision();
            if (recent != null && recent.otherId() == input.person().id()
                    && (decision == null || recent.tick() > decision.tick())) {
                chooser = candidate;
                decision = recent;
            }
        }
        if (decision == null) return Optional.empty();
        long otherId = decision.otherId();
        String other = input.colony().colonists().stream().filter(person -> person.id() == otherId)
                .findFirst().orElseThrow().name();
        String summary = decision.status() == RationDecision.Status.KEPT
                ? chooser.name() + " se reservó la ración"
                : chooser.name() + " le cedió la ración a " + other;
        String reasons = rationReasons(decision, chooser.name(), other);
        return Optional.of(new RationReport(decision.status(), summary, decision.generosity(), reasons));
    }

    private static String rationReasons(RationDecision decision, String chooser, String other) {
        if (decision.urgent()) return "Tenía demasiada hambre para cederla.";
        var reasons = new ArrayList<String>();
        if (decision.status() == RationDecision.Status.CANCELLED) reasons.add(other + " perdió la ruta");
        if (decision.reciprocityBonus() > 0) reasons.add(other + " ya le había cedido comida");
        if (decision.sharingBonus() > 0) reasons.add(chooser + " había recibido varias cesiones");
        if (decision.otherHungrier()) reasons.add(other + " tenía más hambre");
        if (decision.hungerPenalty() > 0) reasons.add("Pesaron las huellas mnémicas de la privación de " + chooser);
        return reasons.isEmpty() ? "" : String.join(". ", reasons) + ".";
    }

    private static final class InspectCell implements UseCase<CellRequest, Selection> {
        @Override
        public Selection execute(CellRequest input) {
            Cell cell = input.cell();
            Building building = input.world().colony().buildingAt(cell);
            if (building == null) building = input.world().colony().floorAt(cell);
            if (building != null && input.view().colonists().stream()
                    .anyMatch(person -> person.id() == input.previousPersonId() && person.position().equals(cell))) {
                return new Selection(0, building.id(), cell);
            }
            for (Colonist person : input.view().colonists()) {
                if (person.position().equals(cell) && person.id() != input.previousPersonId()) {
                    return new Selection(person.id(), 0, null);
                }
            }
            return new Selection(0, building == null ? 0 : building.id(), cell);
        }
    }
}
