package com.colonystories.desktop.game

import com.colonystories.simulation.colony.Colony.TraceShape
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Job
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.map.MapSnapshot
import com.colonystories.simulation.map.Terrain
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.construction.Blueprints
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ConstructionToolTest {
    @Test
    fun givenFloorInFillMode_whenDraggingAndExtendingWithShift_thenPlacementMatchesBothPreviews() {
        val colonist = Colonist(1, "Alba", Cell(1, 1), Role.FREE, 0, Job.IDLE)
        val world = WorldState.restore(
            WorldSnapshot(
                "Caminos", 0, 2, 42, 42, 1,
                MapSnapshot(10, 8, List(80) { Terrain.GRASS }), emptyList(),
                ColonySnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), listOf(colonist)),
            ),
        )
        val useCases = UseCases().also(Blueprints::register)
        val queries = object : ColonyQueries {
            override fun <Input, Output> query(key: UseCases.Key<Input, Output>, input: (WorldState) -> Input): Output =
                useCases.execute(key, input(world))
        }
        val tool = ConstructionTool()
        tool.chooseBlueprint(BuildingType.DIRT_FLOOR)
        val start = Cell(2, 3)
        val endOfDrag = Cell(4, 4)

        tool.updatePreview(queries, start, endOfDrag, shift = false)
        val dragPreview = checkNotNull(tool.trace)
        assertTrue(dragPreview.placement.valid(), dragPreview.placement.reason)
        assertEquals(listOf(Cell(2, 3), Cell(3, 3), Cell(4, 3)), dragPreview.cells)
        val drag = tool.traceGesture(start, endOfDrag, shift = false)
        assertEquals(TraceShape.LINE, drag.shape)
        val dragIds = useCases.execute(Blueprints.PLACE_TRACE, drag.request(world))
        tool.recordTrace(drag, dragPreview.cells)

        val endOfExtension = Cell(4, 6)
        tool.movePointer()
        tool.updatePreview(queries, null, endOfExtension, shift = true)
        val extensionPreview = checkNotNull(tool.trace)
        assertTrue(extensionPreview.placement.valid(), extensionPreview.placement.reason)
        assertEquals(listOf(Cell(4, 4), Cell(4, 5), Cell(4, 6)), extensionPreview.cells)
        val extension = tool.traceGesture(endOfExtension, endOfExtension, shift = true)
        val extensionIds = useCases.execute(Blueprints.PLACE_TRACE, extension.request(world))

        val plans = world.colony().snapshot().buildings.associateBy { it.id }
        assertEquals(dragPreview.cells, dragIds.map { plans.getValue(it).origin })
        assertEquals(extensionPreview.cells, extensionIds.map { plans.getValue(it).origin })
    }
}
