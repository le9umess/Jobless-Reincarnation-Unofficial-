package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Death sites and sight lines belong to one live level, not to a seed or a previous visit. */
public final class WildSpawnRules {
    public enum Species {
        PACK(160,1.48), ACID(128,1.5), TREANT(64,1.1), TORTOISE(64,2.7);
        public final int spacing;
        private final double top;
        Species(int spacing,double top) { this.spacing=spacing; this.top=top; }
    }
    private static final int RECOVERY = 12_000;
    private static final WeakHashMap<ServerLevel,List<Loss>> LOSSES = new WeakHashMap<>();
    private record Loss(Species kind, BlockPos home, long when) {}

    private WildSpawnRules() {}

    public static void lost(ServerLevel level, Species kind, BlockPos home) {
        if (!level.getServer().isSameThread() || home == null) return;
        long now = level.getGameTime();
        var list = LOSSES.computeIfAbsent(level, unused -> new ArrayList<>());
        list.removeIf(l -> !waiting(now,l.when) || (l.kind == kind && home.equals(l.home)));
        list.add(new Loss(kind, home.immutable(), now));
    }

    static boolean waiting(long now,long since) { return now >= since && now - since < RECOVERY; }

    public static boolean separated(BlockPos a, BlockPos b, int radius) {
        double dx = (double)a.getX()-b.getX(), dz = (double)a.getZ()-b.getZ();
        return dx*dx + dz*dz > radius*radius;
    }

    static boolean recovering(ServerLevel level, Species kind, BlockPos feet) {
        var list = LOSSES.get(level);
        if (list == null) return false;
        long now = level.getGameTime();
        for (var entry : list)
            if (entry.kind == kind && waiting(now,entry.when) && !separated(feet,entry.home,kind.spacing)) return true;
        return false;
    }

    public static boolean hidden(ServerLevel level, Species kind, BlockPos feet) {
        if (recovering(level,kind,feet)) return false;
        var ground = feet.getBottomCenter();
        int visible = kind == Species.TORTOISE ? 96 : 64;
        for (var viewer : level.players()) {
            if (viewer.isFakePlayer() || !viewer.isAlive() || viewer.isRemoved() || viewer.isSpectator()
                    || viewer.distanceToSqr(ground) > visible*visible) continue;
            var eye = viewer.getEyePosition();
            var middle = ground.add(0,kind.top*.55,0);
            // A conservative cone for an unreported client FOV. Block vision uses real colliders.
            if (viewer.getLookAngle().dot(middle.subtract(eye).normalize()) < .5) continue;
            var crown = ground.add(0,kind.top*.95,0);
            if (!NpcLoadedChunks.ready(level,new AABB(eye,crown))) return false;
            if (unblocked(level,viewer,eye,middle) || unblocked(level,viewer,eye,crown)) return false;
        }
        return true;
    }

    private static boolean unblocked(ServerLevel level, net.minecraft.world.entity.Entity viewer, Vec3 eye, Vec3 target) {
        return level.clip(new ClipContext(eye,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,viewer))
                .getType() == HitResult.Type.MISS;
    }
}
