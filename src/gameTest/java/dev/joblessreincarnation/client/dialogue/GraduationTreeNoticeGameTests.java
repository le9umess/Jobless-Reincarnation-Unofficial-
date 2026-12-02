package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import dev.joblessreincarnation.npc.GraduationAssistNotices;
import dev.joblessreincarnation.npc.GraduationView;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationTreeNoticeGameTests {
    private static final UUID NO_ENTITY = new UUID(0, 0);
    private static final GraduationView WAIT = new GraduationView(GraduationView.Stage.READY_TO_DEMO, 5, 2, 2);
    private static final long MORNING = 2 * 24000L + 1100;

    private static NpcDialoguePayload message(Mode mode, UUID id, int actor, UUID speaker, Component page) {
        return new NpcDialoguePayload(mode, id, 0, Level.OVERWORLD.location(), actor, speaker,
                Component.translatable("entity.jobless_reincarnation.roxy_tutor"), List.of(page), List.of());
    }

    private static NpcDialoguePayload notice(UUID id) {
        return message(Mode.NARRATION, id, -1, NO_ENTITY,
                Component.translatable(GraduationAssistNotices.TREE, -12345, 0, 12345));
    }

    private static void confirmTree(GameTestHelper h, GraduationTreeNotice cache, long tick) {
        h.assertTrue(cache.receive(notice(UUID.randomUUID()), MORNING, tick), "The tree notice is accepted at tick " + tick);
        cache.observe(WAIT, MORNING, tick + 1);
        h.assertTrue(new BlockPos(-12345, 0, 12345).equals(cache.position(WAIT, MORNING, tick + 1)),
                "The owner has a visible mark before its retirement at tick " + (tick + 1));
    }

    @GameTest(template="empty")
    public static void onlyPrivateRemoteTreeNoticeAndConfirmedPersonalStageExposeCoordinates(GameTestHelper h) {
        var cache = new GraduationTreeNotice();
        var id = UUID.randomUUID();
        var original = notice(id);
        var page = original.pages().getFirst();
        for (var wrong : List.of(message(Mode.TALK, id, -1, NO_ENTITY, page),
                new NpcDialoguePayload(Mode.NARRATION,id,0,Level.NETHER.location(),-1,NO_ENTITY,original.speaker(),List.of(page),List.of()),
                message(Mode.NARRATION, id, 3, UUID.randomUUID(), page),
                message(Mode.NARRATION, id, -1, UUID.randomUUID(), page),
                message(Mode.NARRATION, id, -1, NO_ENTITY, Component.literal("Meet me at -12345, 0, 12345")),
                message(Mode.NARRATION, id, -1, NO_ENTITY, Component.translatable(GraduationAssistNotices.TREE, "-12345", 0, 12345)),
                message(Mode.NARRATION, id, -1, NO_ENTITY, Component.translatable(GraduationAssistNotices.TREE, 2L<<32, 0, 12345)))) {
            h.assertFalse(cache.receive(wrong, MORNING, 10), "The wrong channel, source or argument type cannot create a private mark");
        }
        cache.observe(WAIT, MORNING, 10);
        h.assertTrue(cache.position(WAIT, MORNING, 10)==null, "The ordinary ready stage alone gives no position");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            NpcDialoguePayload.STREAM_CODEC.encode(buf,original);
            h.assertTrue(cache.receive(NpcDialoguePayload.STREAM_CODEC.decode(buf), MORNING, 12), "Protocol 40 preserves the typed arguments");
        } finally { buf.release(); }
        h.assertTrue(cache.position(WAIT,MORNING,12)==null,"An older already-open page cannot confirm a new notice");
        cache.observe(WAIT, MORNING, 13);
        h.assertTrue(new BlockPos(-12345,0,12345).equals(cache.position(WAIT,MORNING,13)), "The owner sees the signed XYZ on the fresh ready page");
        cache.observe(new GraduationView(GraduationView.Stage.DEMONSTRATING,5,2,2), MORNING, 14);
        h.assertFalse(cache.receive(original,MORNING,15), "Replaying the retired stable notice cannot restore its location");
        cache.observe(WAIT,MORNING,16);
        h.assertTrue(cache.position(WAIT,MORNING,16)==null,"Ordinary confirmation after the meeting does not inherit the assisted position");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void departureReturnDeadlineAndOwnerResetRetireOnlyPrivateTreeState(GameTestHelper h) {
        var cache = new GraduationTreeNotice();
        var depart = message(Mode.TALK, UUID.randomUUID(), 7, UUID.randomUUID(),
                Component.translatable("message.jobless_reincarnation.graduation.trip.depart"));
        var home = message(Mode.NARRATION, UUID.randomUUID(), -1, NO_ENTITY, Component.translatable(GraduationAssistNotices.HOME));
        h.assertFalse(cache.receive(depart, MORNING, 20), "The initial departure has no existing mark to retire");
        confirmTree(h, cache, 95);
        h.assertTrue(cache.position(WAIT,MORNING,12019)!=null && cache.tick(MORNING,12020),
                "The original outing deadline also expires with stationary daylight");
        confirmTree(h, cache, 14000);
        h.assertTrue(cache.receive(depart,MORNING,14002), "A new departure retires the old mark");
        h.assertTrue(cache.position(WAIT,MORNING,14003)==null, "The old tree disappears upon departure");
        confirmTree(h, cache, 14004);
        h.assertTrue(cache.receive(home,MORNING,14006), "The first remote return retires this trip's mark");
        h.assertTrue(cache.position(WAIT,MORNING,14007)==null, "The tree disappears upon return");
        confirmTree(h, cache, 15000);
        h.assertFalse(cache.receive(home,MORNING,15002), "A retried old return notice cannot cancel a newer rendezvous");
        h.assertTrue(cache.position(WAIT,MORNING,15002)!=null, "The new rendezvous remains visible to its owner");
        cache.observe(new GraduationView(GraduationView.Stage.READY_TO_DEMO,5,2,2,false,true),MORNING,15003);
        h.assertTrue(cache.position(WAIT,MORNING,15004)==null,"The authoritative return flag retires the tree even from a ready-stage snapshot");
        confirmTree(h, cache, 16000);
        cache.clear();
        cache.observe(WAIT,MORNING,16002);
        h.assertTrue(cache.position(WAIT,MORNING,16002)==null,"A fresh player/world binding cannot see the previous recipient's notice");
        confirmTree(h, cache, 17000);
        h.assertTrue(cache.tick(2*24000L+12000,17002), "Sunset clears the coordinates on the same day");
        h.succeed();
    }

    private GraduationTreeNoticeGameTests() {}
}
