package com.colonystories.construction;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony;
import com.colonystories.simulation.Colony.TraceShape;
import com.colonystories.simulation.RoomPlan;
import com.colonystories.simulation.WorldState;
import java.util.List;

public final class Blueprints {
    public record PlacementRequest(WorldState world, BuildingType type, Cell origin, int rotation) {}
    public record RoomRequest(WorldState world, RoomPlan room, Cell door) {}
    public record BedOwnership(WorldState world, long bedId, long ownerId) {}
    public record RoomProbe(WorldState world, Cell cell) {}
    public record Cancellation(WorldState world, long buildingId) {}
    public record ClearanceRequest(WorldState world, long buildingId) {}
    public record TraceRequest(WorldState world, BuildingType type, Cell from, Cell to, TraceShape shape) {
        public TraceRequest(WorldState world, BuildingType type, Cell from, Cell to) {
            this(world, type, from, to, TraceShape.defaultFor(type));
        }
    }
    public record DoorRequest(WorldState world, long buildingId, boolean open) {}
    public record DismantlingRequest(WorldState world, long buildingId, boolean designated) {}
    public static final UseCases.Key<PlacementRequest, Colony.Placement> PREVIEW = new UseCases.Key<>("construction.preview");
    public static final UseCases.Key<PlacementRequest, Long> PLACE = new UseCases.Key<>("construction.place");
    public static final UseCases.Key<RoomRequest, Colony.Placement> PREVIEW_ROOM = new UseCases.Key<>("construction.previewRoom");
    public static final UseCases.Key<RoomRequest, Long> PLACE_ROOM = new UseCases.Key<>("construction.placeRoom");
    public static final UseCases.Key<BedOwnership, Boolean> ASSIGN_BED_OWNER = new UseCases.Key<>("construction.assignBedOwner");
    public static final UseCases.Key<RoomProbe, Integer> ROOM_SIZE = new UseCases.Key<>("construction.roomSize");
    public static final UseCases.Key<Cancellation, Boolean> CANCEL = new UseCases.Key<>("construction.cancel");
    public static final UseCases.Key<ClearanceRequest, Boolean> NEEDS_CLEARING = new UseCases.Key<>("construction.needsClearing");
    public static final UseCases.Key<TraceRequest, Colony.Trace> PREVIEW_TRACE = new UseCases.Key<>("construction.previewTrace");
    public static final UseCases.Key<TraceRequest, List<Long>> PLACE_TRACE = new UseCases.Key<>("construction.placeTrace");
    public static final UseCases.Key<DoorRequest, Boolean> SET_DOOR_OPEN = new UseCases.Key<>("construction.setDoorOpen");
    public static final UseCases.Key<DismantlingRequest, Boolean> SET_DISMANTLING = new UseCases.Key<>("construction.setDismantling");
    public static final UseCases.Key<ClearanceRequest, String> BLOCKAGE = new UseCases.Key<>("construction.blockage");

    public static void register(UseCases useCases) {
        useCases.register(PREVIEW, new Preview());
        useCases.register(PLACE, new Place());
        useCases.register(PREVIEW_ROOM, input -> input.world().colony().previewRoom(input.room(), input.door()));
        useCases.register(PLACE_ROOM, input -> input.world().colony().placeRoom(input.room(), input.door()));
        useCases.register(ASSIGN_BED_OWNER, input -> input.world().colony().assignBedOwner(input.bedId(), input.ownerId()));
        useCases.register(ROOM_SIZE, input -> input.world().colony().roomSize(input.cell()));
        useCases.register(CANCEL, new Cancel());
        useCases.register(NEEDS_CLEARING, input -> input.world().colony().siteNeedsClearing(input.buildingId()));
        useCases.register(PREVIEW_TRACE,
                input -> input.world().colony().previewTrace(input.type(), input.from(), input.to(), input.shape()));
        useCases.register(PLACE_TRACE,
                input -> input.world().colony().placeTrace(input.type(), input.from(), input.to(), input.shape()));
        useCases.register(SET_DOOR_OPEN, input -> input.world().colony().setDoorOpen(input.buildingId(), input.open()));
        useCases.register(SET_DISMANTLING, input -> input.designated()
                ? input.world().colony().designateDismantling(input.buildingId())
                : input.world().colony().cancelDismantling(input.buildingId()));
        useCases.register(BLOCKAGE, input -> input.world().colony().siteBlockage(input.buildingId()));
    }

    private Blueprints() {}

    private static final class Preview implements UseCase<PlacementRequest, Colony.Placement> {
        @Override
        public Colony.Placement execute(PlacementRequest input) {
            return input.world().colony().preview(input.type(), input.origin(), input.rotation());
        }
    }

    private static final class Place implements UseCase<PlacementRequest, Long> {
        @Override
        public Long execute(PlacementRequest input) {
            return input.world().colony().place(input.type(), input.origin(), input.rotation());
        }
    }

    private static final class Cancel implements UseCase<Cancellation, Boolean> {
        @Override
        public Boolean execute(Cancellation input) {
            return input.world().colony().cancel(input.buildingId());
        }
    }
}
