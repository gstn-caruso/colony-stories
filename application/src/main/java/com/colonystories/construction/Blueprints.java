package com.colonystories.construction;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.BuildingType;
import com.colonystories.simulation.Cell;
import com.colonystories.simulation.Colony;
import com.colonystories.simulation.RoomPlan;
import com.colonystories.simulation.WorldState;

public final class Blueprints {
    public record PlacementRequest(WorldState world, BuildingType type, Cell origin, int rotation) {}
    public record RoomRequest(WorldState world, RoomPlan room, Cell door) {}
    public record BedOwnership(WorldState world, long bedId, long ownerId) {}
    public record RoomProbe(WorldState world, Cell cell) {}
    public record Cancellation(WorldState world, long buildingId) {}
    public record ClearanceRequest(WorldState world, long buildingId) {}
    public static final UseCases.Key<PlacementRequest, Colony.Placement> PREVIEW = new UseCases.Key<>("construction.preview");
    public static final UseCases.Key<PlacementRequest, Long> PLACE = new UseCases.Key<>("construction.place");
    public static final UseCases.Key<RoomRequest, Colony.Placement> PREVIEW_ROOM = new UseCases.Key<>("construction.previewRoom");
    public static final UseCases.Key<RoomRequest, Long> PLACE_ROOM = new UseCases.Key<>("construction.placeRoom");
    public static final UseCases.Key<BedOwnership, Boolean> ASSIGN_BED_OWNER = new UseCases.Key<>("construction.assignBedOwner");
    public static final UseCases.Key<RoomProbe, Integer> ROOM_SIZE = new UseCases.Key<>("construction.roomSize");
    public static final UseCases.Key<Cancellation, Boolean> CANCEL = new UseCases.Key<>("construction.cancel");
    public static final UseCases.Key<ClearanceRequest, Boolean> NEEDS_CLEARING = new UseCases.Key<>("construction.needsClearing");

    public static void register(UseCases useCases) {
        useCases.register(PREVIEW, new Preview());
        useCases.register(PLACE, new Place());
        useCases.register(PREVIEW_ROOM, input -> input.world().colony().previewRoom(input.room(), input.door()));
        useCases.register(PLACE_ROOM, input -> input.world().colony().placeRoom(input.room(), input.door()));
        useCases.register(ASSIGN_BED_OWNER, input -> input.world().colony().assignBedOwner(input.bedId(), input.ownerId()));
        useCases.register(ROOM_SIZE, input -> input.world().colony().roomSize(input.cell()));
        useCases.register(CANCEL, new Cancel());
        useCases.register(NEEDS_CLEARING, input -> input.world().colony().siteNeedsClearing(input.buildingId()));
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
