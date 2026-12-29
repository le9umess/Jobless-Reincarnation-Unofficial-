package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** The committed world phase is the sole retirement receipt. No personal chapter is inferred here. */
public final class VoyageEstate {
    private VoyageEstate() {}

    static boolean departed(ServerLevel level) {
        return level.dimension() == Level.OVERWORLD && DemonWorlds.phase(level) == DemonWorlds.Phase.OPEN;
    }

    static boolean pendingStaff(RoaProgress history, RoaStudy study) {
        return history.tutor() && history.visited() && history.ride().isEmpty()
                && study.checkpoint() == RoaStudy.Checkpoint.BIRTHDAY && !study.claimed() && study.usable(history);
    }

    /** A world entry alone cannot hide a gift still pending in this player's own save. */
    public static boolean needsStaff(ServerPlayer player) {
        if (!pendingStaff(RoaStory.read(player), RoaStudy.read(player))) return false;
        var era = RoaEra.read(player.serverLevel().getServer());
        return era != null && era.later();
    }

    /** Offer even with a full bag. The personal question itself need not be closed. */
    public static boolean canCollect(ServerPlayer p) {
        var level = p.serverLevel();
        return level.getServer().isSameThread() && departed(level)
                && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && needsStaff(p) && VoyageService.atCampReady(p);
    }

    /** Recheck the original entitlement at selection time. FULL is handled but consumes nothing. */
    public static boolean collect(ServerPlayer p) {
        if (!canCollect(p)) return false;
        var result = Birthday.give(p, () -> RoaEra.recordStaff(p));
        if (result == Birthday.Delivery.GIVEN) StoryAdvancements.onAquaHeartia(p);
        String key = switch (result) {
            case GIVEN -> "staff_received";
            case FULL -> "staff_full";
            case UNAVAILABLE -> "staff_unavailable";
        };
        p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.voyage." + key));
        return result != Birthday.Delivery.UNAVAILABLE;
    }

    /** Called on the server thread after durable readback. Repeating this operation is harmless. */
    public static void opened(ServerLevel overworld) {
        if (!overworld.getServer().isSameThread() || !departed(overworld)) return;
        RoaEstate.stopLeading(overworld);
        RoaEvent.cancel(overworld);
        RoaLessons.interruptWorld(overworld);
        reconcile(overworld);
        // Only a pending boarding lease can survive a normal vote. Handle restored old rides too.
        for (var player : overworld.players()) {
            if (player.isFakePlayer() || !player.isAlive() || player.isRemoved()) continue;
            RoaTravel.closeEscort(player, RoaStory.read(player));
        }
    }

    /** Both estate prototypes are transient. Also handle delayed tracking without loading a chunk. */
    static void reconcile(ServerLevel level) {
        if (!departed(level)) return;
        retire(level, level.getEntity(RoaEstate.id(level, true)));
        retire(level, level.getEntity(RoaEstate.id(level, false)));
        retire(level, level.getEntity(BoreasHost.id(level, true)));
        retire(level, level.getEntity(BoreasHost.id(level, false)));
    }

    static boolean resident(ServerLevel level, @Nullable Entity entity) {
        if (entity == null || entity.level() != level || !entity.isAlive()
                || entity.isVehicle() || entity.isPassenger()) return false;
        if (entity instanceof RoaActor actor) {
            return !actor.inCoach() && actor.getType() == (actor.isEris() ? ModContent.ROA_ERIS : ModContent.ROA_GHISLAINE).get()
                    && actor.getUUID().equals(RoaEstate.id(level, actor.isEris()));
        }
        return entity instanceof BoreasHost host
                && host.getType() == (host.philip() ? ModContent.PHILIP_BOREAS : ModContent.SAUROS_BOREAS).get()
                && host.getUUID().equals(BoreasHost.id(level, host.philip()));
    }

    private static void retire(ServerLevel level, @Nullable Entity entity) {
        if (entity != null && resident(level, entity)) entity.discard();
    }
}
