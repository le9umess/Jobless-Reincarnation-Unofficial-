package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.compat.epic.EpicCastController;
import dev.joblessreincarnation.magic.EarthWallDismantling;
import dev.joblessreincarnation.magic.FieldStorm;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import yesman.epicfight.api.event.EpicFightEventHooks;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

/** Supplemental checks for the initiator before reserving the scene.
 * The caller owns connection, travel, dialogue, world and site validation. */
public final class TurningPointGuard {
    public static boolean ready(ServerPlayer p) {
        if (!p.serverLevel().getServer().isSameThread()) return false;
        if (GraduationStormCasting.active(p) || FieldStorm.active(p)
                || EarthWallDismantling.active(p) || EpicCastController.hasActiveVisual(p)
                || p.hasData(ModAttachments.CASTING) && p.getData(ModAttachments.CASTING).activeSpell() != null
                || p.hasData(ModAttachments.LIGHT_BLADE_SESSION) && p.getData(ModAttachments.LIGHT_BLADE_SESSION).current() != null
                || p.hasData(ModAttachments.SCHOOL_COMBAT) && !p.getData(ModAttachments.SCHOOL_COMBAT).recovered(p))
            return false;

        var world = p.serverLevel();
        if (RoaEvent.reserved(world) || RoaEstate.leading(world) || CampCompanion.occupied(p)) return false;
        var eris = RoaEstate.actor(world, true);
        var guide = RoaEstate.actor(world, false);
        if (eris != null && RoaLessons.busy(eris) || guide != null && RoaLessons.busy(guide)) return false;

        var patch = EpicFightCapabilities.getServerPlayerPatch(p);
        return patch == null || !patch.isHoldingAny() && !patch.isStunned() && !patch.getEntityState().inaction();
    }

    private static boolean guarded(Entity actor) {
        return actor instanceof ServerPlayer p && TurningPointScene.busy(p);
    }

    /** Register once from the common mod constructor, before the regular interaction listeners.
     * No client type in this class, including lambda signatures. */
    public static void install() {
        var bus = NeoForge.EVENT_BUS;
        var first = EventPriority.HIGHEST;
        bus.addListener(first, (PlayerInteractEvent.EntityInteractSpecific e) -> intercept(e, guarded(e.getEntity())));
        bus.addListener(first, (PlayerInteractEvent.EntityInteract e) -> intercept(e, guarded(e.getEntity())));
        bus.addListener(first, (PlayerInteractEvent.RightClickBlock e) -> intercept(e, guarded(e.getEntity())));
        bus.addListener(first, (PlayerInteractEvent.RightClickItem e) -> intercept(e, guarded(e.getEntity())));
        bus.addListener(first, (PlayerInteractEvent.LeftClickBlock e) -> intercept(e, guarded(e.getEntity())));
        bus.addListener(first, (BlockEvent.BreakEvent e) -> { if (guarded(e.getPlayer())) e.setCanceled(true); });
        bus.addListener(first, (LivingEntityUseItemEvent.Start e) -> { if (guarded(e.getEntity())) e.setCanceled(true); });
        bus.addListener(first, (AttackEntityEvent e) -> { if (guarded(e.getEntity())) e.setCanceled(true); });
        // Block a late direct strike. Do not protect the viewer from incoming damage
        // or suppress independent projectiles already in flight.
        bus.addListener(first, (LivingIncomingDamageEvent e) -> {
            if (guarded(e.getSource().getDirectEntity())) e.setCanceled(true);
        });
        EpicFightEventHooks.Player.CAST_SKILL.registerEvent(e -> {
            if (guarded(e.getPlayerPatch().getOriginal())) e.cancel();
        });
        EpicFightEventHooks.Player.COMBO_ATTACK.registerEvent(e -> {
            if (guarded(e.getPlayerPatch().getOriginal())) e.cancel();
        });
    }

    // Never cancel an abort packet: the client must be able to release an earlier mining action.
    static void intercept(PlayerInteractEvent event, boolean blocked) {
        if (!blocked) return;
        if (event instanceof PlayerInteractEvent.LeftClickBlock e) {
            if (e.getAction() != PlayerInteractEvent.LeftClickBlock.Action.ABORT) e.setCanceled(true);
        } else if (event instanceof PlayerInteractEvent.EntityInteractSpecific e) {
            e.setCancellationResult(InteractionResult.FAIL);
            e.setCanceled(true);
        } else if (event instanceof PlayerInteractEvent.EntityInteract e) {
            e.setCancellationResult(InteractionResult.FAIL);
            e.setCanceled(true);
        } else if (event instanceof PlayerInteractEvent.RightClickBlock e) {
            e.setCancellationResult(InteractionResult.FAIL);
            e.setCanceled(true);
        } else if (event instanceof PlayerInteractEvent.RightClickItem e) {
            e.setCancellationResult(InteractionResult.FAIL);
            e.setCanceled(true);
        }
    }

    private TurningPointGuard() {}
}
