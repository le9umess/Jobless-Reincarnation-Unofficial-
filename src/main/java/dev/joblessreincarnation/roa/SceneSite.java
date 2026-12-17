package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** All coordinates are feet relative to the saved v1 city origin, never absolute seed coordinates. */
enum SceneSite {
    MARKET("market", 120,82, 118,82, 122,82),
    BOOKSHOP("bookshop", 135,51, 133,51, 132,52),
    STUDY("study", 62,58, 60,56, 63,56),
    COURTYARD("courtyard", 66,44, 64,44, 68,44),
    HALL("hall", 78,32, 80,32, 74,31),
    NORTH("grass", -10,72, -9,74, -11,74),
    SOUTH("grass", -14,99, -13,101, -15,101);

    final String prompt;
    private final BlockPos centre;
    private final BlockPos eris;
    private final BlockPos guide;

    SceneSite(String prompt, int x, int z, int ex, int ez, int gx, int gz) {
        this.prompt = prompt;
        centre = new BlockPos(x,4,z);
        eris = new BlockPos(ex,4,ez);
        guide = new BlockPos(gx,4,gz);
    }

    BlockPos destination(BlockPos city) { return city.offset(centre); }
    BlockPos mark(BlockPos city, boolean student) { return city.offset(student ? eris : guide); }

    boolean near(BlockPos city, Vec3 pos, double radius) {
        Vec3 d = pos.subtract(Vec3.atBottomCenterOf(destination(city)));
        return Math.abs(d.y) <= 1.5 && d.horizontalDistanceSqr() <= radius * radius;
    }

    static boolean clear(ServerLevel world, Mob actor, BlockPos point) {
        return clear(world, actor, point, RoaRampart.active(world));
    }

    private static boolean clear(ServerLevel world, Mob actor, BlockPos point, @Nullable RoaRampart wall) {
        var box = actor.getDimensions(actor.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(point));
        return (wall == null || !wall.blocks(box)) && NpcLoadedChunks.ready(world, box) && world.isPositionEntityTicking(point)
                && world.getWorldBorder().isWithinBounds(box)
                && safeGround(world, point)
                && !world.containsAnyLiquid(box) && world.noCollision(actor, box)
                && world.getEntities(actor, box, e -> !e.isSpectator() && e.isAlive()
                        && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }

    static boolean safeGround(ServerLevel world, BlockPos mark) {
        var floor = world.getBlockState(mark.below());
        if (!floor.isFaceSturdy(world, mark.below(), Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)
                || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE) || floor.is(Blocks.CACTUS)) return false;
        for (int dy = 0; dy <= 1; dy++) {
            var state = world.getBlockState(mark.above(dy));
            if (state.is(BlockTags.FIRE) || state.is(BlockTags.PORTALS) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.COBWEB)) return false;
        }
        return true;
    }

    static @Nullable BlockPos safeSpot(ServerLevel world, Mob actor, BlockPos target, int radius) {
        return safeSpot(world, actor, target, radius, RoaRampart.active(world));
    }

    static @Nullable BlockPos safeSpot(ServerLevel world, Mob actor, BlockPos target, int radius, @Nullable RoaRampart wall) {
        for (var pos : BlockPos.withinManhattan(target, radius, 0, radius))
            if (clear(world, actor, pos, wall)) return pos.immutable();
        return null;
    }

    static void place(Mob actor, BlockPos at) {
        actor.getNavigation().stop();
        actor.moveTo(Vec3.atBottomCenterOf(at));
        actor.setDeltaMovement(Vec3.ZERO);
        actor.resetFallDistance();
        actor.setOnGround(true);
        actor.hasImpulse = true;
    }
}
