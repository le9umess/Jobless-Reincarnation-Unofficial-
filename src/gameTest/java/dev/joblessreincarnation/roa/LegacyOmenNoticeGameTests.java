package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LegacyOmenNoticeGameTests {
    @GameTest(template = "empty", batch = "roaLegacy")
    public static void theLastPersonalChoiceAloneQualifies(GameTestHelper h) {
        var id = UUID.randomUUID();
        var tutor = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                .readLetter(id).arrive(id).admit().challenge().showMagic().appoint();
        var birthday = RoaStudy.EMPTY.align().birthday();
        var received = birthday.claim();
        h.assertFalse(LegacyOmenNotice.completed(tutor, birthday), "A pending staff is not an ending");
        h.assertFalse(LegacyOmenNotice.completed(tutor, received), "Leaving the sky scene before confirmation");
        var ending = received.omen();
        h.assertTrue(LegacyOmenNotice.completed(tutor, ending), "A late tutor need not invent past dances");
        h.assertFalse(LegacyOmenNotice.completed(RoaProgress.EMPTY.visit(), ending), "A visit is not a job");
        var broken = new RoaProgress(RoaProgress.Stage.TUTOR, false, false, 0,
                Optional.empty(), Optional.empty(), 0);
        h.assertFalse(LegacyOmenNotice.completed(broken, ending), "No actual city visit");
        var unreadable = RoaStudy.SERIALIZER.read(h.getLevel(), StringTag.valueOf("future"), h.getLevel().registryAccess());
        h.assertFalse(LegacyOmenNotice.completed(tutor, unreadable), "No inference from damaged study data");
        h.assertValueEqual(LegacyOmenNotice.key(Phase.LEGACY), "message.jobless_reincarnation.roa_omen.legacy_end", "Old city");
        for (var phase : new Phase[] {Phase.SEALED, Phase.OPEN})
            h.assertValueEqual(LegacyOmenNotice.key(phase), "message.jobless_reincarnation.roa_omen.new_end", "Current atlas");
        h.assertValueEqual(LegacyOmenNotice.key(Phase.INVALID), "message.jobless_reincarnation.voyage.record_invalid", "Conflict");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaLegacy")
    public static void reopeningAndChangingHostsKeepSeparateReceipts(GameTestHelper h) {
        var village = UUID.randomUUID();
        var host = UUID.randomUUID();
        var guest = UUID.randomUUID();
        var sent = new AtomicInteger();
        var save = LegacyOmenNotice.empty(village);
        h.assertTrue(!save.isDirty() && save.deliver(village, host, sent::incrementAndGet), "First delivery");
        h.assertTrue(save.isDirty() && !save.deliver(village, host, sent::incrementAndGet), "No duplicate on the same connection");
        var registry = h.getLevel().registryAccess();
        var stored = save.save(new CompoundTag(), registry);
        var reopened = new LegacyOmenNotice(stored);
        h.assertFalse(reopened.deliver(village, host, sent::incrementAndGet), "Same player after restart");
        h.assertFalse(reopened.isDirty(), "Checking an existing receipt changes nothing");
        h.assertTrue(reopened.deliver(village, guest, sent::incrementAndGet), "A different host may inherit the same Data.Player");
        h.assertFalse(reopened.deliver(village, host, sent::incrementAndGet), "Returning host retains original receipt");
        var other = LegacyOmenNotice.empty(village);
        h.assertTrue(other.deliver(village, host, sent::incrementAndGet), "Same seed and village, another save");
        h.assertTrue(sent.get() == 3, "Only three distinct deliveries");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaLegacy")
    public static void foreignOrUnreadableNoticesAreNeverReplaced(GameTestHelper h) {
        var registry = h.getLevel().registryAccess();
        var village = UUID.randomUUID();
        var data = LegacyOmenNotice.empty(village).save(new CompoundTag(), registry);
        var future = data.copy();
        future.putInt("version", 2);
        var malformed = data.copy();
        malformed.putString("seen", "keep");
        var foreign = data.copy();
        foreign.putUUID("village", UUID.randomUUID());
        var sent = new AtomicInteger();
        for (var raw : new CompoundTag[] {future, malformed, foreign}) {
            var save = new LegacyOmenNotice(raw);
            h.assertFalse(save.deliver(village, UUID.randomUUID(), sent::incrementAndGet), "Refuse unsafe update");
            h.assertValueEqual(save.save(new CompoundTag(), registry), raw, "Preserve existing data");
            h.assertFalse(save.isDirty(), "No writes on failure");
        }
        h.assertTrue(sent.get() == 0, "Invalid receipts never dispatch");
        h.succeed();
    }

    private LegacyOmenNoticeGameTests() {}
}
