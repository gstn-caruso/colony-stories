package com.colonystories.desktop.inspection

import com.colonystories.desktop.game.ColonyQueries
import com.colonystories.simulation.animals.HenSnapshot
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Building
import com.colonystories.simulation.colony.ColonySnapshot.DoorState
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.construction.Blueprints.ClearanceRequest
import com.colonystories.usecases.construction.Blueprints.RoomProbe
import com.colonystories.usecases.construction.Blueprints.SalvageRequest
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.economy.ReadEconomy.ForageRequest
import com.colonystories.usecases.economy.ReadEconomy.Goods
import com.colonystories.usecases.economy.ReadEconomy.RockRequest

/** Prepara las descripciones del terreno, los animales y las construcciones seleccionadas. */
internal class MapSelectionDetails {
    fun cellTitle(cell: Cell, map: MapSnapshot, resources: ReadEconomy.View): String {
        resources.plotAt(cell)?.let { return it.kind.label }
        return when {
            resources.treeAt(cell) != null -> "Árbol"
            resources.bushAt(cell) != null -> "Arbusto"
            resources.rockAt(cell) != null -> "Roca"
            else -> when (map.terrainAt(cell.x, cell.y)) {
                Terrain.WATER -> "Agua"
                Terrain.SOIL -> "Tierra"
                Terrain.GRASS -> "Pasto"
                Terrain.SAND -> "Arena"
                Terrain.STONE -> "Piedra"
            }
        }
    }

    fun hen(hen: HenSnapshot): String {
        val home = hen.homeId?.let { "Gallinero #$it" } ?: "Sin hogar"
        return "${hen.instinct.label}\n${hen.reason.label}\n" +
            "Hambre · ${hen.hunger} %\nCansancio · ${hen.fatigue} %\n$home" +
            if (hen.eggReady) "\nHuevo listo para poner" else ""
    }

    fun building(
        site: Building,
        selected: Cell?,
        queries: ColonyQueries,
        snapshot: WorldSnapshot,
        resources: ReadEconomy.View,
        tradeStatus: String,
    ): String {
        val colony = checkNotNull(snapshot.colony)
        val blockage = queries.query(Blueprints.BLOCKAGE) { ClearanceRequest(it, site.id) }
        val status = if (blockage.isEmpty()) "" else "\n" + blockage
        val door = doorText(colony.doors[site.id])
        val dismantled: Int? = colony.dismantling.get(site.id)
        if (dismantled != null) {
            val hens = if (site.type == BuildingType.COOP) "\n" + coopText(site, colony, resources) else ""
            val recovered = queries.query(Blueprints.SALVAGE) { SalvageRequest(it, site.id) }
                .entries.joinToString(" y ") { (material, units) ->
                    "$units de ${snapshot.catalog.items.getValue(material).label}"
                }
            val trade = if (site.type == BuildingType.TRADE_POST) "\nEl puesto deja de aceptar envíos durante el desmontaje." else ""
            return "Desmontaje · $dismantled / ${site.definition.dismantleWork}" +
                "\nRecuperación · $recovered" + trade + door + status + hens
        }
        if (!site.complete) {
            return ("Material entregado · " +
                site.delivered +
                " / " +
                site.cost() +
                " de " +
                site.material().label +
                "\nConstrucción · " +
                site.progress +
                " / " +
                site.workNeeded() +
                status)
        }
        val condition = "\nEstado · ${site.condition / 100} %" + if (site.needsRepair()) {
            "\nReparación · ${site.progress} / ${site.workNeeded()}" +
                "\nMaterial entregado · ${site.delivered} / ${site.cost()} de ${site.material().label}"
        } else ""
        if (site.type.isFloor) return "Piso terminado" + storageText(selected, resources) + condition + status
        if (site.type == BuildingType.BED) return bedText(site, queries, colony) + condition + status
        if (site.type == BuildingType.WALL) return "Pared terminada" + condition + status
        if (site.type == BuildingType.DOOR) return door.trimStart() + condition + status
        val inside = site.layout().inside
        val use: String
        if (site.type == BuildingType.TRADE_POST) {
            use = tradeStatus + storageText(selected, resources)
        } else if (site.type == BuildingType.CEMETERY) {
            val deceased = colony.population.deceased.values
            val here = deceased.filter { it.grave?.cemetery == site.id }
            val grave = here.firstOrNull { it.buriedOn != null && it.location == selected }
            use = buildString {
                append("Sepulturas ocupadas · ").append(here.count { it.buriedOn != null }).append(" / 6")
                append("\nReservadas · ").append(here.count { it.carrier != null })
                append("\nEntierros pendientes en la colonia · ").append(deceased.count { it.buriedOn == null })
                if (grave != null) {
                    val death = com.colonystories.simulation.world.WorldCalendar.date(grave.deathTick)
                    append("\n\n").append(grave.name).append(" · ").append(grave.resident.ageOn(death)).append(" años")
                    append("\nFallecimiento · ").append(death.format(Biography.dateFormat))
                    append("\nEntierro · ").append(grave.buriedOn?.format(Biography.dateFormat))
                }
            }
        } else if (site.type == BuildingType.COOP) {
            use = coopText(site, colony, resources)
        } else if (site.type == BuildingType.REPAIR_WORKSHOP) {
            use = workplaceStaff(site, colony, "Reparadores")
        } else if (site.type == BuildingType.SCHOOL) {
            val group = colony.colonists.filter { it.job.buildingId == site.id && it.position == it.job.destination }
            val teacher = group.firstOrNull { it.job.reason == ColonySnapshot.JobReason.TEACHING }
            val students = group.count { it.job.reason == ColonySnapshot.JobReason.STUDYING }
            val staff = teacher?.let { "Docencia · ${it.name}" } ?: "Sin docente en el aula"
            use = workplaceStaff(site, colony, "Docentes") +
                "\nClases de 08:00 a 17:00\n$staff\nEstudiantes en clase · $students / 5"
        } else if (site.type == BuildingType.FAMILY_HOME) {
            val family = colony.population.households.values.firstOrNull { it.homeId == site.id }
            val names = family?.adults?.joinToString(" y ") { id -> checkNotNull(colony.residentName(id)) }
            use = "Vivienda familiar · 5 plazas\n" + (names ?: "Disponible para un matrimonio")
        } else if (site.type == BuildingType.CABIN) {
            val occupants: Int = colony.colonists.count { it.position in inside }
            use = "Plazas ocupadas: " + occupants + " / 2"
        } else {
            val stored = inside.sumOf { resources.unitsAt(it, Goods.WOOD) }
            val rations = inside.sumOf { resources.unitsAt(it, Goods.FOOD) }
            val stones = inside.sumOf { resources.unitsAt(it, Goods.STONE) }
            use =
                stored.toString() +
                    " madera  ·  " +
                    stones +
                    " piedra\n" +
                    rations +
                    " raciones"
        }
        return use + condition + door + status
    }

    private fun workplaceStaff(site: Building, colony: ColonySnapshot, label: String): String {
        val people = colony.colonists.filter { it.workplaceId == site.id }
        val roster = people.joinToString(", ") { it.name }
        return "$label · ${people.size} / ${site.workplaceSlots}" + if (roster.isEmpty()) "" else "\n$roster"
    }

    fun cell(cell: Cell, queries: ColonyQueries, snapshot: WorldSnapshot, resources: ReadEconomy.View): String {
        val plot = resources.plotAt(cell)
        if (plot != null) {
            return (plot.status +
                "\nHumedad del suelo: " +
                plot.moisturePercent +
                " %" +
                "\nPor cosechar: " +
                plot.units +
                "\nRaciones por retirar: " +
                resources.unitsAt(cell, Goods.FOOD))
        }
        val tree = resources.treeAt(cell)
        if (tree != null)
            return if (tree.marked) "Tala marcada · ${tree.progress} / ${resources.chopTicks}"
            else "Rinde ${resources.treeWood} de madera."
        val bush = resources.bushAt(cell)
        if (bush != null)
            return "Raciones por recolectar · ${bush.units}" + if (bush.marked) "\nRecolección marcada" else ""
        val rock = resources.rockAt(cell)
        if (rock != null) {
            val blockage = queries.query(ReadEconomy.ROCK_BLOCKAGE) { RockRequest(it, cell) }
            return buildString {
                append("Rinde ${resources.rockStone} de piedra.")
                if (rock.marked) append("\nExtracción marcada · ${rock.progress} / ${resources.quarryWork}")
                if (blockage.isNotEmpty()) append("\n$blockage")
            }
        }
        val terrain = snapshot.map.terrainAt(cell.x, cell.y)
        return buildString {
            append("Casilla ${cell.x}, ${cell.y}")
            append(storageText(cell, resources))
            if (terrain == Terrain.GRASS || terrain == Terrain.SOIL) {
                val forage = queries.query(ReadEconomy.FORAGE) { ForageRequest(it, cell) }
                if (forage > 0 || checkNotNull(snapshot.colony).hens.isNotEmpty()) append("\nForraje disponible · $forage")
            }
        }
    }

    private fun coopText(coop: Building, colony: ColonySnapshot, resources: ReadEconomy.View): String {
        val nest = coop.layout().inside.first()
        val eggs = checkNotNull(resources.plotAt(nest))
        val waiting = resources.unitsAt(nest, Goods.FOOD)
        val residents = colony.hens.filter { it.homeId == coop.id }
        return buildString {
            append("${residents.size} ponedoras")
            for (hen in residents) append("\nGallina #${hen.id} · ${hen.instinct.label}")
            append("\nHuevos en el nido · ${eggs.units} / ${eggs.capacity}")
            if (waiting > 0) append("\nRaciones por retirar · $waiting")
        }
    }

    private fun doorText(door: DoorState?): String {
        if (door == null) return ""
        return "\n" +
            when (door) {
                DoorState.CLOSED -> "Puerta cerrada"
                DoorState.HELD_OPEN -> "Puerta abierta por el jugador"
                DoorState.AUTO_OPEN -> "Puerta abierta para el paso"
                DoorState.CLOSING -> "La puerta se cerrará al quedar libre"
            }
    }

    private fun storageText(cell: Cell?, resources: ReadEconomy.View): String {
        if (cell == null) return ""
        val filter = resources.stockpileAt(cell)
        val pile = resources.pileAt(cell)
        return ((if (filter == null) "" else "\nAcopio · " + filter.label + " · " + resources.stockPriorityAt(cell).label) +
            (if (pile == null) "" else "\nPila · " + pile.units + " de " + pile.resource.label))
    }

    private fun bedText(bed: Building, queries: ColonyQueries, colony: ColonySnapshot): String {
        val foot = bed.layout().footprint.first()
        val room = queries.query(Blueprints.ROOM_SIZE) { RoomProbe(it, foot) }
        var status =
            if (room > 0) "Cuarto de " + room + " casillas\nLibre"
            else "Necesita un cuarto cerrado con puerta"
        var owner = "Sin dueño"
        for (person in colony.colonists) {
            if (person.id == bed.ownerId) owner = person.name
            if (
                person.job.action == ColonySnapshot.Action.REST && person.job.buildingId == bed.id
            ) {
                status =
                    person.name +
                        (if (person.position.equals(foot)) " está durmiendo"
                        else " reservó esta cama")
            }
        }
        return status + "\nDueño: " + owner
    }
}
