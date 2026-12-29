package dev.joblessreincarnation.worldgen.demon.boundary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.CraterReserve;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BedBlock;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Server-authoritative edits only. Opening a door or chest does not constitute a placement. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class CraterRules {
    private CraterRules() {}
    static final String BLOCKED = "message.jobless_reincarnation.crater.no_modify";
    static final String WARNING = "message.jobless_reincarnation.crater.creative_warn";
    static final String SEEN = JoblessReincarnation.MOD_ID + ":crater_build_notice";
    private static final int INTERVAL = 60;
    private static final Map<ServerPlayer,Integer> LAST = new WeakHashMap<>();

    private static boolean affected(ServerPlayer p, BlockPos at) {
        var level = p.serverLevel();
        return level.getServer().isSameThread() && !p.isFakePlayer() && !p.isRemoved()
                && CraterReserve.protectedAt(level,at.getX(),at.getZ());
    }

    /** A denial is independent of the message cooldown. Call with the actual cell to be changed. */
    public static boolean denied(ServerPlayer player, BlockPos at) {
        if (!player.gameMode.getGameModeForPlayer().isSurvival() || !affected(player,at)) return false;
        int now = player.serverLevel().getServer().getTickCount();
        if (notice(player,now)) player.sendSystemMessage(Component.translatable(BLOCKED));
        return true;
    }

    static boolean notice(ServerPlayer p,int now) {
        var previous = LAST.get(p);
        if (previous != null && now-previous < INTERVAL) return false;
        LAST.put(p,now);
        return true;
    }

    /** A successful creative placement warns once per player/world, including after respawn. */
    public static void placed(ServerPlayer player, BlockPos at) {
        if (!player.isCreative() || !affected(player,at)) return;
        var world = DemonWorlds.identity(player.serverLevel()).orElse(null);
        if (world == null) return;
        var data = player.getPersistentData();
        var keep = data.getCompound(Player.PERSISTED_NBT_TAG);
        if (keep.hasUUID(SEEN) && world.equals(keep.getUUID(SEEN))) return;
        keep.putUUID(SEEN,world);
        data.put(Player.PERSISTED_NBT_TAG,keep);
        player.sendSystemMessage(Component.translatable(WARNING));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void breaking(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer p) || event.getLevel()!=p.serverLevel()) return;
        if (denied(p,event.getPos())) {
            event.setCanceled(true);
            return;
        }
        // Door halves have the same column. Bed halves can straddle the line and breaking
        // one automatically removes the other, without a second player break event.
        var state = event.getState();
        if (!(state.getBlock() instanceof BedBlock)) return;
        var partner = event.getPos().relative(BedBlock.getConnectedDirection(state));
        var chunk = p.serverLevel().getChunkSource().getChunkNow(partner.getX()>>4,partner.getZ()>>4);
        if (chunk == null) return;
        var other = chunk.getBlockState(partner);
        if (other.is(state.getBlock()) && other.getValue(BedBlock.PART)!=state.getValue(BedBlock.PART)
                && other.getValue(BedBlock.FACING)==state.getValue(BedBlock.FACING)
                && denied(p,partner)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placement(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || event.getLevel()!=p.serverLevel()) return;
        // NeoForge posts one event for the transaction. The first cell alone misses a bed head,
        // the upper half of a door, and our six-cell wall. Cancel the whole set before payment.
        if (anyCell(event,at -> denied(p,at))) {
            event.setCanceled(true);
        } else if (p.isCreative()) {
            anyCell(event,at -> {
                if (!affected(p,at)) return false;
                placed(p,at);
                return true;
            });
        }
    }

    static boolean anyCell(BlockEvent.EntityPlaceEvent event,Predicate<BlockPos> test) {
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snapshot : multi.getReplacedBlockSnapshots()) {
                if (snapshot.getLevel()==event.getLevel() && test.test(snapshot.getPos())) return true;
            }
            return false;
        }
        return test.test(event.getBlockSnapshot().getPos());
    }
}
