package com.colonystories.simulation.world

import com.colonystories.simulation.colony.Colony
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.map.WorldMap
import com.colonystories.simulation.world.generation.Clearing
import java.util.PriorityQueue

/** Ordena comandos y ticks, asigna IDs y captura el estado necesario para continuar una partida. */
class WorldState private constructor(snapshot: WorldSnapshot) {
    val catalog = snapshot.catalog
    private val name = snapshot.name
    private val generationSeed = snapshot.generationSeed
    private val map = WorldMap.restore(snapshot.map)
    private val random = StatefulRandom(snapshot.randomState)
    private val pendingCommands = PriorityQueue(snapshot.pendingCommands)
    private var tick = snapshot.tick
    private var nextEntityId = snapshot.nextEntityId
    private var nextCommandSequence = snapshot.nextCommandSequence
    private val colony =
        snapshot.colony?.let { state ->
            Colony(
                map,
                generationSeed,
                state,
                catalog,
                tick,
                ::reserveEntityIds,
            )
        }

    fun colony(): Colony = checkNotNull(colony) { "El escenario técnico no tiene colonos" }

    fun voteOnTrade(
        postId: Long,
        reserve: Int,
        partner: TradePartner = TradePartner.VALLE_DEL_SAUCE,
        load: TradeLoad = TradeLoad.STANDARD,
    ): TradePolitics.Vote? = colony().voteOnTrade(postId, reserve, partner, tick, load)

    fun schedule(atTick: Long, command: WorldCommand): Long {
        require(atTick > tick) { "La orden debe programarse para un tick futuro" }
        when (command) {
            is WorldCommand.SetTerrain ->
                require(map.contains(command.x, command.y)) {
                    "La orden apunta fuera del mapa"
                }
        }
        val sequence = nextCommandSequence
        val followingSequence = Math.incrementExact(sequence)
        pendingCommands.add(ScheduledCommand(atTick, sequence, command))
        nextCommandSequence = followingSequence
        return sequence
    }

    fun advanceTicks(count: Long) {
        require(count >= 0) { "La cantidad de ticks no puede ser negativa" }
        val endTick = Math.addExact(tick, count)
        while (tick < endTick) {
            val followingTick = tick + 1
            while (pendingCommands.peek()?.let { it.tick <= followingTick } == true) {
                when (val command = pendingCommands.remove().command) {
                    is WorldCommand.SetTerrain -> {
                        val previous = map.terrainAt(command.x, command.y)
                        val removedMark = map.setTerrain(command.x, command.y, command.terrain)
                        if (catalog.terrain.getValue(previous) != catalog.terrain.getValue(command.terrain)) {
                            colony?.navigationChanged()
                        } else if (removedMark) {
                            colony?.trailMarksChanged()
                        }
                    }
                }
            }
            val day = WorldCalendar.dayIndex(tick)
            if (day != WorldCalendar.dayIndex(followingTick)) {
                if (map.finishWearDay()) colony?.trailMarksChanged()
                colony?.finishDay(WorldCalendar.day(day, generationSeed))
            }
            colony?.tick(followingTick)
            tick = followingTick
        }
    }

    fun allocateEntityId(): Long = reserveEntityIds(1)

    private fun reserveEntityIds(count: Int): Long {
        val first = nextEntityId
        nextEntityId = Math.addExact(first, count.toLong())
        return first
    }

    fun nextRandomInt(bound: Int): Int = random.nextInt(bound)

    fun snapshot(): WorldSnapshot =
        WorldSnapshot(
            name,
            tick,
            nextEntityId,
            generationSeed,
            random.state(),
            nextCommandSequence,
            map.snapshot(),
            pendingCommands.toList(),
            colony?.snapshot(),
            catalog,
        )

    companion object {
        fun create(name: String, width: Int, height: Int, seed: Long, catalog: ContentCatalog = ContentCatalog.STANDARD): WorldState {
            val map = WorldMap(width, height, Terrain.SOIL)
            val random = StatefulRandom(seed)
            val types = Terrain.entries
            for (y in 0 until height) {
                for (x in 0 until width) {
                    map.setTerrain(x, y, types[random.nextInt(types.size)])
                }
            }
            // El escenario técnico mantiene el claro y la secuencia aleatoria originales.
            val centerX = width / 2
            val centerY = height / 2
            for (y in maxOf(0, centerY - 1)..minOf(height - 1, centerY + 1)) {
                for (x in maxOf(0, centerX - 1)..minOf(width - 1, centerX + 1)) {
                    map.setTerrain(x, y, Terrain.SOIL)
                }
            }
            return restore(
                WorldSnapshot(name, 0, 1, seed, random.state(), 1, map.snapshot(), emptyList(), catalog = catalog)
            )
        }

        fun newColony(name: String, seed: Long, catalog: ContentCatalog = ContentCatalog.STANDARD): WorldState =
            restore(Clearing.generate(name, seed, catalog, catalog.scenarios.getValue(ContentCatalog.Scenario.CLEARING)))

        fun newExpandedColony(
            name: String,
            seed: Long,
            population: Int? = null,
            catalog: ContentCatalog = ContentCatalog.STANDARD,
        ): WorldState {
            val template = catalog.scenarios.getValue(ContentCatalog.Scenario.EXPANDED)
            val scenario = if (population == null) template else {
                require(population in 2..32) { "La población inicial debe estar entre 2 y 32" }
                template.copy(population = population, rations = (template.rations * population / template.population).coerceAtLeast(1))
            }
            return restore(Clearing.generate(name, seed, catalog, scenario))
        }

        fun restore(snapshot: WorldSnapshot): WorldState {
            snapshot.colony?.validate(snapshot.map, snapshot.nextEntityId, snapshot.tick, snapshot.catalog)
            return WorldState(snapshot)
        }
    }
}
