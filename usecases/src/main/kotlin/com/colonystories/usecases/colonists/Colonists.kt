package com.colonystories.usecases.colonists

import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.army.Army
import com.colonystories.simulation.colony.population.Population
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases

object Colonists {
    data class RoleRequest(val world: WorldState, val personId: Long, val role: Role)

    data class ProfessionSlots(val world: WorldState, val role: Role, val slots: Int)

    data class Marriage(val world: WorldState, val firstId: Long, val secondId: Long)
    data class Resident(val world: WorldState, val id: Long)
    data class TrainingYard(val world: WorldState, val cell: Cell)
    data class DefensePost(val world: WorldState, val id: Long)

    val IMMIGRATION = UseCases.Key<WorldState, Population.Immigration>("population.immigration")
    val ACCEPT_IMMIGRANTS = UseCases.Command<WorldState, Boolean>("population.acceptImmigrants")
    val MARRY = UseCases.Command<Marriage, Boolean>("population.marry")
    val ENLIST = UseCases.Command<Resident, Boolean>("army.enlist")
    val DISCHARGE = UseCases.Command<Resident, Boolean>("army.discharge")
    val SET_YARD = UseCases.Command<TrainingYard, Boolean>("army.designateTrainingYard")
    val ASSIGN_DEFENSE = UseCases.Command<DefensePost, Boolean>("army.assignDefensePost")
    val DUTIES = UseCases.Key<WorldState, Map<Long, Army.Duty>>("army.duties")
    val ON_GUARD = UseCases.Key<WorldState, Int>("army.garrisonSize")

    val ASSIGN_ROLE = UseCases.Command<RoleRequest, Boolean>("roles.assign")
    val SET_PROFESSION_SLOTS = UseCases.Command<ProfessionSlots, Boolean>("roles.setProfessionSlots")

    fun register(useCases: UseCases) {
        useCases.register(IMMIGRATION) { it.colony().immigration() }
        useCases.register(ACCEPT_IMMIGRANTS) { it.colony().acceptImmigrants() }
        useCases.register(MARRY) { it.world.colony().formHousehold(it.firstId, it.secondId) }
        useCases.register(ENLIST) { it.world.colony().enlist(it.id) }
        useCases.register(DISCHARGE) { it.world.colony().discharge(it.id) }
        useCases.register(SET_YARD) { it.world.colony().designateTrainingYard(it.cell) }
        useCases.register(ASSIGN_DEFENSE) { it.world.colony().assignDefensePost(it.id) }
        useCases.register(DUTIES) { it.colony().armyDuties() }
        useCases.register(ON_GUARD) { it.colony().garrisonSize() }
        useCases.register(ASSIGN_ROLE) { it.world.colony().assign(it.personId, it.role) }
        useCases.register(SET_PROFESSION_SLOTS) {
            it.world.colony().setProfessionSlots(it.role, it.slots)
        }
    }
}
