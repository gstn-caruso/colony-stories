package com.colonystories.simulation

import java.util.List.copyOf as immutableList

@ConsistentCopyVisibility
data class WorldSnapshot
private constructor(
    val name: String,
    val tick: Long,
    val nextEntityId: Long,
    val generationSeed: Long,
    val randomState: Long,
    val nextCommandSequence: Long,
    val map: MapSnapshot,
    val pendingCommands: List<ScheduledCommand>,
    val colony: ColonySnapshot?,
) {
    init {
        require(name.isNotBlank()) { "El mundo necesita un nombre" }
        require(tick >= 0 && nextEntityId >= 1 && nextCommandSequence >= 1) {
            "Reloj o contadores inválidos"
        }
        val sequences = mutableSetOf<Long>()
        for (scheduled in pendingCommands) {
            require(
                scheduled.tick > tick &&
                    scheduled.sequence < nextCommandSequence &&
                    sequences.add(scheduled.sequence)
            ) {
                "Cola de órdenes inconsistente"
            }
            when (val command = scheduled.command) {
                is WorldCommand.SetTerrain ->
                    require(map.contains(command.x, command.y)) {
                        "Una orden apunta fuera del mapa"
                    }
            }
        }
    }

    fun calendar(): WorldCalendar.Reading = WorldCalendar.at(tick, generationSeed)

    /** Supplies for a colony saved before food and hunger existed. */
    fun withLegacyFoodSupplies(): WorldSnapshot =
        if (colony == null) this else copy(colony = Clearing.supplyLegacyColony(map, colony))

    fun withStartingRocks(reservedGround: Set<Cell> = emptySet()): WorldSnapshot =
        if (colony == null) this else copy(colony = Clearing.addStartingRocks(map, colony, reservedGround))

    /** Give a pre-17 colony's finished coops their individual hens. */
    fun withLegacyHens(): WorldSnapshot {
        val state = colony ?: return this
        val migrated = state.withLegacyHens(nextEntityId)
        return copy(
            nextEntityId = Math.addExact(nextEntityId, migrated.hens.size.toLong()),
            colony = migrated,
        )
    }

    companion object {
        operator fun invoke(
            name: String,
            tick: Long,
            nextEntityId: Long,
            generationSeed: Long,
            randomState: Long,
            nextCommandSequence: Long,
            map: MapSnapshot,
            pendingCommands: List<ScheduledCommand>,
            colony: ColonySnapshot? = null,
        ): WorldSnapshot =
            WorldSnapshot(
                name,
                tick,
                nextEntityId,
                generationSeed,
                randomState,
                nextCommandSequence,
                map,
                immutableList(pendingCommands.sorted()),
                colony,
            )
    }
}
