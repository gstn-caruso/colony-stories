package com.colonystories.simulation;

import static com.colonystories.simulation.ColonySnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

import com.colonystories.economy.internal.ItemStack;
import com.colonystories.economy.internal.Resource;
import com.colonystories.simulation.ColonySnapshot.*;
import com.colonystories.simulation.RationDecision.Status;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScarcityTest {
    private static final Cell RATION = new Cell(8, 5);
    private static final Map<Cell, ItemStack> ONE_RATION = Map.of(RATION, new ItemStack(Resource.FOOD, 1));

    @Test
    void receivingAConsumedShareChangesTheNextDecisionAtTheSameHunger() {
        int hungry = HUNGER_CRITICAL - 1;
        Colonist alba = person(1, hungry, ScarcityMemory.EMPTY);
        Colonist bruno = person(2, hungry, ScarcityMemory.EMPTY);
        WorldState first = world(5, 0, ONE_RATION, alba, bruno);
        first.advanceTicks(1);
        assertEquals(Status.PENDING, decision(first, 1).status());
        assertEquals(2, person(first, 1).generosity(5));
        assertEquals(Action.EAT, person(first, 2).job().action());
        assertTrue(person(first, 2).scarcity().sharesReceived().isEmpty());

        first.advanceTicks(20);
        assertEquals(Status.SHARED, decision(first, 1).status());
        assertEquals(2, decision(first, 1).generosity());
        assertEquals(3, person(first, 1).generosity(5));
        assertEquals(1, person(first, 2).generosity(5));
        assertEquals(0, first.snapshot().colony().unitsAt(RATION, Resource.FOOD));
        assertEquals(Map.of(1L, 1), person(first, 2).scarcity().sharesReceived());

        long tick = first.snapshot().tick();
        alba = person(1, hungry, person(first, 1).scarcity());
        WorldState baseline = world(5, tick, ONE_RATION, alba, bruno);
        WorldState learned = world(5, tick, ONE_RATION, alba, person(2, hungry, person(first, 2).scarcity()));
        baseline.advanceTicks(1);
        learned.advanceTicks(1);

        assertEquals(Status.KEPT, decision(baseline, 2).status());
        assertEquals(Action.EAT, person(baseline, 2).job().action());
        assertEquals(Status.PENDING, decision(learned, 2).status());
        assertEquals(1, decision(learned, 2).reciprocityBonus());
        assertEquals(Action.EAT, person(learned, 1).job().action());
    }

    @Test
    void hungerIsRememberedOncePerEpisodeAndChangesTheDecisionUntilItExpires() {
        Colonist alba = person(1, MAX_HUNGER - 1, ScarcityMemory.EMPTY);
        Colonist bruno = person(2, HUNGER_CRITICAL + 59, ScarcityMemory.EMPTY);
        WorldState starving = world(42, 0, Map.of(), alba, bruno);
        starving.advanceTicks(25);
        ScarcityMemory memory = person(starving, 1).scarcity();
        assertEquals(List.of(1L), memory.maximumHungerTicks());
        assertEquals(1, person(starving, 1).generosity(42));

        Colonist recovered = person(1, HUNGER_CRITICAL - 1, memory);
        long lifetime = 12 * WorldCalendar.TICKS_PER_DAY;
        WorldState recent = world(42, lifetime - 1, ONE_RATION, recovered, bruno);
        WorldState expired = world(42, lifetime, ONE_RATION, recovered, bruno);
        recent.advanceTicks(1);
        expired.advanceTicks(1);

        assertEquals(Status.KEPT, decision(recent, 1).status());
        assertEquals(1, decision(recent, 1).hungerPenalty());
        assertEquals(Status.PENDING, decision(expired, 1).status());
        assertEquals(0, decision(expired, 1).hungerPenalty());
        assertEquals(1, decision(expired, 1).generosity());
    }

    @Test
    void aColonistAtZeroGenerosityCanShareAgainAfterTheOtherHelps() {
        int hungry = HUNGER_CRITICAL - 1;
        WorldState starving = world(5, 0, Map.of(), person(1, hungry, ScarcityMemory.EMPTY),
                person(2, MAX_HUNGER - 1, ScarcityMemory.EMPTY));
        starving.advanceTicks(25);
        var brunosScarcity = person(starving, 2).scarcity();
        assertEquals(0, person(starving, 2).generosity(5));

        long expiredTick = 1 + 12 * WorldCalendar.TICKS_PER_DAY;
        WorldState receiving = world(5, expiredTick, ONE_RATION, person(1, hungry, ScarcityMemory.EMPTY),
                person(2, hungry, brunosScarcity));
        receiving.advanceTicks(20);
        assertEquals(Status.SHARED, decision(receiving, 1).status());
        assertEquals(0, person(receiving, 2).generosity(5));

        long nextTick = receiving.snapshot().tick();
        Colonist alba = person(1, hungry + 60, person(receiving, 1).scarcity());
        WorldState baseline = world(5, nextTick, ONE_RATION, alba, person(2, hungry, brunosScarcity));
        WorldState reciprocating = world(5, nextTick, ONE_RATION, alba,
                person(2, hungry, person(receiving, 2).scarcity()));
        baseline.advanceTicks(1);
        reciprocating.advanceTicks(1);
        assertEquals(Status.KEPT, decision(baseline, 2).status());
        assertEquals(Status.PENDING, decision(reciprocating, 2).status());
        assertEquals(0, decision(reciprocating, 2).generosity());
        assertEquals(1, decision(reciprocating, 2).reciprocityBonus());

        reciprocating.advanceTicks(20);
        assertEquals(Status.SHARED, decision(reciprocating, 2).status());
        assertEquals(1, person(reciprocating, 2).generosity(5));
    }

    @Test
    void maximumHungerHistoryKeepsOnlyTheEightMostRecentEpisodes() {
        ScarcityMemory memory = ScarcityMemory.EMPTY;
        for (long tick = 1; tick <= 9; tick++) memory = memory.rememberHunger(tick);
        assertEquals(List.of(2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), memory.maximumHungerTicks());
        assertEquals(2, memory.hungerPenalty(9));
    }

    @Test
    void losingTheRecipientsRouteCancelsTheShareWithoutConsumingTheTurnOrTeachingEitherColonist() {
        int hungry = HUNGER_CRITICAL - 1;
        WorldState world = world(42, 0, ONE_RATION,
                person(1, hungry, ScarcityMemory.EMPTY), person(2, hungry, ScarcityMemory.EMPTY));
        world.schedule(2, new WorldCommand.SetTerrain(RATION.x(), RATION.y(), Terrain.WATER));
        world.schedule(3, new WorldCommand.SetTerrain(RATION.x(), RATION.y(), Terrain.GRASS));
        world.advanceTicks(2);

        assertEquals(Status.CANCELLED, decision(world, 1).status());
        assertEquals(1, world.snapshot().colony().unitsAt(RATION, Resource.FOOD));
        assertEquals(Action.IDLE, person(world, 2).job().action());
        assertTrue(person(world, 2).scarcity().sharesReceived().isEmpty());
        assertEquals(2, person(world, 1).generosity(42));

        world.advanceTicks(1);
        assertEquals(Status.PENDING, decision(world, 1).status());
        assertEquals(3, decision(world, 1).tick());
        assertNull(decision(world, 2));
        world.advanceTicks(20);
        assertEquals(Status.SHARED, decision(world, 1).status());
        assertEquals(3, person(world, 1).generosity(42));
        assertEquals(Map.of(1L, 1), person(world, 2).scarcity().sharesReceived());
    }

    @Test
    void foodReservationsFollowTheUsualOrderWhenThereIsMoreThanOneFreeRation() {
        Map<Cell, ItemStack> meals = Map.of(RATION, new ItemStack(Resource.FOOD, 2));
        WorldState world = world(42, 0, meals,
                person(1, HUNGER_CRITICAL - 1, ScarcityMemory.EMPTY),
                person(2, HUNGER_CRITICAL - 1, ScarcityMemory.EMPTY));
        world.advanceTicks(1);

        assertEquals(Action.EAT, person(world, 1).job().action());
        assertEquals(Action.EAT, person(world, 2).job().action());
        assertNull(decision(world, 1));
        assertNull(decision(world, 2));
    }

    @Test
    void sharingFactorsUseUpdatedHungerAndTheUrgentLimitWinsEvenWithMaximumBonuses() {
        var memory = new ScarcityMemory(List.of(), Map.of(2L, 5), null);
        Colonist other = person(2, 539, ScarcityMemory.EMPTY);
        WorldState world = world(42, 0, ONE_RATION, person(1, 479, memory), other);
        world.advanceTicks(1);

        RationDecision decision = decision(world, 1);
        assertEquals(Status.KEPT, decision.status());
        assertEquals(2, decision.sharingBonus());
        assertEquals(2, decision.reciprocityBonus());
        assertTrue(decision.otherHungrier());
        assertTrue(decision.urgent());
        assertEquals(Action.EAT, person(world, 1).job().action());
    }

    private static RationDecision decision(WorldState world, int id) {
        return person(world, id).scarcity().lastDecision();
    }

    private static Colonist person(WorldState world, int id) {
        return world.snapshot().colony().colonists().get(id - 1);
    }

    private static Colonist person(int id, int hunger, ScarcityMemory memory) {
        return new Colonist(id, "Colono " + id, new Cell(id, 2), Role.FREE, null, 0, Job.IDLE,
                hunger, MAX_HEALTH, Job.IDLE, Map.of(), 0, 0, memory);
    }

    private static WorldState world(long seed, long tick, Map<Cell, ItemStack> piles, Colonist... people) {
        var map = new MapSnapshot(12, 8, Collections.nCopies(96, Terrain.GRASS));
        var colony = new ColonySnapshot(Map.of(), Map.of(), piles, Map.of(), List.of(), List.of(people));
        return WorldState.restore(new WorldSnapshot("Escasez", tick, 3, seed, seed, 1, map, List.of(), colony));
    }
}
