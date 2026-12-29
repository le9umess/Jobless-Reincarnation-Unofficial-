package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.encounter.PaulDuelProgress;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.gametest.SwordLessonGameTests.Actor;
import dev.joblessreincarnation.gametest.SwordLessonGameTests.Fixture;
import dev.joblessreincarnation.magic.EarthWallDismantling;
import dev.joblessreincarnation.magic.EarthWallSpell;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.MireEntity;
import dev.joblessreincarnation.magic.MireFields;
import dev.joblessreincarnation.magic.MireSpell;
import dev.joblessreincarnation.magic.MireTargets;
import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.music.MusicRegions;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.payload.SyncAttachmentsPayload;
import org.jetbrains.annotations.Nullable;

/** Test the real private Paul encounter. Story eligibility (which worlds have Roa) is tested separately. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PaulFarewellGameTests {
    private static final Vec3 CENTRE = new Vec3(16.5, 2, 16.5);
    private record Scene(Fixture f, Actor player, Actor peer, FamilyResidentEntity paul, AtomicInteger departures) {
        void after(int delay, Runnable check) {
            f.helper.runAfterDelay(delay, () -> f.checked(check));
        }

        String diagnostic() {
            var b = PaulDuel.bout(paul);
            return " scene=" + (b == null ? "absent" : b.stage + "/" + b.phase + "/" + b.move + "/elapsed="
                    + (paul.level().getGameTime() - b.phaseStarted) + "/outside=" + b.outside)
                    + " paul=" + paul.position() + " player=" + player.position() + " ground=" + paul.onGround()
                    + " alive=" + player.isAlive() + "/" + paul.isAlive() + " departures=" + departures.get();
        }

        void finish() {
            f.close();
            f.helper.succeed();
        }
    }

    private static Actor challenger(Fixture f, Vec3 point) {
        var p = f.actor();
        p.setPos(f.helper.absoluteVec(point));
        p.setOnGround(true);
        p.sword();
        for (int i = 0; i < 61; i++) p.serverLevel().tickNonPassenger(p);
        p.setPos(f.helper.absoluteVec(point));
        p.setOnGround(true);
        p.setYRot(0);
        p.setYHeadRot(0);
        p.setYBodyRot(0);
        return p;
    }

    private static Scene setup(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            Actor player = challenger(f, CENTRE.add(0, 0, -1.5));
            Actor peer = challenger(f, CENTRE.add(1.5, 0, 0));
            var paul = f.paul(CENTRE);
            // Native gravity/AI restore onGround after the scripted horizontal opening step.
            paul.setNoAi(false);
            paul.setNoGravity(false);
            paul.setOnGround(true);
            var count = new AtomicInteger();
            h.assertFalse(PaulFarewell.start(player, paul, count::incrementAndGet), "No early access before winning");
            player.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
            peer.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
            h.assertTrue(PaulFarewell.start(player, paul, count::incrementAndGet), "The confirmed scene starts");
            h.assertFalse(PaulFarewell.start(peer, paul, count::incrementAndGet), "A second player cannot steal the scene");
            h.assertFalse(PaulFarewell.start(player, paul, count::incrementAndGet), "A replay cannot replace the callback");
            return new Scene(f, player, peer, paul, count);
        } catch (RuntimeException | Error e) {
            f.close();
            throw e;
        }
    }

    @GameTest(template = "p01_arena", batch = "roaFarewell", timeoutTicks = 300)
    public static void farewellKeepsBothActorsAliveAndHandsOffOnlyOnce(GameTestHelper h) {
        Scene s = setup(h);
        s.player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        h.assertTrue(s.paul.blocksDuelMagic(s.player)
                && !PaulDuel.combatUse(s.player, s.paul, InteractionHand.OFF_HAND),
                "No guard bypass on approach to an unscored farewell");
        s.after(5, () -> {
            var b = PaulDuel.bout(s.paul);
            h.assertTrue(b != null && b.farewell() && b.active() && b.phase == 1, "Open directly in spell-enabled practice");
            h.assertTrue(PaulFarewell.active(s.player) && !PaulFarewell.active(s.peer), "Ownership is private");
            h.assertTrue(s.paul.duelOwner(s.player) && !s.paul.blocksDuelMagic(s.player)
                    && PaulDuel.combatUse(s.player, s.paul, InteractionHand.MAIN_HAND)
                    && PaulDuel.combatUse(s.player, s.paul, InteractionHand.OFF_HAND),
                    "The farewell exchange permits the owner's guard without a score bar");
            s.player.sword();
            float hp = s.player.getHealth();
            s.player.invulnerableTime = 0;
            s.player.hurt(s.paul.damageSources().mobAttack(s.paul), 1000);
            h.assertTrue(s.player.getHealth() == hp && s.player.isAlive(), "A scripted hit cannot wound or kill the player");
            s.paul.invulnerableTime = 0;
            s.paul.hurt(s.player.damageSources().playerAttack(s.player), 1000);
            h.assertTrue(b.remaining == 0 && b.active() && s.paul.getHealth() == 20, "No victory path or death from an oversized counter");
            h.assertTrue(s.departures.get() == 0, "The cut cannot skip the remaining practice");
            PaulDuel.play(b, PaulDuel.Move.PARRY); // The stance has its own short timer. It cannot end the story.
            s.after(245, () -> {
                h.assertTrue(s.departures.get() == 1 && !PaulFarewell.active(s.player)
                        && !PaulDuel.occupied(s.paul), "Fade releases Paul and commits exactly once" + s.diagnostic());
                h.assertTrue(s.player.isAlive() && s.player.getHealth() == hp && s.paul.isAlive(), "No lethal finish");
                h.assertTrue(s.player.getData(ModAttachments.PAUL_DUEL_PROGRESS).won(), "Prior sparring receipt survives");
                h.assertFalse(s.paul.duelOwner(s.player) || PaulDuel.combatUse(s.player, s.paul, InteractionHand.OFF_HAND),
                        "No stale shield permission after the farewell");
                h.assertTrue(s.player.getMainHandItem().is(ModContent.PRACTICE_WOODEN_SWORD.get()), "No equipment removed");
                s.finish();
            });
        });
    }

    @GameTest(template = "p01_arena", batch = "roaFarewell", timeoutTicks = 120)
    public static void farewellAllowsMireButNotTerrainChangesOrCrossPlayerControl(GameTestHelper h) {
        Scene s = setup(h);
        s.after(5, () -> {
            Actor p = s.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            p.setData(ModAttachments.MANA, ManaData.full(100));
            p.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.EARTH_WALL.id());
            p.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.MIRE.id());
            SpellCasting.select(p, SpellCatalog.EARTH_WALL.id());
            h.assertFalse(SpellCasting.canBegin(p), "An unsafe terrain spell is rejected before use");
            h.assertFalse(EarthWallSpell.canBeginCast(p), "The direct placement path is also closed");
            h.assertFalse(EarthWallDismantling.begin(p, 11), "A private rehearsal must not dismantle a real wall");
            h.assertTrue(p.getData(ModAttachments.MANA).mana() == 100, "Nothing charged for terrain");
            h.assertTrue(SpellCasting.select(p, SpellCatalog.MIRE.id()) && SpellCasting.canBegin(p), "Mire can still start");
            h.assertTrue(MireTargets.eligible(p, s.paul), "The enrolled player's magic can control Paul");
            h.assertFalse(MireTargets.eligible(s.peer, s.paul), "The other player cannot control this Paul");
            h.assertFalse(MireTargets.eligible(p, s.peer), "The private field cannot control a bystander");
            // The first move is already in progress. Aim at the ground through the real spell path;
            // its centre always snaps to a block even when the actor has moved off the half-block.
            Vec3 aim = s.paul.position().subtract(p.getEyePosition());
            p.setYRot((float) Math.toDegrees(Math.atan2(-aim.x, aim.z)));
            p.setXRot((float) Math.toDegrees(Math.atan2(-aim.y, aim.horizontalDistance())));
            h.assertTrue(MireSpell.cast(p), "A real paid Mire must form" + s.diagnostic());
            var fields = h.getLevel().getEntitiesOfClass(MireEntity.class,
                    new AABB(s.paul.blockPosition()).inflate(4), field -> field.owner() == p);
            h.assertTrue(fields.size() == 1, "Exactly one field belongs to this player" + s.diagnostic());
            var mire = fields.getFirst();
            s.f.entities.add(mire);
            s.after(13, () -> {
                h.assertTrue(s.paul.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(MireFields.SLOW_ID), "Real Mire contact slows Paul" + s.diagnostic() + " field=" + mire.position() + " gone=" + mire.isRemoved()
                        + " active=" + mire.activeAt(h.getLevel().getGameTime()) + " touches=" + MireTargets.touches(mire, s.paul));
                p.close();
                h.assertTrue(s.departures.get() == 0 && !PaulDuel.occupied(s.paul) && mire.isRemoved(), "Logout cancels without departure or lingering field");
                h.assertTrue(PaulFarewell.start(s.peer, s.paul, s.departures::incrementAndGet), "Free for a different player immediately");
                s.finish();
            });
        });
    }

    @GameTest(template = "p01_arena", batch = "roaFarewell", timeoutTicks = 110)
    public static void interruptedFarewellDoesNotReplaceOrdinaryDuel(GameTestHelper h) {
        Scene s = setup(h);
        s.after(4, () -> {
            s.player.setPos(h.absoluteVec(CENTRE.add(21, 0, 0)));
            s.after(3, () -> {
                h.assertTrue(!PaulDuel.occupied(s.paul) && s.departures.get() == 0, "Leaving the site cancels the scene");
                var p = s.player;
                p.setPos(s.paul.position().add(0, 0, -1.6));
                p.sword();
                var tag = new net.minecraft.nbt.CompoundTag();
                tag.putBoolean("started", true);
                tag.putInt("hits", 20);
                tag.putBoolean("recognized", true);
                p.setData(ModAttachments.SWORD_TRAINING, dev.joblessreincarnation.training.SwordTrainingProgress.CODEC
                        .parse(net.minecraft.nbt.NbtOps.INSTANCE, tag).getOrThrow());
                p.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(s.paul, true,
                        InteractionHand.MAIN_HAND, new Vec3(0, 1, 0)));
                var invite = p.talks.getLast();
                h.assertTrue(DialogueChannelChecks.hasPage(invite, "duel.jobless_reincarnation.paul.invite"),
                        "A normal invitation is available after leaving " + invite.pages() + s.diagnostic());
                s.after(6, () -> {
                    DialogueChannelChecks.choose(p, invite, 0);
                    h.assertTrue(PaulDuel.bout(s.paul) != null, "The real invitation is accepted " + s.diagnostic());
                    s.after(65, () -> {
                        var normal = PaulDuel.bout(s.paul);
                        h.assertTrue(normal != null && !normal.farewell() && normal.active() && normal.phase == 0
                                && !PaulDuel.canCast(p), "An ordinary rematch must still begin in the sword-only round" + s.diagnostic());
                        h.assertFalse(PaulFarewell.fighting(p), "An ordinary rematch keeps the practice theme");
                        h.assertTrue(s.departures.get() == 0, "An interrupted handoff never fires later");
                        s.finish();
                    });
                });
            });
        });
    }

    @GameTest(template = "p01_arena", batch = "roaFarewellMusic")
    public static void onlyTheFarewellOwnerGetsTheBattleBitFromSurpriseToKnockout(GameTestHelper h)
            throws ReflectiveOperationException {
        music(h, false);
    }

    @GameTest(template = "p01_arena", batch = "roaFarewellMusic")
    public static void leavingTheExchangeClearsTheBattleBitWithoutAKnockout(GameTestHelper h)
            throws ReflectiveOperationException {
        music(h, true);
    }

    // The usual lesson actors intentionally have no open player-list connection. For a
    // same-tick attachment proof, use the indexed GameTest seats and the original arena.
    private static void music(GameTestHelper h, boolean interrupt) throws ReflectiveOperationException {
        try (var party = new StoneTreantParty(h); var f = new Fixture(h)) {
            var owner = party.add(h.absoluteVec(CENTRE.add(0, 0, -1.5)));
            var peer = party.add(h.absoluteVec(CENTRE.add(1.5, 0, 0)));
            var paul = f.paul(CENTRE);
            paul.setNoAi(false);
            paul.setNoGravity(false);
            paul.setOnGround(true);
            owner.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
            MusicRegions.opened(owner);
            MusicRegions.opened(peer);
            var mine = watch(owner);
            var theirs = watch(peer);
            var departures = new AtomicInteger();
            h.assertTrue(PaulFarewell.start(owner, paul, departures::incrementAndGet)
                    && PaulFarewell.active(owner) && !PaulFarewell.fighting(owner)
                    && !battle(owner) && mine.isEmpty(), "Approach is not the exchange");

            PaulDuel.tick(paul);
            var bout = PaulDuel.bout(paul);
            h.assertTrue(bout != null && bout.active() && PaulFarewell.fighting(owner) && battle(owner)
                    && !PaulFarewell.fighting(peer) && !battle(peer) && theirs.isEmpty()
                    && mine.equals(List.of("surprise", "on")), "Immediate private surprise and cue " + mine);
            if (interrupt) {
                owner.setPos(h.absoluteVec(CENTRE.add(21, 0, 0)));
                PaulDuel.tick(paul);
                h.assertTrue(!PaulDuel.occupied(paul) && !PaulFarewell.fighting(owner)
                        && !battle(owner) && mine.equals(List.of("surprise", "on", "off")),
                        "Abort without a knockout or a stale hint " + mine);
            } else {
                // Advance only this scene's own clock. Do not alter the world, score or animation timer.
                var field = PaulDuel.Bout.class.getDeclaredField("farewell");
                field.setAccessible(true);
                var scene = (PaulFarewell) field.get(bout);
                long start = bout.phaseStarted;
                h.assertTrue(scene.advance(bout, start + 179) == PaulFarewell.Step.SPAR
                        && scene.advance(bout, start + 180) == PaulFarewell.Step.SPAR
                        && scene.advance(bout, start + 188) == PaulFarewell.Step.SPAR
                        && battle(owner), "Stay in battle through the close-range windup");
                h.assertTrue(scene.advance(bout, start + 189) == PaulFarewell.Step.FADE
                        && bout.stageUntil == start + 189 + 28 && PaulFarewell.active(owner)
                        && !PaulFarewell.fighting(owner) && !battle(owner)
                        && mine.equals(List.of("surprise", "on", "knockout", "off")),
                        "Knockout and cue removal share the same transition " + mine);
                MusicRegions.opened(owner);
                h.assertFalse(battle(owner), "A forced region refresh cannot restart the cue during blackout");
            }
            h.assertTrue(theirs.isEmpty() && !battle(peer) && departures.get() == 0,
                    "Nothing leaked to the bystander or advanced the journey");
        }
        h.succeed();
    }

    private static boolean battle(ServerPlayer p) {
        return MusicRegion.battle(p.getData(ModAttachments.MUSIC_REGION));
    }

    private static List<String> watch(ServerPlayer p) {
        var events = new ArrayList<String>();
        p.connection = new ServerGamePacketListenerImpl(p.serverLevel().getServer(), p.connection.getConnection(), p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) { observe(packet); }
            @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { observe(packet); }

            private void observe(Packet<?> packet) {
                if (!(packet instanceof ClientboundCustomPayloadPacket custom)) return;
                if (custom.payload() instanceof NpcDialoguePayload dialog
                        && dialog.mode() == NpcDialoguePayload.Mode.NARRATION) {
                    for (String key : List.of("surprise", "knockout"))
                        if (DialogueChannelChecks.hasPage(dialog, "roa.jobless_reincarnation.farewell." + key))
                            events.add(key);
                }
                if (custom.payload() instanceof SyncAttachmentsPayload sync
                        && sync.types().contains(ModAttachments.MUSIC_REGION.get())) {
                    var data = sync.syncPayload();
                    if (sync.types().size() != 1 || data.length != 2 || data[0] != 1)
                        throw new AssertionError("Expected a single private music byte");
                    events.add(MusicRegion.battle(data[1]) ? "on" : "off");
                }
            }
        };
        return events;
    }

    private PaulFarewellGameTests() {}
}
