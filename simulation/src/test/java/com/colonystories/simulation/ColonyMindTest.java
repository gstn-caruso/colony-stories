package com.colonystories.simulation;

import com.colonystories.economy.internal.Bush;
import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.economy.internal.Rock;
import com.colonystories.economy.internal.Stockpile;
import com.colonystories.simulation.ColonySnapshot.*;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

class ColonyMindTest {
    private static final Cell FIRST = new Cell(1, 2);
    private static final Cell SECOND = new Cell(4, 2);
    private static final Cell RATION = new Cell(2, 2);
    private static final Cell BUSH = new Cell(7, 2);
    private static final Cell DISTANT_BUSH = new Cell(9, 2);
    private static final int WIDTH = 16;
    private static final int HEIGHT = 12;
    private static final long SEED = 5;

    @Test
    void anUnmarkedBushMakesSharingViableAndFeedsBothColonists() {
        WorldState withBush = rationWorld(0, BUSH, MindState.EMPTY, 359, 359);
        WorldState withoutRoute = rationWorld(0, BUSH, MindState.EMPTY, 359, 359);
        withoutRoute.schedule(1, new WorldCommand.SetTerrain(BUSH.x(), BUSH.y(), Terrain.WATER));
        withBush.advanceTicks(1);
        withoutRoute.advanceTicks(1);

        assertEquals(RationDecision.Status.PENDING, first(withBush).scarcity().lastDecision().status());
        assertEquals(JobReason.EMERGENCY_HARVEST, first(withBush).job().reason());
        assertTrue(first(withBush).mind().ration().conscious().contains("Comida visible"));
        assertTrue(first(withBush).mind().ration().calculation().contains("Ceder y recolectar 0"));
        assertEquals(RationDecision.Status.KEPT, first(withoutRoute).scarcity().lastDecision().status());

        withBush.advanceTicks(10);
        assertEquals(RationDecision.Status.SHARED, first(withBush).scarcity().lastDecision().status());
        assertTrue(first(withBush).hunger() < HUNGER_CRITICAL);
        assertTrue(withBush.snapshot().colony().colonists().getLast().hunger() < HUNGER_CRITICAL);
        assertEquals(3, withBush.snapshot().colony().unitsAt(BUSH, Resource.FOOD));
        assertFalse(withBush.snapshot().colony().bushes().containsKey(BUSH));
        assertTrue(first(withBush).mind().ration().outcome().contains("Recolectó 4 raciones"));
    }

    @Test
    void aConsumedShareChangesWhetherTheSameColonistSharesTwoDaysLater() {
        WorldState shared = rationWorld(0, BUSH, MindState.EMPTY, 359, 359);
        WorldState kept = rationWorld(0, BUSH, MindState.EMPTY, 359, 359);
        kept.schedule(1, new WorldCommand.SetTerrain(BUSH.x(), BUSH.y(), Terrain.WATER));
        int later = 2 * WorldCalendar.TICKS_PER_DAY;
        shared.advanceTicks(later);
        kept.advanceTicks(later);

        assertEquals(RationDecision.Status.SHARED, first(shared).scarcity().lastDecision().status());
        assertEquals(RationDecision.Status.KEPT, first(kept).scarcity().lastDecision().status());
        assertEquals(2, first(shared).generosity(SEED));
        assertEquals(1, first(kept).generosity(SEED));

        // Reset the turn order and match hunger and opportunity to isolate learned generosity.
        ScarcityMemory controlHistory = first(kept).scarcity().withDecision(null);
        ScarcityMemory learnedHistory = first(shared).scarcity().withDecision(null);
        assertEquals(controlHistory, learnedHistory.withGenerosityAdjustment(controlHistory.generosityAdjustment()));
        WorldState learned = rationWorld(later, null, MindState.EMPTY, 359, 359,
                learnedHistory);
        WorldState control = rationWorld(later, null, MindState.EMPTY, 359, 359, controlHistory);
        learned.advanceTicks(1);
        control.advanceTicks(1);

        assertEquals(RationDecision.Status.PENDING, first(learned).scarcity().lastDecision().status());
        assertEquals(RationDecision.Status.KEPT, first(control).scarcity().lastDecision().status());
        assertEquals(Action.EAT, learned.colony().snapshot().colonists().getLast().job().action());
        assertEquals(Action.EAT, first(control).job().action());
    }

    @Test
    void recallsAnObservedSourceUntilTheMemoryExpires() {
        var remembered = new MindState(List.of(new MindState.FoodMemory(DISTANT_BUSH, 1)),
                MindState.EMPTY.duty(), 0, 0, null, null, null);
        WorldState fresh = rationWorld(1, DISTANT_BUSH, remembered, 359, 359);
        WorldState expired = rationWorld(120, DISTANT_BUSH, remembered, 359, 359);
        fresh.advanceTicks(1);
        expired.advanceTicks(1);

        assertEquals(DISTANT_BUSH, first(fresh).job().destination());
        assertEquals(JobReason.EMERGENCY_HARVEST, first(fresh).job().reason());
        assertTrue(first(fresh).mind().ration().preconscious().contains("Evocó la representación"));
        assertTrue(first(expired).mind().food().isEmpty());
        assertEquals(RationDecision.Status.KEPT, first(expired).scarcity().lastDecision().status());
    }

    @Test
    void losingTheBushDoesNotUndoTheOtherColonistsMeal() {
        WorldState world = rationWorld(0, BUSH, MindState.EMPTY, 359, 359);
        world.advanceTicks(1);
        world.schedule(2, new WorldCommand.SetTerrain(BUSH.x(), BUSH.y(), Terrain.WATER));
        world.advanceTicks(9);

        assertEquals(RationDecision.Status.SHARED, first(world).scarcity().lastDecision().status());
        assertNotEquals(JobReason.EMERGENCY_HARVEST, first(world).job().reason());
        assertTrue(first(world).mind().ration().outcome().contains("Perdió la ruta"));
        assertEquals(0, world.snapshot().colony().unitsAt(RATION, Resource.FOOD));
    }

    @Test
    void urgentHungerOverridesSharingAndGuiltActsOnlyAfterEating() {
        WorldState urgent = rationWorld(0, BUSH, MindState.EMPTY, 479, 480);
        urgent.advanceTicks(1);
        assertEquals(RationDecision.Status.KEPT, first(urgent).scarcity().lastDecision().status());
        assertEquals(0, first(urgent).mind().solidarityGuiltTick());
        urgent.advanceTicks(1);
        assertEquals(2, first(urgent).mind().solidarityGuiltTick());

        var guilty = new MindState(List.of(), MindState.EMPTY.duty(), 1, 0, null, null, null);
        WorldState share = rationWorld(1, null, guilty, 359, 359);
        WorldState keep = rationWorld(1, null, MindState.EMPTY, 359, 359);
        share.advanceTicks(1);
        keep.advanceTicks(1);
        assertEquals(RationDecision.Status.PENDING, first(share).scarcity().lastDecision().status());
        assertEquals(RationDecision.Status.KEPT, first(keep).scarcity().lastDecision().status());
        assertTrue(first(share).mind().ration().unconscious().contains("culpa inconsciente 1"));
        share.advanceTicks(3);
        assertEquals(0, first(share).mind().solidarityGuiltTick());
    }

    @Test
    void hungerMakesHarvestingWinOverACloserQuarryJob() {
        WorldState sated = workWorld(0);
        WorldState hungry = workWorld(HUNGER_CRITICAL / 2 - 1);
        sated.advanceTicks(1);
        hungry.advanceTicks(1);

        assertEquals(Action.QUARRY, first(sated).job().action());
        assertEquals(Action.HARVEST, first(hungry).job().action());
        assertTrue(first(hungry).mind().work().calculation().contains("presión por comer 1"));
    }

    @Test
    void theRepressedWishReturnsAsHarvestingEvenAfterHungerHasSubsided() {
        WorldState dispute = rationWorld(0, null, MindState.EMPTY, 419, 419, ScarcityMemory.EMPTY);
        dispute.advanceTicks(4);
        Colonist donor = first(dispute);
        assertEquals(RationDecision.Status.SHARED, donor.scarcity().lastDecision().status());
        assertEquals(1, donor.mind().dynamics().repressionTick());
        assertFalse(donor.mind().ration().conscious().contains("guardar la ración para sí"));
        assertTrue(donor.mind().ration().outcome().contains("El yo reprimió la representación"));

        WorldState control = workWorld(0, 4, MindState.EMPTY, 0);
        WorldState returns = workWorld(0, 4, donor.mind(), 0);
        WorldState abundance = workWorld(0, 4, donor.mind(), 2);
        control.advanceTicks(1);
        returns.advanceTicks(1);
        abundance.advanceTicks(1);
        assertEquals(Action.QUARRY, first(control).job().action());
        assertEquals(Action.QUARRY, first(abundance).job().action());
        assertEquals(Action.HARVEST, first(returns).job().action());
        assertEquals(BUSH, first(returns).mind().dynamics().substitutionTarget());
        assertTrue(first(returns).mind().work().calculation().contains("presión por comer 0 + retorno de lo reprimido 2"));

        WorldState interrupted = WorldState.restore(returns.snapshot());
        interrupted.schedule(6, new WorldCommand.SetTerrain(BUSH.x(), BUSH.y(), Terrain.WATER));
        interrupted.advanceTicks(1);
        assertNull(first(interrupted).mind().dynamics().substitutionTarget());
        assertEquals(1, first(interrupted).mind().dynamics().repressionTick());

        for (int tick = 0; tick < 10 && first(returns).mind().dynamics().repressionTick() != 0; tick++) {
            returns.advanceTicks(1);
        }
        assertEquals(0, first(returns).mind().dynamics().repressionTick());
        assertTrue(first(returns).mind().work().outcome().contains("salida sustitutiva"));
    }

    @Test
    void identifyingWithTheGiverChangesTheRecipientsIdealAfterTheSecondConsumedShare() {
        WorldState firstDispute = rationWorld(0, null, MindState.EMPTY, 359, 359, ScarcityMemory.EMPTY);
        firstDispute.advanceTicks(4);
        Colonist recipient = firstDispute.colony().snapshot().colonists().getLast();
        assertEquals(1, recipient.scarcity().sharesReceived().get(1L));
        assertEquals(1, recipient.generosity(SEED));
        assertEquals(0, recipient.mind().dynamics().identificationFigure());

        // Bruno takes his ordinary turn, then Alba is the chooser again.
        WorldState interveningDispute = repeatDispute(firstDispute, 359, 479);
        interveningDispute.advanceTicks(4);
        WorldState nextShare = repeatDispute(interveningDispute, 359, 359);
        nextShare.advanceTicks(1);
        assertEquals(RationDecision.Status.PENDING, first(nextShare).scarcity().lastDecision().status());
        assertEquals(0, nextShare.colony().snapshot().colonists().getLast().mind().dynamics().identificationFigure());

        nextShare.advanceTicks(3);
        Colonist identified = nextShare.colony().snapshot().colonists().getLast();
        assertEquals(2, identified.scarcity().sharesReceived().get(1L));
        assertEquals(1, identified.mind().dynamics().identificationFigure());
        assertEquals(2, identified.generosity(SEED));
    }

    @Test
    void finishingWorkAfterPostponingSleepReinforcesDutyOnce() {
        Cell destination = new Cell(3, 2);
        WorldState world = restWorld(new Cell(7, 2), destination);
        int initialDuty = first(world).duty(SEED);
        world.advanceTicks(1);

        assertEquals(Action.DELIVER, first(world).job().action());
        assertTrue(first(world).mind().rest().outcome().contains("Postergó"));
        world.advanceTicks(4);
        assertEquals(Math.min(3, initialDuty + 1), first(world).duty(SEED));
        assertTrue(first(world).mind().duty().learned());
        assertTrue(first(world).mind().rest().outcome().contains("Se reforzó el ideal"));
        world.advanceTicks(25);
        assertFalse(first(world).mind().duty().learned());
        assertEquals(Math.min(3, initialDuty + 1), first(world).duty(SEED));
    }

    @Test
    void reachingBedWithAnUnfinishedCommitmentCreatesGuiltAndFinishingClearsIt() {
        Cell destination = new Cell(0, 2);
        WorldState world = restWorld(new Cell(14, 2), destination);
        int initialDuty = first(world).duty(SEED);
        world.advanceTicks(5 * initialDuty + 1);

        assertEquals(Action.REST, first(world).job().action());
        assertEquals(0, first(world).mind().duty().guiltTick());
        for (int tick = 0; tick < 20 && first(world).mind().duty().guiltTick() == 0; tick++) {
            world.advanceTicks(1);
        }
        assertTrue(first(world).mind().duty().guiltTick() > 0);
        assertTrue(first(world).mind().rest().outcome().contains("despertó culpa"));
        world.advanceTicks(40);
        assertEquals(2, world.snapshot().colony().unitsAt(destination, Resource.WOOD));
        assertEquals(0, first(world).mind().duty().guiltTick());
        assertEquals(initialDuty, first(world).duty(SEED));
    }

    private static WorldState rationWorld(long tick, Cell bush, MindState mind, int firstHunger, int secondHunger) {
        return rationWorld(tick, bush, mind, firstHunger, secondHunger,
                ScarcityMemory.EMPTY.withGenerosityAdjustment(-1));
    }

    private static WorldState rationWorld(long tick, Cell bush, MindState mind, int firstHunger, int secondHunger,
            ScarcityMemory scarcity) {
        var first = new Colonist(1, "Alba", FIRST, Role.FREE, null, 0, Job.IDLE, firstHunger,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, 0, scarcity, mind);
        var second = new Colonist(2, "Bruno", SECOND, Role.FREE, null, 0, Job.IDLE, secondHunger, MAX_HEALTH, Job.IDLE);
        Map<Cell, Bush> bushes = bush == null ? Map.of() : Map.of(bush, new Bush(false, 4));
        var colony = new ColonySnapshot(Map.of(), bushes, Map.of(RATION, new ItemStack(Resource.FOOD, 1)),
                Map.of(), List.of(), List.of(first, second));
        return world(tick, colony);
    }

    private static WorldState workWorld(int hunger) {
        return workWorld(hunger, 0, MindState.EMPTY, 0);
    }

    private static WorldState workWorld(int hunger, long tick, MindState mind, int availableMeals) {
        var worker = new Colonist(1, "Alba", FIRST, Role.FREE, null, 0, Job.IDLE, hunger, MAX_HEALTH, Job.IDLE,
                Map.of(), 0, 0, ScarcityMemory.EMPTY, mind);
        var piles = availableMeals == 0 ? Map.<Cell, ItemStack>of()
                : Map.of(FIRST.plus(0, 1), new ItemStack(Resource.FOOD, availableMeals));
        var colony = new ColonySnapshot(Map.of(), Map.of(BUSH, new Bush(true, 4)), piles, Map.of(), List.of(),
                List.of(worker, resident()), Map.of(), Map.of(), Map.of(new Cell(3, 2), new Rock(true, 0)), Map.of(), Map.of(),
                List.of(), Map.of());
        return world(tick, colony);
    }

    private static WorldState repeatDispute(WorldState previous, int firstHunger, int secondHunger) {
        WorldSnapshot snapshot = previous.snapshot();
        List<Colonist> colonists = snapshot.colony().colonists();
        Colonist first = returnsToRation(colonists.getFirst(), FIRST, firstHunger);
        Colonist second = returnsToRation(colonists.getLast(), SECOND, secondHunger);
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(RATION, new ItemStack(Resource.FOOD, 1)),
                Map.of(), List.of(), List.of(first, second));
        return world(snapshot.tick(), colony);
    }

    private static Colonist returnsToRation(Colonist person, Cell cell, int hunger) {
        return new Colonist(person.id(), person.name(), cell, Role.FREE, null, 0, Job.IDLE, hunger, MAX_HEALTH,
                Job.IDLE, Map.of(), 0, 0, person.scarcity(), person.mind());
    }

    private static WorldState restWorld(Cell origin, Cell destination) {
        var cabin = new Building(3, BuildingType.CABIN, new Cell(6, 4), 0, true, 0, 0, FULL_CONDITION);
        var job = new Job(Action.DELIVER, 0, null, destination, 2).withReason(JobReason.OWN_PROFESSION);
        var worker = new Colonist(1, "Alba", origin, Role.HAUL, Resource.WOOD, 2, job, 0,
                MAX_HEALTH, Job.IDLE, Map.of(), 0, FATIGUE_REST_THRESHOLD - 1);
        var colony = new ColonySnapshot(Map.of(), Map.of(), Map.of(), Map.of(destination, Stockpile.WOOD),
                List.of(cabin), List.of(worker, resident()));
        return world(0, colony);
    }

    private static WorldState world(long tick, ColonySnapshot colony) {
        var map = new MapSnapshot(WIDTH, HEIGHT, Collections.nCopies(WIDTH * HEIGHT, Terrain.GRASS));
        return WorldState.restore(new WorldSnapshot("Mente", tick, 4, SEED, SEED, 1, map, List.of(), colony));
    }

    private static Colonist first(WorldState world) {
        return world.snapshot().colony().colonists().getFirst();
    }

    private static Colonist resident() {
        var walking = new Job(Action.MOVE, 0, null, new Cell(13, 10), 0);
        return new Colonist(2, "Bruno", new Cell(14, 10), Role.FREE, 0, walking);
    }
}
