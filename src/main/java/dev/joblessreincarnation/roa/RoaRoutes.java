package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaTerrain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Route candidates in the saved Roa environment; the coach still checks actual loaded terrain. */
public final class RoaRoutes {
    private static final BlockPos OUTSIDE_GATE = new BlockPos(-8, 4, 87);
    private static final int BEND_INSET = 5;
    // On the west avenue, five blocks north of coach_02; not inside its occupied home cell.
    private static final BlockPos COACH_STOP = new BlockPos(24, 4, 87);
    // Public side of the mansion gate. The coach finishes facing west; this is not the interior.
    private static final List<BlockPos> ESCORT_CITY = List.of(
            new BlockPos(37, 4, 87), new BlockPos(48, 4, 89),
            new BlockPos(67, 4, 95), new BlockPos(84, 4, 95),
            new BlockPos(107, 4, 83), new BlockPos(108, 4, 79),
            new BlockPos(104, 4, 76), new BlockPos(96, 4, 75),
            new BlockPos(91, 4, 75));

    /** The planned west road sign, using the same position and grade as RoaRoadSigns. */
    public static BlockPos villageSign(RoaEnvironment env) {
        Objects.requireNonNull(env, "env");
        var shoulder = env.landmarks().at("village_fork").west(48).north(4);
        int feet = RoaTerrain.of(env).roadFeetY(shoulder.getX(), shoulder.getZ())
                .orElseThrow(() -> new IllegalArgumentException("Village road sign has no planned road grade"));
        // Placement can still be skipped or changed in a live world; this is not a block lookup.
        return new BlockPos(shoulder.getX(), feet, shoulder.getZ());
    }

    /** Escort goes to the mansion; public journeys connect the west road sign and coach stop. */
    public static RoaCoachEntity.Route build(RoaEnvironment env, boolean toVillage, boolean escort) {
        Objects.requireNonNull(env, "env");
        if (env.layoutVersion() != RoaEnvironment.VERSION) throw new IllegalArgumentException("Unsupported Roa layout");
        if (toVillage && escort) throw new IllegalArgumentException("Escort is the first trip to Roa");

        var marks = env.landmarks();
        var terrain = RoaTerrain.of(env);
        BlockPos origin = marks.at("city_origin");
        BlockPos start = villageSign(env).south(4);
        BlockPos west = marks.at("west_bend"), avenue = marks.at("avenue_bend");
        var points = new ArrayList<Vec3>();
        points.add(roadPoint(env, terrain, start));
        // Chamfer both saved road bends so the long nose does not extend beyond their graded caps.
        points.add(roadPoint(env, terrain, west.east(BEND_INSET)));
        points.add(roadPoint(env, terrain, west.north(BEND_INSET)));
        points.add(roadPoint(env, terrain, avenue.south(BEND_INSET)));
        points.add(roadPoint(env, terrain, avenue.east(BEND_INSET)));
        points.add(cityPoint(origin, OUTSIDE_GATE));
        int outsideIndex = points.size() - 1;
        points.add(cityPoint(origin, COACH_STOP));
        if (escort) for (var point : ESCORT_CITY) points.add(cityPoint(origin, point));
        if (toVillage) Collections.reverse(points);

        // For regular public trips the approved skip target is the final station; escort retains the entry scene.
        int skipIndex = escort ? outsideIndex : points.size() - 1;
        return new RoaCoachEntity.Route(List.copyOf(points), skipIndex);
    }

    /** Resume at the first stop inside the west gate. The market and mansion legs cannot be skipped. */
    static RoaCoachEntity.Route resumeEscort(RoaEnvironment env) {
        var full = build(env, false, true);
        return new RoaCoachEntity.Route(full.points().subList(full.skipIndex() + 1, full.points().size()), -1);
    }

    private static Vec3 cityPoint(BlockPos origin, BlockPos local) {
        return Vec3.atBottomCenterOf(origin.offset(local));
    }

    private static Vec3 roadPoint(RoaEnvironment env, RoaTerrain terrain, BlockPos point) {
        int x = point.getX(), z = point.getZ();
        int feet = terrain.roadFeetY(x, z)
                .orElseThrow(() -> new IllegalArgumentException("Road waypoint has no planned road grade: " + point));
        // Match the generated RoaTerrain paving: a dirt path has a 15/16-block collision top.
        // This is an estimate for unmodified generated columns, not a substitute for CoachGround.fit.
        int variation = Math.floorMod(Mth.getSeed(x, 19, z) ^ env.landmarks().fingerprint(), 17);
        double y = feet - (variation >= 4 ? 1.0 / 16.0 : 0.0);
        return new Vec3(x + 0.5, y, z + 0.5);
    }

    private RoaRoutes() {}
}
