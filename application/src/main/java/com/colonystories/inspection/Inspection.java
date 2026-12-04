package com.colonystories.inspection;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.ColonySnapshot;
import com.colonystories.simulation.ColonySnapshot.Building;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.RationDecision;
import com.colonystories.simulation.WorldState;
import java.util.ArrayList;

public final class Inspection {
    public record CellRequest(WorldState world, Cell cell, long previousPersonId, ColonySnapshot view) {}
    public record ActivityRequest(WorldState world, Colonist person) {}
    public record LastRationRequest(ColonySnapshot colony, Colonist person) {}
    public static final UseCases.Key<CellRequest, Selection> INSPECT_CELL = new UseCases.Key<>("inspection.cell");
    public static final UseCases.Key<ActivityRequest, String> ACTIVITY = new UseCases.Key<>("inspection.activity");
    public static final UseCases.Key<LastRationRequest, String> LAST_RATION = new UseCases.Key<>("inspection.lastRation");

    public static void register(UseCases useCases) {
        useCases.register(INSPECT_CELL, new InspectCell());
        useCases.register(ACTIVITY, input -> input.world().colony().activity(input.person()));
        useCases.register(LAST_RATION, Inspection::lastRation);
    }

    private Inspection() {}

    public record Selection(long personId, long buildingId, Cell cell) {}

    private static String lastRation(LastRationRequest input) {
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
        if (decision == null) return "";
        long otherId = decision.otherId();
        String other = input.colony().colonists().stream().filter(person -> person.id() == otherId)
                .findFirst().orElseThrow().name();
        String share = chooser.name() + " le cedió la última ración a " + other;
        String result = switch (decision.status()) {
            case KEPT -> chooser.name() + " se reservó la última ración.";
            case PENDING -> share + ". Pendiente de consumo.";
            case SHARED -> share + ", que ya comió.";
            case CANCELLED -> share + ". Cesión cancelada al perderse la ruta.";
        };
        if (decision.urgent()) return result + " El hambre de " + chooser.name() + " era demasiado alta para cederla.";

        var reasons = new ArrayList<String>();
        reasons.add(chooser.name() + (decision.predisposition() == 2 ? " tendía a compartir" : " tendía poco a compartir"));
        if (decision.reciprocityBonus() > 0) reasons.add(other + " ya le había cedido comida");
        if (decision.sharingBonus() > 0) reasons.add(chooser.name() + " había recibido varias cesiones");
        if (decision.otherHungrier()) reasons.add(other + " tenía más hambre");
        if (decision.hungerPenalty() > 0) reasons.add(chooser.name() + " recordaba haber pasado hambre extrema");
        return result + " " + String.join(". ", reasons) + ".";
    }

    private static final class InspectCell implements UseCase<CellRequest, Selection> {
        @Override
        public Selection execute(CellRequest input) {
            Cell cell = input.cell();
            for (Colonist person : input.view().colonists()) {
                if (person.position().equals(cell) && person.id() != input.previousPersonId()) {
                    return new Selection(person.id(), 0, null);
                }
            }
            Building building = input.world().colony().buildingAt(cell);
            return new Selection(0, building == null ? 0 : building.id(), cell);
        }
    }
}
