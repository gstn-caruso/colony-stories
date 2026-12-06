package com.colonystories.headless.scenarios

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.JobReason
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.economy.ItemStack
import com.colonystories.simulation.economy.Resource
import com.colonystories.simulation.economy.production.Bush
import com.colonystories.simulation.economy.production.FoodPlot
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.economy.Designations
import com.colonystories.usecases.saves.SaveRepository
import java.nio.file.Files

/** Compara las respuestas a una helada y verifica la continuación tras guardar durante la crisis. */
internal object FoodCrisis {
    private const val SEED = 61L
    private const val FROST_TICK = 80L
    private const val LAST_TICK = 360L
    private const val MAP_SIZE = 16
    private const val BUSH_YIELD = 4
    private val camp = Cell(5, 5)
    private val lettuce = Cell(5, 6)
    private val bush = Cell(13, 5)

    data class Meal(val tick: Long, val person: String)

    data class Harvest(val tick: Long, val person: String, val rations: Int)

    class Branch(val frames: List<WorldSnapshot>) {
        val meals: List<Meal> = frames.zipWithNext().flatMap { (previous, current) ->
            val previousPeople = previous.people.associateBy { it.id }
            current.people.filter { it.hunger == 0 && previousPeople.getValue(it.id).hunger > 0 }
                .map { Meal(current.tick, it.name) }
        }

        val harvest: Harvest? = frames.zipWithNext().firstNotNullOfOrNull { (previous, current) ->
            val currentColony = checkNotNull(current.colony)
            if (bush !in previous.colony!!.bushes || bush in currentColony.bushes) {
                null
            } else {
                val worker = previous.people.single { it.job.action == Action.HARVEST && it.job.destination == bush }
                Harvest(current.tick, worker.name, currentColony.unitsAt(bush, Resource.FOOD))
            }
        }
    }

    data class Comparison(val control: Branch, val intervention: Branch, val checkpointTick: Long) {
        val frostTick: Long get() = FROST_TICK
        val designationTick: Long get() = FROST_TICK - 1
        val lastTick: Long get() = LAST_TICK
        val seed: Long get() = SEED
        val initialPlantedUnits: Int get() = plantedUnits(control.frames.first())
    }

    fun run(repository: SaveRepository): Comparison {
        val initial = initialSnapshot()
        val control = WorldState.restore(initial)
        control.advanceTicks(1)
        val afterFrost = control.snapshot()
        check(plantedUnits(initial) == 6 && plantedUnits(afterFrost) == 0 && initial.calendar().day.low < -5) {
            "La helada del tick $FROST_TICK no eliminó las seis unidades de lechuga."
        }

        val intervention = WorldState.restore(initial)
        val designation = Designations.AreaRequest(intervention, Designations.Area(bush, bush, initial.map))
        val useCases = UseCases().also(Designations::register)
        check(useCases.execute(Designations.MARK_BUSHES, designation).bushes == 1) {
            "No se pudo marcar el arbusto antes de la helada."
        }

        val controlFrames = mutableListOf(initial, afterFrost)
        val interventionFrames = mutableListOf(intervention.snapshot())
        intervention.advanceTicks(1)
        interventionFrames.add(intervention.snapshot())
        val directory = Files.createTempDirectory("colony-crisis-")
        val save = directory.resolve("recoleccion.mv.db")
        var checkpointTick: Long? = null
        var resumed: WorldState? = null
        try {
            for (tick in FROST_TICK + 1..LAST_TICK) {
                control.advanceTicks(1)
                intervention.advanceTicks(1)
                val observed = control.snapshot()
                controlFrames.add(observed)
                interventionFrames.add(intervention.snapshot())

                if (resumed != null) {
                    resumed.advanceTicks(1)
                    check(resumed.snapshot() == observed) { "La partida cargada divergió en el tick $tick." }
                } else if (observed.people.any { it.job.reason == JobReason.FOOD_SHORTAGE && it.job.destination == bush }) {
                    repository.save(save, observed)
                    resumed = WorldState.restore(repository.load(save))
                    check(resumed.snapshot() == observed) { "El guardado cambió el estado del tick $tick." }
                    checkpointTick = tick
                }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }

        val controlBranch = Branch(controlFrames)
        val interventionBranch = Branch(interventionFrames)
        val verifiedTick = checkNotNull(checkpointTick) { "No hubo una recolección en curso para guardar." }
        check(controlBranch.harvest?.rations == BUSH_YIELD && interventionBranch.harvest?.rations == BUSH_YIELD) {
            "Se esperaban $BUSH_YIELD raciones tanto en la salida automática como con la designación."
        }
        check(interventionBranch.frames.none { frame -> frame.people.any { it.job.reason == JobReason.FOOD_SHORTAGE } }) {
            "El arbusto marcado debía recolectarse como trabajo habitual."
        }
        val controlEaters = controlBranch.meals.map { it.person }.toSet()
        val interventionEaters = interventionBranch.meals.map { it.person }.toSet()
        check(controlEaters.size == 2 && interventionEaters.size == 2) {
            "Se esperaba que ambos colonos comieran en las dos partidas. " +
                "Comieron $controlEaters y $interventionEaters, respectivamente."
        }
        return Comparison(controlBranch, interventionBranch, verifiedTick)
    }

    private fun initialSnapshot(): WorldSnapshot {
        val hunger = ColonySnapshot.HUNGER_CRITICAL - 1
        val health = ColonySnapshot.MAX_HEALTH
        val people = listOf(
            Colonist(1, "Alba", Cell(4, 5), Role.FREE, null, 0, Job.IDLE, hunger, health, Job.IDLE),
            Colonist(2, "Bruno", Cell(6, 5), Role.FREE, null, 0, Job.IDLE, hunger, health, Job.IDLE),
        )
        val colony = ColonySnapshot(
            trees = emptyMap(),
            bushes = mapOf(bush to Bush(marked = false, units = BUSH_YIELD)),
            piles = mapOf(camp to ItemStack(Resource.FOOD, 1)),
            stockpiles = emptyMap(),
            buildings = emptyList(),
            colonists = people,
            foodPlots = mapOf(lettuce to FoodPlot(FoodPlot.Kind.VEGETABLE, growth = 18, moisture = 32, units = 6)),
        )
        return WorldSnapshot(
            name = "La helada del primer día",
            tick = FROST_TICK - 1,
            nextEntityId = 3,
            generationSeed = SEED,
            randomState = SEED,
            nextCommandSequence = 1,
            map = MapSnapshot(MAP_SIZE, MAP_SIZE, List(MAP_SIZE * MAP_SIZE) { Terrain.SOIL }),
            pendingCommands = emptyList(),
            colony = colony,
        )
    }

    private fun plantedUnits(snapshot: WorldSnapshot): Int = snapshot.colony!!.foodPlots.getValue(lettuce).units
}

private val WorldSnapshot.people: List<Colonist> get() = checkNotNull(colony).colonists
