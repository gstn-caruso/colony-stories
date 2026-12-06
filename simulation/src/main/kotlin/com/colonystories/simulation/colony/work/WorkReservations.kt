package com.colonystories.simulation.colony.work

import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.map.Cell

/** Active claims change as a group when an action changes. A suspended action holds no claim. */
internal class WorkReservations {
    private val active = linkedMapOf<Long, Job.Reservation>()
    fun incoming(building: Long, owner: Long, resource: Resource? = null): Int {
        var units = 0
        for ((id, claim) in active) {
            if (owner != id && building == claim.buildingId && (resource == null || resource == claim.resource)) {
                units += claim.units
            }
        }
        return units
    }

    fun replace(owner: Long, claim: Job.Reservation?) {
        if (claim == null) active.remove(owner)
        else active[owner] = claim
    }

    fun available(cell: Cell, pileId: Long, quantity: Int, owner: Long): Int {
        var remaining = quantity
        for ((id, claim) in active) {
            if (owner != id && claim.pickup == cell && claim.stackId == pileId) remaining -= claim.units
        }
        return remaining
    }

    fun storageSpace(cell: Cell, resource: Resource?, capacity: Int, owner: Long): Int {
        var free = capacity
        for ((id, claim) in active) {
            if (owner != id && claim.storage == cell) {
                if (resource != claim.resource) return 0
                free -= claim.units
            }
        }
        return free
    }
}
