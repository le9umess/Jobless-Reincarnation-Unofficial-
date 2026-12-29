package dev.joblessreincarnation.roa.farewell;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.encounter.PaulDuel.Bout;
import dev.joblessreincarnation.encounter.PaulDuel.Move;
import dev.joblessreincarnation.encounter.PaulDuel.Stage;
import dev.joblessreincarnation.encounter.PaulDuelArena;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.music.MusicRegions;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Short story variant of Paul's private encounter, without a score goal or a real loss of health.
 * The only live reference is the corresponding Bout. Normal duel cleanup cancels the continuation
 * on unload, interruption or logout. The journey records progress only after a completed fade.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class PaulFarewell {
    private static final String KEY = "roa.jobless_reincarnation.farewell.";
    private static final int APPROACH_TIMEOUT = 600, STUCK_TICKS = 80, EXCHANGE = 180, FADE = 28;
    public static final String KNOCKOUT_KEY = KEY + "knockout";
    public static final int BLACKOUT_TICKS = FADE + 15;
    public enum Step { WAIT, SPAR, FADE, ABORT, DEPART }

    private Runnable onKnockout;
    // A parry writes Bout.stageUntil. The story clock must be independent of that animation timer.
    private long deadline, closingAt, lastProgress, nextHint;
    private double closest = Double.POSITIVE_INFINITY;
    private boolean followed, reacted;

    private PaulFarewell(Runnable onKnockout) {
        this.onKnockout = Objects.requireNonNull(onKnockout);
    }

    /** Only called by the already validated, explicitly confirmed Roa invitation, never by an ordinary duel. */
    public static boolean start(ServerPlayer player, FamilyResidentEntity paul, Runnable onKnockout) {
        if (paul.member() != FamilyResidentEntity.Member.PAUL || player.isFakePlayer()
                || !player.hasData(ModAttachments.PAUL_DUEL_PROGRESS)
                || !player.getData(ModAttachments.PAUL_DUEL_PROGRESS).won()
                || !NpcDialogues.validSpeaker(player, paul) || player.isUsingItem()
                || player.containerMenu != player.inventoryMenu || GraduationStormCasting.active(player)) return false;
        var invited = NpcDialogues.invitee(paul, NpcDialogues.Invitation.PAUL_DUEL);
        if (invited != null && invited != player) return false;
        return PaulDuel.beginFarewell(player, paul, new PaulFarewell(onKnockout));
    }

    public static boolean active(ServerPlayer player) {
        var b = PaulDuel.forPlayer(player);
        return b != null && b.farewell();
    }

    /** Only the private exchange, never the approach, blackout, or an ordinary scored duel. */
    public static boolean fighting(ServerPlayer player) {
        var level = player.serverLevel();
        if (!level.getServer().isSameThread()) return false;
        var b = PaulDuel.forPlayer(player);
        return b != null && b.farewell() && b.active() && b.level == level
                && player.isAlive() && !player.isRemoved() && !player.isFakePlayer() && !player.isSpectator()
                && !player.isChangingDimension() && player.connection != null && player.connection.player == player
                && !player.hasDisconnected() && player.connection.isAcceptingMessages()
                && level.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && level.getEntity(player.getUUID()) == player && b.paul.isAlive() && !b.paul.isRemoved()
                && level.getEntity(b.paul.getUUID()) == b.paul && b.paul.duelOwner(player);
    }

    private static void say(Bout b, String key, Object... args) {
        NpcDialogues.narrate(b.player, b.paul, List.of(Component.translatable(KEY + key, args)));
    }

    /** Ground-changing construction and persistent storms must not outlive this practice. */
    public boolean allowCast(Bout b) {
        var selected = SpellCatalog.active(b.player);
        if (selected == null) selected = SpellCatalog.selected(b.player);
        if (selected != SpellCatalog.EARTH_WALL && selected != SpellCatalog.CUMULONIMBUS) return true;
        if (b.lastTime >= nextHint) {
            say(b, "terrain");
            nextHint = b.lastTime + 80;
        }
        return false;
    }

    public void onMire(Bout b) {
        if (!reacted && closingAt == 0) {
            reacted = true;
            NpcDialogues.narrate(b.player, b.paul,
                    List.of(Component.translatable("dialogue.jobless_reincarnation.roa_farewell.paul.react_magic")));
        }
    }

    public Step advance(Bout b, long now) {
        if (b.stage == Stage.APPROACH) return approach(b, now);
        if (b.stage == Stage.INTERMISSION) return now >= b.stageUntil ? Step.DEPART : Step.WAIT;
        if (now >= deadline) return Step.ABORT;

        if (!b.arena.contains(b.player.position())) {
            // Leaving is still a way to decline. A cutscene must not pull a player back from another activity.
            if (b.outside < 0) b.outside = now;
            long left = PaulDuel.LEAVE_GRACE - (now - b.outside);
            if (left <= 0 || !b.arena.near(b.player.position(), b.arena.radius() + 8, 6)) return Step.ABORT;
            if (left % 20 == 0) b.player.displayClientMessage(
                    Component.translatable("duel.jobless_reincarnation.paul.outside", (int) (left / 20)), true);
            b.paul.getNavigation().stop();
            return Step.WAIT;
        }
        if (b.outside >= 0) {
            b.phaseStarted += now - b.outside;
            b.outside = -1;
            closingAt = 0;
        }
        if (!b.arena.contains(b.paul.position())) return Step.ABORT;
        if (now - b.phaseStarted < EXCHANGE) return Step.SPAR;

        // Timing, not health or a fabricated damage source, settles the story. Even a blocked
        // opening or a high-power counter must never enter the normal sparring victory branch.
        double gap = b.paul.distanceToSqr(b.player);
        if (closingAt == 0) {
            if (gap > 3.8 * 3.8 || !b.paul.hasLineOfSight(b.player)) {
                PaulDuel.closeDistance(b);
                return Step.WAIT;
            }
            boolean rush = gap > 4;
            closingAt = now + (rush ? 20 : 9);
            PaulDuel.play(b, rush ? Move.CHARGE : Move.FAST);
        }
        if (now < closingAt) return Step.SPAR;
        if (gap > 2.5 * 2.5 || !b.paul.hasLineOfSight(b.player)) {
            closingAt = 0;
            PaulDuel.closeDistance(b);
            return Step.WAIT;
        }
        b.stage = Stage.INTERMISSION;
        b.stageUntil = now + FADE;
        b.paul.setDuelUser(null, false);
        b.paul.getNavigation().stop();
        SpellCasting.cancel(b.player);
        b.player.playNotifySound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.PLAYERS, .55F, .85F);
        b.player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, BLACKOUT_TICKS, 0, false, false, false));
        say(b, "knockout");
        MusicRegions.battleChanged(b.player);
        return Step.FADE;
    }

    private Step approach(Bout b, long now) {
        if (now >= b.stageUntil || !b.arena.near(b.player.position(), PaulDuelArena.APPROACH_RANGE, 6))
            return Step.ABORT;
        double distance = b.paul.distanceToSqr(b.arena.centre());
        long elapsed = now - (b.stageUntil - APPROACH_TIMEOUT);
        if (distance < 4 && b.arena.contains(b.player.position())) {
            b.stage = Stage.ACTIVE;
            b.phaseStarted = now;
            deadline = now + EXCHANGE + 2 * PaulDuel.LEAVE_GRACE;
            b.paul.setDuelUser(b.player.getUUID(), true);
            PaulDuel.play(b, Move.FAST);
            say(b, "surprise");
            MusicRegions.battleChanged(b.player);
        } else {
            if (!followed && elapsed >= 20) {
                followed = true;
                say(b, "follow");
            }
            if (distance + .25 < closest) {
                closest = distance;
                lastProgress = now;
            }
            if (distance >= 4 && now - lastProgress >= STUCK_TICKS) {
                if (!rejoin(b)) return Step.ABORT;
                lastProgress = now;
            } else if (distance >= 4 && now % 20 == 0) {
                b.paul.getNavigation().moveTo(b.arena.route(b.paul), 1.0);
            }
        }
        return Step.WAIT;
    }

    /** Re-check the loaded clearing. Never replace blocks or move a player to rescue navigation. */
    private static boolean rejoin(Bout b) {
        BlockPos centre = BlockPos.containing(b.arena.centre());
        if (!PaulDuelArena.clear(b.level, centre, b.arena.radius())) return false;
        for (var pos : BlockPos.betweenClosed(centre.offset(-1, 0, -1), centre.offset(1, 0, 1))) {
            Vec3 at = Vec3.atBottomCenterOf(pos);
            var box = b.paul.getBoundingBox().move(at.subtract(b.paul.position()));
            if (!b.level.noCollision(b.paul, box) || !b.level.getEntities(b.paul, box, Entity::isAlive).isEmpty())
                continue;
            b.paul.getNavigation().stop();
            b.paul.moveTo(at);
            b.paul.setDeltaMovement(Vec3.ZERO);
            say(b, "rejoin", pos.getX(), pos.getY(), pos.getZ());
            return true;
        }
        return false;
    }

    public void depart() {
        Runnable callback = onKnockout;
        onKnockout = null;
        if (callback != null) callback.run();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void restrictMelee(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var b = PaulDuel.forPlayer(p);
        if (b != null && b.farewell() && (!b.active() || event.getTarget() != b.paul)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer p && active(p)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void useBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer p && active(p)) {
            // A ground point is a legal Mire target. Do not consume the staff click along with the block.
            event.setUseBlock(net.neoforged.neoforge.common.util.TriState.FALSE);
            if (!event.getItemStack().is(ModContent.TRAINING_STAFF.get())) event.setCanceled(true);
        }
    }
}
