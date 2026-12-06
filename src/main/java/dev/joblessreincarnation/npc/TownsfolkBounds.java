package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Where a passer-by never chooses to walk, so it stays out of the graduation exam's way:
 * <ul>
 *   <li>Buena's south gate lane, village layout x 81-95, z 172-189: the gate cell (88,175), the exit to (88,189)
 *       that the teacher and Caravaggio leave by, and the horse's pasture rows z 172-174 in front of the gate.</li>
 *   <li>The remembered exam field: {@value #EXAM_FIELD_RADIUS} blocks around its centre, which covers the tree, the
 *       earth fortress and both actors' marks, so a passer-by can never be the "non-player" holding up the fortress.</li>
 * </ul>
 * Homes belong inside a settlement and the home circle is at most {@value TownsfolkEntity#MAX_HOME_RADIUS} blocks, so
 * the road from the gate to the field is out of reach anyway. A home placed inside a zone keeps the passer-by standing.
 */
public final class TownsfolkBounds {
    /** Layout coordinates of the south gate lane, inclusive. */
    public static final int GATE_LANE_MIN_X = 81, GATE_LANE_MAX_X = 95, GATE_LANE_MIN_Z = 172, GATE_LANE_MAX_Z = 189;
    public static final int EXAM_FIELD_RADIUS = 24;

    /** The zones of one level, read once per stroll choice. */
    public record Zones(@Nullable BuenaVillagePlan village, @Nullable BlockPos examField) {
        public static final Zones NONE = new Zones(null, null);

        public boolean excluded(BlockPos pos) {
            return village != null && inGateLane(village.originX, village.originZ, pos.getX(), pos.getZ())
                    || examField != null && nearExamField(examField, pos.getX(), pos.getZ());
        }
    }

    public static Zones zones(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return Zones.NONE;
        BuenaVillageData village = BuenaVillageData.get(level);
        return new Zones(village == null ? null : village.plan(), rememberedField(level));
    }

    public static @Nullable BlockPos rememberedField(ServerLevel level) {
        GraduationField.Memory field = GraduationField.Memory.read(level);
        return field == null || field.invalid != null ? null : field.centre;
    }

    public static boolean excluded(ServerLevel level, BlockPos pos) { return zones(level).excluded(pos); }

    /** Whether world (x, z) lies in the south gate lane of a village whose layout origin is (originX, originZ). */
    public static boolean inGateLane(int originX, int originZ, int x, int z) {
        int localX = x - originX, localZ = z - originZ;
        return localX >= GATE_LANE_MIN_X && localX <= GATE_LANE_MAX_X && localZ >= GATE_LANE_MIN_Z && localZ <= GATE_LANE_MAX_Z;
    }

    /** Horizontal distance from the field centre, block centre to block centre. */
    public static boolean nearExamField(BlockPos centre, int x, int z) {
        long dx = x - centre.getX(), dz = z - centre.getZ();
        return dx * dx + dz * dz <= (long)EXAM_FIELD_RADIUS * EXAM_FIELD_RADIUS;
    }

    private TownsfolkBounds() {}
}
