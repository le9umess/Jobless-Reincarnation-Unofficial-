package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.roa.RoaActor;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch;

/**
 * PlayerPatch.attack temporarily clears onGround, maximises the attack ticker and
 * may exchange hands around Player.attack. Only a real collision inside the same
 * server pre-tick can use the stance and cooldown observed before that wrapper.
 */
final class PracticeContact {
    private static final Map<ServerPlayer, PracticeContact> FRAMES = new IdentityHashMap<>();

    private final EntityTickEvent.Pre tick;
    private final Lesson lesson;
    private final ServerPlayerPatch patch;
    private final ServerGamePacketListenerImpl connection;
    private final ItemStack main;
    private boolean hit;

    private PracticeContact(Lesson lesson, EntityTickEvent.Pre tick, ServerPlayerPatch patch) {
        this.lesson = lesson;
        this.tick = tick;
        this.patch = patch;
        connection = lesson.player.connection;
        main = lesson.player.getMainHandItem();
    }

    static void begin(Lesson lesson, EntityTickEvent.Pre tick) {
        var p = lesson.player;
        forget(p);
        if (!lesson.woodenSword() || !p.onGround() || !(p.getAttackStrengthScale(.5F) >= 1)
                || p.isFallFlying() || p.getAbilities().flying || p.isUsingItem()) return;
        var patch = EpicFightCapabilities.getEntityPatch(p, ServerPlayerPatch.class);
        if (patch != null && patch.isEpicFightMode() && patch.getEpicFightDamageSource() == null)
            FRAMES.put(p, new PracticeContact(lesson, tick, patch));
    }

    /** False means the ordinary event must keep its original synchronous checks. */
    static boolean defer(Lesson lesson, RoaActor actor) {
        var p = lesson.player;
        var patch = EpicFightCapabilities.getEntityPatch(p, ServerPlayerPatch.class);
        var source = patch == null ? null : patch.getEpicFightDamageSource();
        if (source == null) return false;
        var frame = FRAMES.get(p);
        if (frame != null && frame.lesson == lesson && frame.patch == patch && actor == lesson.eris
                && source.getEntity() == p && source.getDirectEntity() == p && source.is(DamageTypes.PLAYER_ATTACK)
                && source.getAnimation() != null && source.getUsedItem() == frame.main
                && p.getMainHandItem() == frame.main && supported(p)) {
            frame.hit = true;
        } else {
            // Cancellation skips the normal reset at the end of Player.attack.
            p.resetAttackStrengthTicker();
        }
        return true;
    }

    private static boolean supported(ServerPlayer player) {
        var body = player.getBoundingBox();
        var feet = new AABB(body.minX, body.minY - 1.0E-5, body.minZ, body.maxX, body.minY, body.maxZ);
        var level = player.serverLevel();
        return NpcLoadedChunks.ready(level, feet) && level.getBlockCollisions(player, feet).iterator().hasNext();
    }

    static void finish(ServerPlayer p, EntityTickEvent.Pre tick) {
        var frame = FRAMES.remove(p);
        if (frame == null || !frame.hit) return;
        try {
            if (tick == frame.tick && !tick.isCanceled() && RoaLessons.current(frame.lesson)
                    && p.connection == frame.connection && p.getMainHandItem() == frame.main
                    && p.onGround() && !p.isUsingItem() && !p.isFallFlying() && !p.getAbilities().flying
                    && frame.patch.isEpicFightMode() && frame.patch.getEpicFightDamageSource() == null
                    && supported(p)) {
                // Reuse the live stage, identity, range, sight, lane and per-hit checks.
                frame.lesson.contact(frame.lesson.eris);
            }
        } finally {
            reset(p);
        }
    }

    static void forget(ServerPlayer p) {
        var frame = FRAMES.remove(p);
        if (frame != null && frame.hit) reset(p);
    }

    private static void reset(ServerPlayer p) {
        // A successful lesson contact already reset it. Also cover refused EF
        // contacts, or the temporary MAX_VALUE can overflow on the next tick.
        if (p.getAttackStrengthScale(.5F) >= 1) p.resetAttackStrengthTicker();
    }
}
