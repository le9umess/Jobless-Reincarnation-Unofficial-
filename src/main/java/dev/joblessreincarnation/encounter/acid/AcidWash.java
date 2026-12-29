package dev.joblessreincarnation.encounter.acid;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Resolve each bolt exactly at its authoritative impact. Neither ownership nor the flight path matters. */
public final class AcidWash {
    private AcidWash() {}

    public static void at(ServerLevel world, Vec3 hit, double splash) {
        if (!world.getServer().isSameThread() || !Double.isFinite(hit.x+hit.y+hit.z)
                || !Double.isFinite(splash) || splash < 0 || splash > 8) return;
        // A mobile owner can be at the far side of its 40-block range from its earlier patch.
        // Query the loaded entity index only. The patch itself handles distance and occlusion.
        double r = 2 * 40 + 2 + splash + 2;
        var bounds = new AABB(hit.x-r,world.getMinBuildHeight(),hit.z-r,
                hit.x+r,world.getMaxBuildHeight(),hit.z+r);
        for (var wolf : world.getEntitiesOfClass(AcidWolfEntity.class,bounds,
                wolf -> wolf.isAlive() && wolf.poolCount() > 0)) wolf.wash(hit,splash);
    }
}
