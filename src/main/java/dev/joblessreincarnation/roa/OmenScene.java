package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

/** The witnessed interruption. No spell release, weather mutation, spell grant, item loan or public sky packet. */
final class OmenScene extends RoaEvent {
    private SceneSite field = SceneSite.NORTH;
    private boolean raising, borrowed, sky;
    private long lookSince = -1;
    private int sightTicks;

    OmenScene(ServerPlayer owner, BlockPos city, RoaActor eris, RoaActor guide) {
        super(owner, city, eris, guide);
    }

    boolean raising() { return raising; }

    private boolean ready() {
        var study = RoaStudy.read(player);
        return live() && RoaEra.after(world.getServer()) && study.claimed()
                && study.checkpoint() == RoaStudy.Checkpoint.BIRTHDAY;
    }

    @Override void open(RoaActor speaker) {
        if (!ready()) { end(true); return; }
        List<Component> intro = speaker == eris ? List.of(say("omen.start.eris"), msg("omen.lift"))
                : List.of(msg("omen.lift"));
        dialogue(speaker, intro, option("event.next", () -> go(field, this::offer)), leave());
    }

    private boolean outdoors() {
        return field.near(city, player.position(), 6) && world.canSeeSky(player.blockPosition().above());
    }

    private void offer() {
        if (!ready()) { end(true); return; }
        if (!outdoors()) {
            if (field == SceneSite.SOUTH) { blockedBy(msg("omen.sheltered")); return; }
            notice(msg("omen.sheltered"));
            field = SceneSite.SOUTH;
            go(field, this::offer);
            return;
        }
        if (player.getMainHandItem().is(ModContent.AQUA_HEARTIA.get())) {
            dialogue(guide, List.of(say("omen.start.ghislaine")),
                    option("omen.start.choice_raise", () -> chant(false)), leave());
        } else {
            dialogue(guide, List.of(say("omen.start.ghislaine"), say("omen.borrow_staff")),
                    option("omen.borrow_staff.choice", () -> chant(true)), leave());
        }
    }

    private void chant(boolean loan) {
        if (!ready() || !outdoors() || player.isUsingItem()) { end(true); return; }
        if (!loan && !player.getMainHandItem().is(ModContent.AQUA_HEARTIA.get())) { offer(); return; }
        borrowed = loan;
        raising = true;
        SpellCasting.cancel(player);
        player.swing(InteractionHand.MAIN_HAND);
        if (!OmenGesture.start(player, loan)) { end(true); return; }
        NpcDialogues.travelNotice(player, player.getDisplayName(),
                msg(Birthday.graduated(player) ? "omen.chant.graduated" : "omen.chant.compatible"));
        waitFor(OmenGesture.DURATION_TICKS, this::interrupt);
    }

    private void interrupt() {
        if (!ready() || !outdoors() || !stillHolding()) { end(true); return; }
        OmenGesture.stop(player);
        raising = false;
        lookSince = world.getGameTime();
        player.displayClientMessage(msg("omen.look_up"), true);
    }

    private boolean stillHolding() {
        return !player.isUsingItem() && (borrowed || player.getMainHandItem().is(ModContent.AQUA_HEARTIA.get()));
    }

    @Override void perform(long now) {
        if (!raising && lookSince < 0) return;
        if (!ready() || !outdoors() || raising && !stillHolding()) { end(true); return; }
        if (raising) {
            if (now % 4 == 0) {
                var at = player.getEyePosition().add(player.getLookAngle().scale(.9));
                world.sendParticles(player, ParticleTypes.GLOW, true, at.x, at.y, at.z, 2, .13, .15, .13, .005);
            }
            return;
        }
        long age = now - lookSince;
        if (!sky) {
            if (age > 600) { end(true); return; }
            if (age % 35 == 0) player.displayClientMessage(msg("omen.look_up"), true);
            sightTicks = player.getXRot() <= -25 ? sightTicks + 1 : 0;
            if (sightTicks < 6) return;
            if (!TurningPointOmen.start(player)) { end(true); return; }
            sky = true;
            lookSince = now;
            notice(msg("omen.sky_changed"));
        } else if (age == 100) {
            NpcDialogues.narrate(player, eris, List.of(say("omen.eris_shock")));
        } else if (age >= 225) {
            lookSince = -1;
            if (!NpcDialogues.validSpeaker(player, guide)) {
                go(field, this::report);
            } else report();
        }
    }

    private void report() {
        if (!ready() || !outdoors() || !sky || !NpcDialogues.validSpeaker(player, guide)) { end(true); return; }
        dialogue(guide, List.of(msg("omen.ghislaine_eye"), say("omen.ghislaine_warn")),
                option("omen.choice_end", this::finish), leave());
    }

    private void finish() {
        if (!ready() || !outdoors() || !sky) { end(true); return; }
        var before = RoaStudy.read(player);
        var done = before.omen();
        if (before == done) { end(true); return; }
        player.setData(ModAttachments.ROA_STUDY, done);
        StoryAdvancements.onOmen(player);
        boolean follow = dev.joblessreincarnation.worldgen.demon.DemonWorlds.portalSealed(world);
        if (!follow) LegacyOmenNotice.finish(player, eris.getName());
        end(false);
        if (follow) TurningPointScene.afterOmen(player, field);
    }

    @Override void release() {
        if (raising) OmenGesture.stop(player);
        if (sky) TurningPointOmen.stop(player);
        raising = sky = false;
        lookSince = -1;
    }
}
