package com.colonystories.usecases.colonists

import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

object Colonists {
    data class RoleRequest(val world: WorldState, val personId: Long, val role: Role)

    data class ProfessionSlots(val world: WorldState, val role: Role, val slots: Int)

    val ASSIGN_ROLE = UseCases.Command<RoleRequest, Boolean>("roles.assign")
    val SET_PROFESSION_SLOTS = UseCases.Command<ProfessionSlots, Boolean>("roles.setProfessionSlots")

    fun register(useCases: UseCases) {
        useCases.register(ASSIGN_ROLE) { it.world.colony().assign(it.personId, it.role) }
        useCases.register(SET_PROFESSION_SLOTS) {
            it.world.colony().setProfessionSlots(it.role, it.slots)
        }
    }
}
