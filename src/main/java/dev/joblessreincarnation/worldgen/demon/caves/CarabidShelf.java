package dev.joblessreincarnation.worldgen.demon.caves;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

/** Immutable positions only. Reuse the actual carve on a worker, never inspect a world or fill a chunk here. */
public record CarabidShelf(Cell centre, boolean acrossX, float wallYaw, List<Cell> feet, List<Cell> fossils) {
    public record Cell(int x, int y, int z) {}

    public CarabidShelf {
        feet = List.copyOf(feet);
        fossils = List.copyOf(fossils);
    }

    public static Optional<CarabidShelf> plan(DemonAtlas atlas, DemonAtlas.Island island, boolean structures) {
        var terrain = new IslandTerrain(atlas, island);
        var sites = new IslandSites(atlas, terrain, structures);
        CavePlan cave;
        try {
            cave = new CavePlan(atlas, terrain, sites);
        } catch (CavePlan.NoRoom unavailable) {
            return Optional.empty();
        }
        // The upper spiral is a wall at w=-4. Only its inner feet (w=-3) are resting places.
        int y = cave.entry.y(cave.fan) + 1;
        Cell centre = null;
        var cut = new CaveCut(cave, structures);
        var cells = new HashMap<Cell, CaveCut.Tile>();
        var feet = new ArrayList<Cell>();
        var fossils = new ArrayList<Cell>();
        var sampled = new java.util.HashSet<Cell>();
        for (int r = -5; r <= 5; r++) {
            int u = cave.shell + r, v = cave.entry.v + cave.bend(u) - 3;
            var at = new Cell(cave.site.x(u, v), y, cave.site.z(u, v));
            var wall = new Cell(cave.site.x(u, v - 1), y, cave.site.z(u, v - 1));
            if (r == 0) centre = at;
            for (var point : List.of(at, wall)) {
                var corner = new Cell(point.x & ~15, 0, point.z & ~15);
                if (sampled.add(corner)) cut.chunk(terrain, corner.x, corner.z, (x, h, z, tile) -> {
                    if (h >= y - 1 && h <= y + 12)
                        cells.put(new Cell(x, h, z), tile);
                });
            }
            if (cells.get(new Cell(at.x, y - 1, at.z)) != CaveCut.Tile.SHALE
                    || cells.get(at) != CaveCut.Tile.AIR || cells.get(new Cell(at.x, y + 1, at.z)) != CaveCut.Tile.AIR
                    || sites.reservedFull(at.x, at.z)) continue;
            feet.add(at);
            for (int h = y; h <= y + 12; h++) {
                var sample = new Cell(wall.x, h, wall.z);
                if (cells.get(sample) == CaveCut.Tile.FOSSIL) fossils.add(sample);
            }
        }
        if (centre == null || feet.size() < 2 || fossils.size() < 2) return Optional.empty();
        // Face the rock. The shell then lands towards the open gallery, not inside the supporting wall.
        float yaw = (float) Math.toDegrees(Math.atan2(-cave.site.dz(), -cave.site.dx()));
        return Optional.of(new CarabidShelf(centre, cave.site.dx() == 0, yaw, feet, fossils));
    }
}
