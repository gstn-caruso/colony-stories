package com.colonystories.simulation.world

data class ScheduledCommand(val tick: Long, val sequence: Long, val command: WorldCommand) :
    Comparable<ScheduledCommand> {
    init {
        require(tick >= 1 && sequence >= 1) { "Tick y secuencia deben ser positivos" }
    }

    override fun compareTo(other: ScheduledCommand): Int =
        compareValuesBy(this, other, { it.tick }, { it.sequence })
}
