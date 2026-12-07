package com.colonystories.simulation.world

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.world.generation.Clearing
import java.util.List.copyOf as immutableList

/** Estado inmutable para guardar, inspeccionar y reanudar el mundo con el mismo catálogo y azar. */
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
    val catalog: ContentCatalog,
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

    fun withStackIds(): WorldSnapshot {
        val state = colony ?: return this
        var next = nextEntityId
        val identified = state.identifyStacks {
            val id = next
            next = Math.incrementExact(next)
            id
        }
        return if (identified === state) this else copy(nextEntityId = next, colony = identified)
    }

    fun calendar(): WorldCalendar.Reading = WorldCalendar.at(tick, generationSeed)

    internal fun withStartingRocks(reservedGround: Set<Cell>): WorldSnapshot =
        if (colony == null) this else copy(colony = Clearing.addStartingRocks(map, colony, reservedGround, catalog))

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
            catalog: ContentCatalog = ContentCatalog.STANDARD,
            identifyStacks: Boolean = true,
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
                colony?.withFoundingDates(tick, generationSeed),
                catalog,
            ).let { if (identifyStacks) it.withStackIds() else it }
    }
}
