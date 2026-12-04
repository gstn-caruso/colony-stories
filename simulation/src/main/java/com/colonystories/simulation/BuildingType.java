package com.colonystories.simulation;

import com.colonystories.economy.internal.Resource;
import java.util.ArrayList;
import java.util.List;

public enum BuildingType {
    CABIN("Cabaña", 4, 3, 8, 32),
    DEPOT("Depósito", 5, 4, 12, 48),
    COOP("Gallinero", 4, 3, 6, 24),
    WALL("Pared", 1, 1, 1, 4),
    DOOR("Puerta", 1, 1, 2, 8),
    BED("Cama", 1, 2, 3, 12),
    WOOD_FLOOR("Piso de madera", 1, 1, 1, 4, Resource.WOOD),
    STONE_FLOOR("Piso de piedra", 1, 1, 1, 4, Resource.STONE);

    public static final List<BuildingType> ROOFED = List.of(CABIN, DEPOT, COOP);
    public final String label;
    public final int width, height, wood, work, materialUnits;
    public final Resource material;

    BuildingType(String label, int width, int height, int wood, int work) {
        this(label, width, height, wood, work, Resource.WOOD);
    }

    BuildingType(String label, int width, int height, int materialUnits, int work, Resource material) {
        this.label = label;
        this.width = width;
        this.height = height;
        this.material = material;
        this.materialUnits = materialUnits;
        wood = material == Resource.WOOD ? materialUnits : 0;
        this.work = work;
    }

    public boolean isFloor() {
        return this == WOOD_FLOOR || this == STONE_FLOOR;
    }

    public int dismantleWork() {
        return work / 2;
    }

    public int salvageUnits() {
        return (materialUnits + 1) / 2;
    }

    public int width(int rotation) {
        return rotation % 2 == 0 ? width : height;
    }

    public int height(int rotation) {
        return rotation % 2 == 0 ? height : width;
    }

    public record Layout(
            List<Cell> footprint, List<Cell> walls, List<Cell> inside, Cell door, Cell approach,
            List<Cell> blocked, List<Cell> workStands) {
        public boolean needsClearingAt(Cell cell) {
            return cell.equals(approach) || footprint.contains(cell);
        }

        public List<Cell> outsideStands() {
            return footprint.stream().flatMap(cell -> cell.neighbors().stream())
                    .distinct().filter(cell -> !footprint.contains(cell)).toList();
        }
    }

    public Layout layout(Cell origin, int rotation) {
        if (rotation < 0 || rotation > 3) throw new IllegalArgumentException("Giro inválido");
        if (!hasRoof()) return pieceLayout(origin, rotation);
        List<Cell> footprint = new ArrayList<>();
        List<Cell> walls = new ArrayList<>();
        List<Cell> inside = new ArrayList<>();
        Cell door = rotate(origin, 1, 0, rotation);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Cell cell = rotate(origin, x, y, rotation);
                footprint.add(cell);
                if (x > 0 && y > 0 && x < width - 1 && y < height - 1) {
                    inside.add(cell);
                } else if (!cell.equals(door)) {
                    walls.add(cell);
                }
            }
        }
        return new Layout(
                List.copyOf(footprint),
                List.copyOf(walls),
                List.copyOf(inside),
                door,
                rotate(origin, 1, -1, rotation),
                List.copyOf(walls),
                List.copyOf(inside));
    }

    public boolean hasRoof() {
        return ROOFED.contains(this);
    }

    private Layout pieceLayout(Cell origin, int rotation) {
        if (isFloor()) {
            List<Cell> stands = new ArrayList<>();
            stands.add(origin);
            stands.addAll(origin.neighbors());
            return new Layout(List.of(origin), List.of(), List.of(), null, null, List.of(), List.copyOf(stands));
        }
        // The first cell of the bed is its foot, where a resting colonist enters.
        List<Cell> footprint = this == BED
                ? List.of(rotate(origin, 0, 0, rotation), rotate(origin, 0, 1, rotation))
                : List.of(origin);
        List<Cell> stands = footprint.stream().flatMap(cell -> cell.neighbors().stream())
                .filter(cell -> !footprint.contains(cell)).distinct().toList();
        List<Cell> walls = this == WALL ? footprint : List.of();
        return new Layout(footprint, walls, List.of(), this == DOOR ? origin : null, null,
                this == DOOR ? List.of() : footprint, stands);
    }

    private Cell rotate(Cell origin, int x, int y, int rotation) {
        return switch (rotation) {
            case 0 -> origin.plus(x, y);
            case 1 -> origin.plus(height - 1 - y, x);
            case 2 -> origin.plus(width - 1 - x, height - 1 - y);
            case 3 -> origin.plus(y, width - 1 - x);
            default -> throw new IllegalArgumentException("Giro inválido");
        };
    }
}
