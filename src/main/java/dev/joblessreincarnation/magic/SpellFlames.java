package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Only explicit flame interactions, independent of damage, payment and training receipts. */
final class SpellFlames {
    private SpellFlames() {}

    private static boolean active(ServerLevel world, Projectile shot) {
        return world.getServer().isSameThread() && shot.level() == world && !shot.isRemoved()
                && shot.getOwner() instanceof LivingEntity caster && caster.level() == world
                && caster.isAlive() && !caster.isRemoved() && !caster.isSpectator()
                && !(caster instanceof ServerPlayer p && PaulFarewell.active(p));
    }

    private static boolean loaded(ServerLevel world, BlockPos pos) {
        return world.isInWorldBounds(pos) && world.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    private static boolean allowed(ServerLevel world, Projectile shot, BlockPos pos, BlockState expected) {
        return active(world, shot) && world.getWorldBorder().isWithinBounds(pos) && shot.mayInteract(world, pos)
                && loaded(world, pos) && world.getBlockState(pos) == expected;
    }

    private static boolean campfire(BlockState state) {
        return state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE);
    }

    private static boolean candle(BlockState state) {
        return (state.getBlock() instanceof CandleBlock || state.getBlock() instanceof CandleCakeBlock)
                && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft");
    }

    static void ignite(ServerLevel world, FireBallProjectile shot, BlockHitResult hit) {
        if (!active(world, shot)) return;
        var direct = hit.getBlockPos();
        if (!loaded(world, direct) || !world.getWorldBorder().isWithinBounds(direct)) return;
        var state = world.getBlockState(direct);
        if (campfire(state) || candle(state)) {
            light(world, shot, direct, state);
            return;
        }
        // The four-slot hearth retains its direct-hit-only rule.
        if (DemonFixtures.igniteFromFireBall(world, direct, shot) || hit.isInside()) return;
        var adjacent = direct.relative(hit.getDirection());
        if (!loaded(world, adjacent)) return;
        var other = world.getBlockState(adjacent);
        if (campfire(other) || candle(other)) light(world, shot, adjacent, other);
    }

    private static void light(ServerLevel world, FireBallProjectile shot, BlockPos pos, BlockState state) {
        if (state.getValue(BlockStateProperties.LIT) || !state.getFluidState().isEmpty()
                || !allowed(world, shot, pos, state)) return;
        var lit = state.setValue(BlockStateProperties.LIT, true);
        if (world.setBlock(pos, lit, Block.UPDATE_ALL))
            world.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(shot.getOwner(), lit));
    }

    private static boolean fire(BlockState state) {
        return state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE);
    }

    /** ProjectileUtil selects the first swept box, but EntityHitResult stores that entity's origin.
     * Reconstruct only the flame segment, before damage or knockback can move the selected body. */
    static HitResult contact(WaterBolt bolt, HitResult hit) {
        if (!(hit instanceof EntityHitResult body)) return hit;
        var start = bolt.position();
        var box = body.getEntity().getBoundingBox().inflate(.3F);
        var point = box.contains(start) ? start : box.clip(start, start.add(bolt.getDeltaMovement())).orElse(start);
        return new EntityHitResult(body.getEntity(), point);
    }

    /** On a hit, vanilla still has the old position. Never extend past the accepted impact.
     * On a miss use the actual displacement, with a wall check for cancelled native collisions. */
    static void flight(ServerLevel world, WaterBolt bolt, Vec3 from, Vec3 to, boolean hit) {
        if (!active(world, bolt) || !(from.distanceToSqr(to) <= 16) || from.equals(to)) return;
        Vec3 end = hit ? to.lerp(from, 1.0E-6) : to;
        BlockGetter.traverseBlocks(from, end, world, (level, cursor) -> {
            if (!loaded(level, cursor)) return Boolean.FALSE;
            var state = level.getBlockState(cursor);
            if (fire(state)) {
                // A cancelled solid impact can leave the projectile alive. Do not wet through that solid.
                if (!hit && !visible(level, bolt, from, to, null)) return Boolean.FALSE;
                extinguish(level, bolt, cursor.immutable(), state);
            }
            return null;
        }, level -> Boolean.TRUE);
    }

    static void impact(ServerLevel world, WaterBolt bolt, HitResult hit, float radius) {
        if (!active(world, bolt) || hit.getType() == HitResult.Type.MISS) return;
        Vec3 centre = AttackSpellImpact.centre(hit);
        if (hit instanceof BlockHitResult block) {
            var direct = block.getBlockPos();
            var front = direct.relative(block.getDirection());
            douse(world, bolt, direct, centre, true);
            douse(world, bolt, front, centre, false);
            for (Direction side : Direction.Plane.HORIZONTAL)
                douse(world, bolt, front.relative(side), centre, false);
        }
        // Mastery extends the base footprint by the actual configured splash, including entity impacts.
        if (!(radius > 0 && radius <= 8)) return;
        var min = BlockPos.containing(centre.subtract(radius, radius, radius));
        var max = BlockPos.containing(centre.add(radius, radius, radius));
        for (var pos : BlockPos.betweenClosed(min, max)) {
            if (new AABB(pos).distanceToSqr(centre) <= radius * radius)
                douse(world, bolt, pos, centre, false);
        }
    }

    private static void douse(ServerLevel world, WaterBolt bolt, BlockPos pos, Vec3 centre, boolean direct) {
        if (!loaded(world, pos)) return;
        var state = world.getBlockState(pos);
        boolean lit = (campfire(state) || candle(state)) && state.getValue(BlockStateProperties.LIT);
        if (!fire(state) && !lit && !DemonFixtures.hearthBurning(state)) return;
        if (direct || visible(world, bolt, centre, Vec3.atCenterOf(pos), pos))
            extinguish(world, bolt, pos.immutable(), state);
    }

    private static boolean visible(ServerLevel world, WaterBolt bolt, Vec3 start, Vec3 end, @Nullable BlockPos target) {
        boolean hot = BlockGetter.traverseBlocks(start, end, world,
                (level, pos) -> loaded(level, pos) ? null : Boolean.FALSE, level -> Boolean.TRUE);
        if (!hot) return false;
        var block = world.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bolt));
        return block.getType() == HitResult.Type.MISS || block.getBlockPos().equals(target);
    }

    private static void extinguish(ServerLevel world, WaterBolt bolt, BlockPos pos, BlockState state) {
        if (!allowed(world, bolt, pos, state)) return;
        var owner = bolt.getOwner();
        boolean wick = candle(state);
        if (fire(state)) {
            if (!world.removeBlock(pos, false)) return;
            world.gameEvent(owner, GameEvent.BLOCK_DESTROY, pos);
        } else if (wick) {
            AbstractCandleBlock.extinguish(owner instanceof Player player ? player : null, state, world, pos);
        } else if (campfire(state)) {
            CampfireBlock.dowse(owner, world, pos, state);
            if (!world.setBlock(pos, state.setValue(BlockStateProperties.LIT, false), Block.UPDATE_ALL)) return;
        } else if (!DemonFixtures.douseFromWaterBolt(world, pos, bolt)) return;
        // Vanilla candles play their own sound, but their local particles do not reach remote clients.
        if (!wick) world.playSound(null, pos, SoundEvents.GENERIC_EXTINGUISH_FIRE, SoundSource.BLOCKS, .75F, 1F);
        world.sendParticles(ParticleTypes.SMOKE, pos.getX() + .5, pos.getY() + .55, pos.getZ() + .5,
                5, .16, .08, .16, .015);
    }
}
