package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;

/**
 * Exact clearance from the winding trail. Each main island owns one bounded cache of immutable
 * terrain samples. A slot collision only evicts a bitmap, never changes a decision. No chunk reads.
 */
final class StoneTreantTrail {
    static final int GAP = 12;
    private static final int[] WIDTH = new int[GAP];
    static {
        // Equal to twelve is clear. An integer disk of squared radius 143 covers all closer columns.
        for (int dz = 0; dz < GAP; dz++) WIDTH[dz] = (int)Math.sqrt(GAP * GAP - 1 - dz * dz);
    }

    private final DemonAtlas atlas;
    private final IslandTerrain terrain;
    private final Tile[] tiles = new Tile[32 * 32];

    StoneTreantTrail(DemonAtlas atlas, IslandTerrain terrain) {
        this.atlas = atlas;
        this.terrain = terrain;
    }

    private static final class Tile {
        final int x, z;
        // In each row, bit n marks trail, bit n+16 means that column was evaluated.
        final int[] rows = new int[16];

        Tile(int x, int z) {
            this.x = x;
            this.z = z;
        }
    }

    /** v1 offset at most 29 + 38 + 6.5 + 2.2, half width at most 2.8. */
    private boolean nearRoute(int x, int z) {
        var marks = atlas.marks();
        for (int i = 1; i < marks.size(); i++) {
            var a = marks.get(i - 1);
            var b = marks.get(i);
            double dx = b.x() - a.x(), dz = b.z() - a.z();
            double px = (double) x - a.x(), pz = (double) z - a.z();
            double t = Math.clamp((px * dx + pz * dz) / (dx * dx + dz * dz), 0, 1);
            double u = px - t * dx, v = pz - t * dz;
            if (u * u + v * v <= (80 + GAP) * (80 + GAP)) return true;
        }
        return false;
    }

    // Normally called on the server thread. Keep the tiles consistent for independent terrain queries.
    synchronized boolean clear(int x, int z) {
        if (!nearRoute(x, z)) return true;
        for (int dz = 0; dz < GAP; dz++) {
            if (hits(x, z + dz, WIDTH[dz]) || dz != 0 && hits(x, z - dz, WIDTH[dz])) return false;
        }
        return true;
    }

    private boolean hits(int x, int z, int radius) {
        int cz = z >> 4, row = z & 15;
        int left = x - radius, right = x + radius;
        for (int cx = left >> 4; cx <= (right >> 4); cx++) {
            int slot = (cz & 31) * 32 + (cx & 31);
            var tile = tiles[slot];
            if (tile == null || tile.x != cx || tile.z != cz) tiles[slot] = tile = new Tile(cx, cz);
            int base = cx << 4;
            int lo = Math.max(left - base, 0), hi = Math.min(right - base, 15);
            int mask = (2 << hi) - (1 << lo);
            int bits = tile.rows[row];
            if ((bits & mask) != 0) return true;
            int pending = mask & ~(bits >>> 16);
            while (pending != 0) {
                int bit = Integer.lowestOneBit(pending);
                pending ^= bit;
                bits |= bit << 16;
                if (terrain.sample(base + Integer.numberOfTrailingZeros(bit), z).trail()) {
                    tile.rows[row] = bits | bit;
                    return true;
                }
            }
            tile.rows[row] = bits;
        }
        return false;
    }
}
