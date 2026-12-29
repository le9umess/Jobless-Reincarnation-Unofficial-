package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Registered in-memory visitors on the same isolated flat camp as CampReturnGameTests. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampCompanionReplyGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_camp_reply_test", UUID::compareTo, 2380);

    @GameTest(template = "empty", batch = "campCompanionReply", timeoutTicks = 2400)
    public static void guideDistinguishesMyPracticeAnotherTravellerAndAnUnattendedPair(GameTestHelper h) {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w.getServer().overworld() == w, "GameTest server only");
        var atlas = new DemonAtlas(w.getSeed());
        var point = atlas.marks().getFirst();
        var camp = new BlockPos(point.x(), new IslandTerrain(atlas, atlas.main()).sample(point.x(), point.z()).ground()+1,
                point.z());
        var source = w.getChunkSource();
        var chunk = new ChunkPos(camp);
        var id = UUID.randomUUID();
        source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        source.addRegionTicket(PAD, chunk, 3, id, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (!started[0]) {
                source.removeRegionTicket(PAD, chunk, 3, id, false);
                h.fail("No active test camp");
            }
        });
        h.onEachTick(() -> {
            if (started[0]) return;
            for (var cell : BlockPos.betweenClosed(camp.offset(-5, 0, -7), camp.offset(5, 0, 5))) {
                if (!w.isPositionEntityTicking(cell) || !w.areEntitiesLoaded(ChunkPos.asLong(cell))) return;
            }
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                for (var cell : BlockPos.betweenClosed(camp.offset(-5, -1, -7), camp.offset(4, -1, 5))) {
                    h.assertTrue(w.getBlockState(cell).is(Blocks.AIR), "Only use empty test space");
                    floor.add(cell.immutable());
                    w.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
                }
                // The existing ticket fixtures admit inland visitors, before they return to P0.
                try (var a = new Visitor(w, camp.above(35)); var b = new Visitor(w, camp.above(38))) {
                    MigurdVisitAdmission.check(w, atlas, a.p, b.p, () -> {
                        var fire = FirstFireProgress.read(a.p);
                        for (var stage : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                                Step.TRAVELLING, Step.WARNED, Step.CLEARED, Step.VILLAGE))
                            fire = fire.advance(a.p, stage);
                        exercise(h, camp, a.p, b.p);
                    });
                }
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception | AssertionError failure) {
                throw new IllegalStateException("Camp test: " + failure.getMessage(), failure);
            } finally {
                try {
                    for (var cell : floor) w.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    source.removeRegionTicket(PAD, chunk, 3, id, false);
                }
            }
            h.succeed();
        });
    }

    @SuppressWarnings("unchecked")
    private static void exercise(GameTestHelper h, BlockPos camp, CampLessonProbe a, CampLessonProbe b) throws Exception {
        var w = h.getLevel();
        var casts = (Map<ServerLevel, FirstFireParty>) field(FirstFire.class, "CAST").get(null);
        var active = (Map<ServerLevel, FireConversation>) field(FirstFire.class, "ACTIVE").get(null);
        h.assertFalse(active.containsKey(w) || CampCompanion.teaching(w), "No existing camp reservation");
        var pair = new FirstFireParty(a, CompletableFuture.completedFuture(new FirstFireRoad.Plan(List.of(), -1, -1)));
        // Skip the shared wake cut without writing world memory. Reserve the actual lesson below.
        field(FirstFireParty.class, "awake").setBoolean(pair, true);
        h.assertTrue(casts.putIfAbsent(w, pair) == null, "Do not replace another cast");
        try {
            var seat = camp.north().east().getBottomCenter();
            a.stand(seat, 180);
            b.stand(camp.north().east(3).getBottomCenter(), 180);
            FirstFire.arrived(a);
            FirstFire.arrived(b);
            h.assertTrue(pair.atCamp() && pair.isAwake(), "Shared pair in the admitted camp");
            var eris = pair.eris();
            var guide = pair.guard();
            var start = eris.blockPosition();
            var peerProgress = FirstFireProgress.read(b);
            var pupil = CampCompanion.reserve(a);
            h.assertTrue(pupil != null, "The first traveller can reserve a practice session");
            var release = CampCompanion.releaseAction(a, pupil);
            try {
                h.assertTrue(pupil == eris && FirstFire.moveToLesson(a, eris), "Original companion at the practice spot");
                expect(h, a, guide, "companion_lesson");
                expect(h, b, guide, "companion_busy");
                h.assertTrue(CampCompanion.held(a, eris) && !CampCompanion.held(b, eris)
                        && !FirstFire.engaged(a) && !FirstFire.engaged(b), "No transfer or new conversation");

                a.stand(camp.above(30).getBottomCenter(), 0);
                h.assertTrue(CampCompanion.teaching(w) && !CampCompanion.held(a, eris), "Stale lease before cleanup");
                expect(h, b, guide, "approach_companions");
            } finally {
                release.run();
            }
            a.stand(seat, 180);
            FirstFireParty.face(eris, camp.offset(-5, 0, -7), 0);
            h.assertTrue(pair.live() && !pair.atCamp() && !CampCompanion.teaching(w), "An unattended roadside pair");
            h.assertTrue(peerProgress.step() == Step.NEW && b.distanceToSqr(guide) <= 100,
                    "The earlier traveller is already beside the guide");
            expect(h, b, guide, "back_to_camp");
            h.assertTrue(!FirstFire.engaged(b) && FirstFireProgress.read(b).equals(peerProgress),
                    "The roadside reply cannot begin or advance an escort");

            FirstFireParty.face(eris, start, 0);
            click(h, b, guide);
            h.assertTrue(FirstFire.engaged(b), "The second traveller starts a real first-fire conversation");
            expect(h, a, guide, "companion_busy");
            h.assertTrue(FirstFire.engaged(b) && !FirstFire.engaged(a)
                    && FirstFireProgress.read(b).equals(peerProgress), "A click cannot answer for the other traveller");
            FirstFire.release(active.get(w));

            // Keep Eris in genuine interaction range while Ruijerd is over ten blocks away.
            FirstFireParty.face(guide, camp.offset(-5, 0, -7), 0);
            FirstFireParty.face(eris, camp.offset(3, 0, -1), 0);
            b.stand(camp.offset(3, 0, 1).getBottomCenter(), 180);
            h.assertTrue(pair.live() && !pair.atCamp() && b.distanceToSqr(guide) > 100,
                    "Only the distance to the guide prevents resumption");
            for (var stage : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                    Step.TRAVELLING, Step.WARNED, Step.CLEARED)) {
                peerProgress = peerProgress.advance(b, stage);
                if (stage == Step.TRAVELLING || stage == Step.WARNED || stage == Step.CLEARED) {
                    expect(h, b, eris, "approach_companions");
                    h.assertTrue(!FirstFire.engaged(b) && FirstFireProgress.read(b).equals(peerProgress),
                            "Asking Eris from too far away must preserve " + stage);
                }
            }
        } finally {
            var talk = active.get(w);
            if (talk != null && talk.cast == pair) FirstFire.release(talk);
            casts.remove(w, pair);
            pair.discard();
        }
    }

    private static void click(GameTestHelper h, CampLessonProbe p, Mob speaker) {
        h.assertTrue(NpcDialogues.validSpeaker(p, speaker), "The speaker must be visible and in actual reach");
        var click = new PlayerInteractEvent.EntityInteract(p, InteractionHand.MAIN_HAND, speaker);
        RoaInteractions.general(click);
        h.assertTrue(click.isCanceled(), "The companion handled the main-hand click");
    }

    @SuppressWarnings("unchecked")
    private static void expect(GameTestHelper h, CampLessonProbe p, Mob speaker, String suffix) throws Exception {
        var hints = (List<ClientboundSystemChatPacket>) field(CampLessonProbe.class, "hints").get(p);
        int before = hints.size();
        click(h, p, speaker);
        h.assertTrue(hints.size() == before + 1 && hints.getLast().overlay()
                && DialogueChannelChecks.contains(hints.getLast().content(), FirstFire.MSG + suffix),
                "Expected one private action bar response: " + suffix);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;

        Visitor(ServerLevel w, BlockPos at) throws Exception {
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            host = (AutoCloseable) ctor.newInstance(w, at);
            p = (CampLessonProbe) field(type, "p").get(host);
        }

        @Override public void close() throws Exception { host.close(); }
    }
}
