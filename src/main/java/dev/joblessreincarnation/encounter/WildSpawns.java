package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Native single-mob admission only. Vanilla retains all local and global population accounting. */
public final class WildSpawns {
    private WildSpawns() {}

    public static boolean admits(ServerLevel world, BlockPos feet, @Nullable Mob self, WildHabitat.Kind kind) {
        if (!world.getServer().isSameThread() || world.dimension() != Level.OVERWORLD
                || !world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || !world.isInWorldBounds(feet) || !world.isPositionEntityTicking(feet)
                || DemonWorlds.phase(world) != DemonWorlds.Phase.OPEN) return false;
        boolean predator = kind == WildHabitat.Kind.ACID_WOLF;
        if (predator && !StoneTreantSpawns.enabled(world)) return false;
        var at = feet.getBottomCenter();
        boolean present = false;
        for (var p : world.players()) {
            if (p.isFakePlayer() || !p.isAlive() || p.isRemoved() || p.isSpectator()) continue;
            double d = p.distanceToSqr(at);
            if (d <= 24 * 24) return false;
            if (d <= (predator ? 96 * 96 : 120 * 120) && world.getEntity(p.getUUID()) == p && StoneTreantSpawns.traveler(p))
                present = true;
        }
        if (!present || !WildHabitat.maySpawn(world, feet, kind, self)) return false;
        var expected = predator ? dev.joblessreincarnation.registry.ModContent.ACID_WOLF.get()
                : dev.joblessreincarnation.registry.ModContent.GREAT_TORTOISE.get();
        if (self != null && self.getType() != expected) return false;
        int neighbours = 0;
        var species = predator ? WildSpawnRules.Species.ACID : WildSpawnRules.Species.TORTOISE;
        // Measure the spacing from the original pad. A predator can be 40 blocks from it.
        double reach = species.spacing + (predator ? 41 : 25);
        for (var mob : world.getEntitiesOfClass(Mob.class,new AABB(at.x-reach,world.getMinBuildHeight(),at.z-reach,
                at.x+reach,world.getMaxBuildHeight(),at.z+reach), mob -> mob != self && mob.isAlive())) {
            if (mob.getType() == expected) {
                var pad = mob instanceof dev.joblessreincarnation.encounter.acid.AcidWolfEntity wolf
                        ? wolf.origin() : ((dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity)mob).origin();
                if (!WildSpawnRules.separated(feet,pad,species.spacing)) return false;
            }
            if (predator && mob.getType().getCategory() == MobCategory.MONSTER
                    && mob.distanceToSqr(at) <= 64 * 64 && ++neighbours >= 8) return false;
        }
        return WildSpawnRules.hidden(world,species,feet);
    }
}
