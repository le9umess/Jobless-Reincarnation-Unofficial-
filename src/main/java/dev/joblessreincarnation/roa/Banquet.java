package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/** 025. Two dances in the existing hall. Only the end of the last dance is a personal checkpoint. */
final class Banquet extends RoaEvent {
    private boolean introduced, aligning, finale, retry, gentle, startHint;
    private long alignSince;
    private Dance dance;

    Banquet(ServerPlayer owner, BlockPos city, RoaActor eris, RoaActor guide) {
        super(owner, city, eris, guide);
    }

    private boolean current() {
        return live() && !RoaEra.after(world.getServer())
                && RoaStudy.read(player).checkpoint() == RoaStudy.Checkpoint.LEDGER;
    }

    static boolean prepared(ServerPlayer p) {
        return p.getInventory().countItem(ModContent.TRAINING_STAFF.get()) >= 2;
    }

    @Override void open(RoaActor speaker) {
        if (!current()) { end(true); return; }
        if (!prepared(player)) {
            NpcDialogues.say(player, speaker, say("banquet.prepare"));
            end(false);
            return;
        }
        dialogue(speaker, List.of(say("banquet.prepare")), option("event.next", () -> {
            if (!current() || !prepared(player)) { end(true); return; }
            go(SceneSite.COURTYARD, this::welcome);
        }), leave());
    }

    private void blocked() {
        blockedBy(msg("banquet.venue_blocked"));
    }

    private boolean at(SceneSite site) {
        return current() && site.near(city, player.position(), 6) && site.near(city, eris.position(), 6)
                && site.near(city, guide.position(), 7);
    }

    private boolean host(SceneSite site, boolean philip, String line) {
        var elder = BoreasHost.find(world, philip);
        if (!at(site) || elder == null || !site.near(city, elder.position(), 9)) {
            blocked();
            return false;
        }
        elder.getLookControl().setLookAt(player, 30, 20);
        NpcDialogues.narrate(player, elder, List.of(say("banquet." + line)));
        return true;
    }

    private void welcome() {
        if (!at(SceneSite.COURTYARD)) { end(true); return; }
        if (!BoreasHost.meet(world, city, SceneSite.COURTYARD)) { blocked(); return; }
        if (!RoaEra.introduce(world)) { end(true); return; }
        introduced = true;
        if (host(SceneSite.COURTYARD, false, "open.sauros")) waitFor(110, () -> {
            if (host(SceneSite.COURTYARD, true, "open.philip")) go(SceneSite.HALL, this::hall);
        });
    }

    private void hall() {
        if (!at(SceneSite.HALL) || !BoreasHost.meet(world, city, SceneSite.HALL)) { blocked(); return; }
        align(false);
    }

    private void align(boolean restarting) {
        aligning = true;
        retry = restarting;
        alignSince = world.getGameTime();
    }

    private boolean position(RoaActor actor, long age) {
        var here = SceneSite.HALL.mark(city, actor.isEris());
        var target = Vec3.atBottomCenterOf(here);
        if (actor.position().distanceToSqr(target) < .035 && actor.onGround()) {
            actor.getNavigation().stop();
            actor.getLookControl().setLookAt(player, 40, 20);
            return true;
        }
        if (!SceneSite.clear(world, actor, here)) return false;
        if (age >= 100) {
            // Stuck on the approach only. No teleport is a dance step.
            SceneSite.place(actor, here);
        } else if (actor.position().distanceToSqr(target) <= 2.25) {
            Dance.walk(actor, target);
        } else if (age % 10 == 0) actor.getNavigation().moveTo(target.x, target.y, target.z, 1.0);
        return false;
    }

    private void invite() {
        if (!current() || !NpcDialogues.validSpeaker(player, eris)) { end(true); return; }
        String round = finale ? "banquet.dance2." : "banquet.dance1.";
        dialogue(eris, List.of(say(round + "eris")), option(round + "choice", () -> {
            if (!current() || !NpcDialogues.validSpeaker(player, eris)) { end(true); return; }
            dialogue(eris, List.of(say("banquet.steps")), option("event.dance_ready", () -> start(false)),
                    option("banquet.gentle", () -> start(true)), leave());
        }), leave());
    }

    private void start(boolean relaxed) {
        if (!at(SceneSite.HALL)) { end(true); return; }
        gentle = relaxed;
        align(true);
    }

    private void clearStartHint() {
        if (!startHint) return;
        startHint = false;
        if (player.serverLevel() == world && !player.hasDisconnected())
            player.displayClientMessage(Component.empty(), true);
    }

    private void pause() {
        guidance.hide();
        dance = null;
        if (!NpcDialogues.validSpeaker(player, eris)) {
            align(false);
            return;
        }
        dialogue(eris, List.of(say("banquet.miss")), option("event.dance_again", () -> start(false)),
                option("banquet.gentle", () -> start(true)), leave());
    }

    @Override void perform(long now) {
        if (!aligning && dance == null) return;
        if (!at(SceneSite.HALL) || BoreasHost.find(world, true) == null || BoreasHost.find(world, false) == null) {
            end(true);
            return;
        }
        if (aligning) {
            long age = now - alignSince;
            if (age > 400) { blocked(); return; }
            var mark = SceneSite.HALL.destination(city);
            boolean placed = position(guide, age);
            boolean partner = position(eris, age);
            boolean ready = Dance.on(player, mark);
            guidance.dance(mark, true, ready, now);
            if (ready) clearStartHint();
            else if (age % 6 == 0) {
                Dance.light(player, mark);
                player.displayClientMessage(msg("banquet.mark"), true);
                startHint = true;
            }
            if (!placed || !partner || !ready || !NpcDialogues.validSpeaker(player, eris)) return;
            aligning = false;
            if (retry) dance = new Dance(finale, gentle);
            else invite();
            return;
        }
        switch (dance.tick(player, eris, city, now, guidance)) {
            case PLAY -> { }
            case RETRY -> pause();
            case BLOCKED -> blocked();
            case COMPLETE -> complete();
        }
    }

    private void complete() {
        if (!at(SceneSite.HALL) || dance == null || !dance.finished()) { end(true); return; }
        var completed = dance;
        dance = null;
        if (!finale) {
            notice(msg("banquet.dance1.done"));
            finale = true;
            waitFor(75, () -> {
                if (host(SceneSite.HALL, true, "interlude.philip")) waitFor(185, () -> align(false));
            });
            return;
        }
        var previous = RoaStudy.read(player);
        var next = completed.receipt(previous);
        if (next == previous) { end(true); return; }
        if (!host(SceneSite.HALL, false, "cheer.sauros")) return;
        player.setData(ModAttachments.ROA_STUDY, next);
        notice(msg("banquet.dance2.done"));
        NpcDialogues.narrate(player, guide, List.of(msg("banquet.wands.prompt")));
        end(false);
    }

    @Override void release() {
        clearStartHint();
        if (dance != null && player.serverLevel() == world) dance.clearPrompt(player);
        dance = null;
        aligning = false;
        if (introduced) BoreasHost.rest(world, city);
    }

    /** Offsets from the two hall marks. Both tracks stay on x77..81, z31..33. */
    record Beat(int x, int z, int ticks) {}

    static final class Dance {
        enum Result { PLAY, RETRY, BLOCKED, COMPLETE }
        static final List<Beat> OPENING = List.of(new Beat(0, -1, 28), new Beat(0, 0, 28),
                new Beat(0, 1, 28), new Beat(0, 0, 28));
        static final List<Beat> FINALE = List.of(new Beat(1, 0, 20), new Beat(1, 1, 26),
                new Beat(0, 1, 18), new Beat(0, 0, 26), new Beat(-1, 0, 20), new Beat(-1, -1, 26),
                new Beat(0, -1, 18), new Beat(0, 0, 30));

        final List<Beat> steps;
        private final boolean gentle;
        private int index, elapsed, crouch, obstructed;
        private boolean promptVisible;
        private long last = Long.MIN_VALUE;

        Dance(boolean finale, boolean gentle) {
            steps = finale ? FINALE : OPENING;
            this.gentle = gentle;
        }

        boolean finished() { return index == steps.size(); }
        int completedSteps() { return index; }

        RoaStudy receipt(RoaStudy before) {
            return steps == FINALE && finished() ? before.dance() : before;
        }

        static boolean on(LivingEntity who, BlockPos mark) {
            return who.onGround() && who.position().distanceToSqr(Vec3.atBottomCenterOf(mark)) <= .46 * .46;
        }

        private static boolean safe(ServerLevel world, LivingEntity who, BlockPos mark) {
            var body = who.getDimensions(Pose.STANDING).makeBoundingBox(Vec3.atBottomCenterOf(mark));
            if (!NpcLoadedChunks.ready(world, body) || !world.isPositionEntityTicking(mark)
                    || !world.getWorldBorder().isWithinBounds(body) || world.containsAnyLiquid(body)
                    || !world.noCollision(who, body)) return false;
            if (!SceneSite.safeGround(world, mark)) return false;
            return world.getEntities(who, body, e -> e.isAlive() && !e.isSpectator()
                    && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
        }

        static void walk(RoaActor actor, Vec3 target) {
            var delta = target.subtract(actor.position()).multiply(1, 0, 1);
            actor.getNavigation().stop();
            if (delta.horizontalDistanceSqr() < .003) return;
            var move = delta.scale(Math.min(1, .135 / delta.horizontalDistance()));
            var sweep = actor.getBoundingBox().expandTowards(move);
            var world = (ServerLevel)actor.level();
            if (!NpcLoadedChunks.ready(world, sweep) || !world.noCollision(actor, sweep) || world.containsAnyLiquid(sweep)
                    || !world.getEntities(actor, sweep, e -> e.isAlive() && !e.isSpectator()
                    && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty()) return;
            // A horizontal-only Entity.move clears onGround. Probe support and let vanilla resolve the floor.
            if (!world.getBlockCollisions(actor, actor.getBoundingBox().move(move).move(0, -.08, 0)).iterator().hasNext()) return;
            actor.setDeltaMovement(0, actor.getDeltaMovement().y, 0);
            actor.move(MoverType.SELF, move.add(0, -.08, 0));
        }

        static void light(ServerPlayer p, BlockPos mark) {
            p.serverLevel().sendParticles(p, ParticleTypes.END_ROD, true, mark.getX() + .5, mark.getY() + .08,
                    mark.getZ() + .5, 5, .18, .02, .18, .002);
        }

        private static String direction(ServerPlayer p, BlockPos target) {
            var delta = Vec3.atBottomCenterOf(target).subtract(p.position());
            var facing = Vec3.directionFromRotation(0, p.getYRot());
            double front = delta.dot(facing);
            double side = -delta.x * facing.z + delta.z * facing.x;
            if (Math.abs(front) >= Math.abs(side)) return front > 0 ? "↑" : "↓";
            return side > 0 ? "→" : "←";
        }

        Result tick(ServerPlayer p, RoaActor eris, BlockPos city, long now) {
            return tick(p, eris, city, now, null);
        }

        // Vanilla action-bar messages otherwise linger for sixty ticks over a completed dance.
        void clearPrompt(ServerPlayer p) {
            if (!promptVisible) return;
            promptVisible = false;
            if (!p.hasDisconnected()) p.displayClientMessage(Component.empty(), true);
        }

        Result tick(ServerPlayer p, RoaActor eris, BlockPos city, long now, RoaGuidance marker) {
            if (finished() || last == now) return Result.PLAY;
            last = now;
            crouch = p.isShiftKeyDown() ? crouch + 1 : 0;
            if (crouch >= 15) {
                clearPrompt(p);
                return Result.RETRY;
            }

            var beat = steps.get(index);
            var mark = SceneSite.HALL.destination(city).offset(beat.x(), 0, beat.z());
            var partner = SceneSite.HALL.mark(city, true).offset(beat.x(), 0, beat.z());
            if (!safe(p.serverLevel(), p, mark) || !safe(p.serverLevel(), eris, partner)) {
                if (marker != null) marker.hide();
                clearPrompt(p);
                if (++obstructed >= 40) return Result.BLOCKED;
                return Result.PLAY;
            }
            obstructed = 0;
            elapsed++;
            if (elapsed == 1) {
                p.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, .55F, 1.1F);
            }
            // Eris follows a few ticks behind in the opening and leads the faster second dance.
            if (steps == FINALE || elapsed >= 6) walk(eris, Vec3.atBottomCenterOf(partner));
            var look = p.position().subtract(eris.position());
            float yaw = (float)Math.toDegrees(Math.atan2(-look.x, look.z));
            eris.setYBodyRot(Mth.approachDegrees(eris.yBodyRot, yaw, 20));
            eris.getLookControl().setLookAt(p, 35, 25);
            boolean ready = on(p, mark);
            if (marker != null) marker.dance(mark, false, ready, now);
            if (!promptVisible || elapsed % 4 == 1) {
                if (!ready) light(p, mark);
                var prompt = ready ? msg("banquet.hold") : msg("banquet.beat", index + 1, steps.size(), direction(p, mark));
                p.displayClientMessage(prompt.copy().withStyle(ready ? ChatFormatting.GREEN : ChatFormatting.GOLD), true);
                promptVisible = true;
            }
            if (ready && on(eris, partner) && elapsed >= (gentle ? 10 : beat.ticks())) {
                p.playNotifySound(SoundEvents.NOTE_BLOCK_HARP.value(), SoundSource.PLAYERS, .52F, index % 2 == 0 ? 1F : 1.25F);
                elapsed = 0;
                index++;
                if (!finished()) return Result.PLAY;
                clearPrompt(p);
                return Result.COMPLETE;
            }
            if (!gentle && elapsed > beat.ticks() + 6) {
                clearPrompt(p);
                return Result.RETRY;
            }
            return Result.PLAY;
        }
    }
}
