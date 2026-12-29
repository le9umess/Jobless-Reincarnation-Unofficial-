package dev.joblessreincarnation.music;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Read-only server query for the open continent. Caller supplies absolute player block coordinates. */
final class DemonMusic {
    private static final int SURFACE_DEPTH = 24;

    static boolean contains(ServerLevel level, int x, int y, int z) {
        var server = level.getServer();
        // phase() consults the server's overworld even when called from another dimension.
        if (!server.isSameThread() || level.dimension() != Level.OVERWORLD || level != server.overworld()
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return false;

        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        return atlas != null && atlas.seed() == level.getSeed() && onLand(atlas, x, y, z);
    }

    /** Pure geography, independently checkable with a frozen atlas and no loaded chunks. */
    static boolean onLand(DemonAtlas atlas, int x, int y, int z) {
        if (!atlas.hasRoom()) return false;
        var island = atlas.at(x, z).orElse(null);
        if (island == null) return false;
        double dx = (double) x - island.x(), dz = (double) z - island.z();
        double radius = island.radius();
        if (dx * dx + dz * dz > radius * radius) return false;

        // The bare profile applies shore(atan2(dz, dx)) and returns the solid top Y.
        // IslandSurface.sample would also initialise the story landmark survey.
        var column = new IslandTerrain(atlas, island).sample(x, z);
        return column.blend() == 1 && !column.sea() && y >= column.ground() - SURFACE_DEPTH;
    }

    private DemonMusic() {}
}
