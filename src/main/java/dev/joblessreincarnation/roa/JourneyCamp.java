package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.io.IOException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.Nullable;

/** Cooking is witnessed at the fire. An existing stack of roast meat is never a completion event. */
public final class JourneyCamp {
    private JourneyCamp() {}

    public static boolean fire(ServerLevel level,BlockPos pos) {
        if (!level.getServer().isSameThread() || level != level.getServer().overworld()
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return false;
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        if (atlas == null || atlas.marks().size() < 5) return false;
        var mark = atlas.marks().get(3);
        if (Math.abs(mark.x()-(long)pos.getX()) > 80 || Math.abs(mark.z()-(long)pos.getZ()) > 80)
            return false;
        var route = JourneyRoute.resolve(level);
        return route != null && (pos.equals(route.hearth()) || alternate(route,pos)
                && IslandJourney.cookingHere(level,pos));
    }

    /** If the original fire is gone, accept a replacement nearby, never replace the player's blocks. */
    static boolean alternate(JourneyRoute route, BlockPos pos) {
        return route.camp().distSqr(pos)<=12*12 || route.hearth().distSqr(pos)<=8*8;
    }

    /** Only a newly accepted raw portion can start the local evening. A loaded recipe cannot. */
    public static void started(ServerLevel level, CampHearthEntity hearth, ServerPlayer cook, ItemStack portion) {
        if (raw(portion) && level.getServer().isSameThread() && hearth.getLevel() == level && !hearth.isRemoved()
                && DemonFixtures.hearthBurning(hearth.getBlockState()))
            IslandJourney.beginDusk(level, hearth, cook);
    }

    public static void cooked(ServerLevel level,BlockPos pos,ItemStack raw,ItemStack cooked) {
        if (raw.isEmpty() || cooked.isEmpty() || ItemStack.isSameItem(raw,cooked)
                || !fire(level,pos) || !level.isPositionEntityTicking(pos)
                || !DemonFixtures.hearthBurning(level.getBlockState(pos))) return;
        IslandJourney.served(level,pos);
    }

    static @Nullable BlockPos find(ServerLevel level,JourneyRoute route) {
        var fire = route.hearth();
        if (isHearth(level,fire)) return fire;
        // A displaced or already explored site may have a player-built stove.
        for (var pos : BlockPos.withinManhattan(route.camp(),8,3,8)) {
            if (alternate(route,pos) && isHearth(level,pos)) return pos.immutable();
        }
        return null;
    }

    private static boolean isHearth(ServerLevel level,BlockPos pos) {
        return level.isPositionEntityTicking(pos) && NpcLoadedChunks.ready(level,new AABB(pos))
                && level.getBlockState(pos).is(DemonBlocks.get("camp_stone_hearth"));
    }

    /** Exact feet only. The director keeps both original roadside marks if either fire seat fails. */
    record FireSeats(BlockPos guide, BlockPos eris) {
        boolean intact(ServerLevel level, @Nullable Mob man, @Nullable Mob girl) {
            // The space between a seated actor and the fire is no longer a placement constraint.
            return fireSeat(level, guide, man, true) && fireSeat(level, eris, girl, true);
        }
    }

    static @Nullable FireSeats fireSeats(ServerLevel level, JourneyRoute route, @Nullable BlockPos stove,
                                          @Nullable Mob guide, @Nullable Mob eris) {
        return fireSeats(level, route, stove, guide, eris, false);
    }

    /** Reserve both physically intact marks even while a living visitor occupies one. */
    static @Nullable FireSeats fireSeats(ServerLevel level, JourneyRoute route, @Nullable BlockPos stove,
                                         @Nullable Mob guide, @Nullable Mob eris, boolean reserve) {
        if (!level.getServer().isSameThread() || stove == null || !level.isInWorldBounds(stove)
                || !level.isInWorldBounds(route.camp()) || !alternate(route, stove)) return null;
        if (guide != null || eris != null) {
            if (guide == null || eris == null || guide == eris || guide.level() != level || eris.level() != level
                    || !guide.isAlive() || !eris.isAlive()) return null;
        }
        double dx = (double) stove.getX() - route.camp().getX();
        double dz = (double) stove.getZ() - route.camp().getZ();
        double length = Math.hypot(dx, dz);
        if (length == 0 || !level.isPositionEntityTicking(route.camp()) || !isHearth(level, stove)) return null;
        double x = dx / length, z = dz / length;
        // Facing the stove, left is (z,-x). Round only the final displacement, in block space.
        BlockPos left = stove.offset((int) Math.round(-x + 2*z), 0, (int) Math.round(-z - 2*x));
        BlockPos right = stove.offset((int) Math.round(-x - 2*z), 0, (int) Math.round(-z + 2*x));
        if (!fireSeat(level, left, guide, reserve) || !fireSeat(level, right, eris, reserve)
                || !clearToStove(level, left, stove) || !clearToStove(level, right, stove)) return null;
        return new FireSeats(left.immutable(), right.immutable());
    }

    private static boolean fireSeat(ServerLevel level, BlockPos at, @Nullable Mob actor, boolean reserve) {
        // JourneyParty.safe checks the full collision halo before any block reads and excludes
        // only this mover. The standing guide's crown can extend into a third block.
        var border = level.getWorldBorder();
        if (!level.isInWorldBounds(at.below()) || !level.isInWorldBounds(at.above(2))
                || at.getX() < border.getMinX() || at.getX()+1 > border.getMaxX()
                || at.getZ() < border.getMinZ() || at.getZ()+1 > border.getMaxZ()
                || (!JourneyParty.safe(level, actor, at)
                    && !(reserve && JourneyParty.occupiedSeat(level, actor, at)))) return false;
        BlockPos floor = at.below();
        return level.getBlockState(floor).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, floor)
                && level.getBlockState(at.above(2)).isAir();
    }

    private static boolean clearToStove(ServerLevel level, BlockPos at, BlockPos stove) {
        // Each offset spans at most two cells per axis. Check the intervening sight line
        // from both sides of a diagonal without tracing into any unverified chunk.
        int dx = stove.getX() - at.getX(), dz = stove.getZ() - at.getZ();
        for (int i = 1; i <= 2; i++) {
            BlockPos between = at.offset((int) Math.round(dx * i / 3.0), 0, (int) Math.round(dz * i / 3.0));
            if (between.equals(at) || between.equals(stove)) continue;
            if (!level.isPositionEntityTicking(between)
                    || !level.getBlockState(between).isAir() || !level.getBlockState(between.above()).isAir())
                return false;
        }
        return true;
    }

    static boolean roasting(ServerLevel level, BlockPos at) {
        return isHearth(level,at) && DemonFixtures.hearthBurning(level.getBlockState(at))
                && level.getBlockEntity(at) instanceof CampHearthEntity hearth && !hearth.isRemoved()
                && hearth.hasRawMeat();
    }

    public static boolean raw(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(Tags.Items.FOODS_RAW_MEAT)
                || stack.is(DemonSupplies.get("raw_tortoise_meat"))
                || stack.is(DemonSupplies.get("raw_coyote_meat")));
    }

    static boolean carrying(ServerPlayer p) {
        var inventory = p.getInventory();
        for (int slot=0;slot<inventory.getContainerSize();slot++)
            if (raw(inventory.getItem(slot))) return true;
        return false;
    }

    static JourneyProgress share(ServerPlayer p,JourneyProgress checkpoint) throws IOException {
        if (!checkpoint.belongsTo(p) || !checkpoint.canClaimMeat() || !p.isAlive() || p.isSpectator()
                || p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()
                || p.isUsingItem() || carrying(p)) return checkpoint;
        var stack = new ItemStack(DemonSupplies.get("raw_tortoise_meat"));
        var bag = p.getInventory();
        int slot = MigurdGifts.room(bag,stack);
        if (slot<0) return checkpoint;
        var after = checkpoint.claimMeat(p);
        bag.items.set(slot,stack);
        bag.setChanged();
        p.inventoryMenu.broadcastChanges();
        return after;
    }
}
