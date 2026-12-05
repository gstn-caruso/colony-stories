package com.colonystories.roles

import com.colonystories.UseCases
import com.colonystories.simulation.ColonySnapshot.Role
import com.colonystories.simulation.WorldState

object Colonists {
    data class RoleRequest(val world: WorldState, val personId: Long, val role: Role)

    data class ProfessionSlots(val world: WorldState, val role: Role, val slots: Int)

    val ASSIGN_ROLE = UseCases.Key<RoleRequest, Boolean>("roles.assign")
    val SET_PROFESSION_SLOTS = UseCases.Key<ProfessionSlots, Boolean>("roles.setProfessionSlots")

    fun register(useCases: UseCases) {
        useCases.register(ASSIGN_ROLE) { it.world.colony().assign(it.personId, it.role) }
        useCases.register(SET_PROFESSION_SLOTS) {
            it.world.colony().setProfessionSlots(it.role, it.slots)
        }
    }
}
