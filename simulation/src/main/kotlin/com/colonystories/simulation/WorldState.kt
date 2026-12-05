package com.colonystories.simulation

import java.util.PriorityQueue

/** Estado mutable propiedad exclusiva del hilo que avanza la simulación. */
class WorldState private constructor(snapshot: WorldSnapshot) {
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
                snapshot.map.width,
                snapshot.map.height,
                generationSeed,
                state,
                ::reserveEntityIds,
            )
        }

    fun colony(): Colony = checkNotNull(colony) { "El escenario técnico no tiene colonos" }

    fun voteOnTrade(postId: Long, reserve: Int): TradePolitics.Vote? =
        colony().voteOnTrade(postId, reserve, tick)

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
                        if (previous.movementTicks() != command.terrain.movementTicks()) {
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
        )

    companion object {
        fun create(name: String, width: Int, height: Int, seed: Long): WorldState {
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
                WorldSnapshot(name, 0, 1, seed, random.state(), 1, map.snapshot(), emptyList())
            )
        }

        fun newColony(name: String, seed: Long): WorldState = restore(Clearing.generate(name, seed))

        fun newExpandedColony(name: String, seed: Long, population: Int = 12): WorldState {
            require(population in 2..32) { "La población inicial debe estar entre 2 y 32" }
            return restore(Clearing.generate(name, seed, size = 128, population = population))
        }

        fun restore(snapshot: WorldSnapshot): WorldState {
            snapshot.colony?.validate(snapshot.map, snapshot.nextEntityId, snapshot.tick)
            return WorldState(snapshot)
        }
    }
}
