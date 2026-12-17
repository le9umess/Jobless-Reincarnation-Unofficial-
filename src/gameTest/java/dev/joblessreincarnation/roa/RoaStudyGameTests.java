package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaStudyGameTests {
    private static RoaProgress tutor(int courses) {
        return new RoaProgress(RoaProgress.Stage.TUTOR, true, true, courses,
                java.util.Optional.empty(), java.util.Optional.empty(), 3);
    }

    private static RoaStudy reload(GameTestHelper h, RoaStudy input) {
        var level = h.getLevel();
        var bytes = RoaStudy.SERIALIZER.write(input, level.registryAccess());
        var loaded = RoaStudy.SERIALIZER.read(level, bytes, level.registryAccess());
        h.assertValueEqual(loaded, input, "The exact personal receipt survives NBT");
        return loaded;
    }

    @GameTest(template = "empty", batch = "roaStudy")
    public static void readingA050PlayerDoesNotInstallAnExtensionOrRewriteTheOldTable(GameTestHelper h) {
        var player = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "RoaReader"));
        var history = tutor(0x8009);
        player.setData(ModAttachments.ROA, history);
        h.assertTrue(RoaStudy.read(player) == RoaStudy.EMPTY && !player.hasData(ModAttachments.ROA_STUDY),
                "No extension created on read");
        h.assertFalse(RoaStory.completeAdvanced(player, 1), "A world with no admitted city cannot grant credit");
        h.assertTrue(RoaStory.read(player) == history && !player.hasData(ModAttachments.ROA_STUDY),
                "A rejected operation does not touch journey, pending fares or extension");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaStudy")
    public static void eachBasicUnlocksExactlyItsOwnAdvancedLesson(GameTestHelper h) {
        for (int mask = 0; mask < 32; mask++) {
            var history = tutor(mask | 0x8000);
            var result = RoaStudy.EMPTY;
            for (int bit : List.of(1, 2, 4, 8, 16)) result = result.study(history, bit);
            h.assertValueEqual(result.advancedCourses(), mask, "Only the five matching basic bits count");
            h.assertValueEqual(result.usable(history), true, "Progress is usable in the same world");
            for (int invalid : List.of(0, 3, 32, 32768, -1, 8))
                h.assertTrue(result.study(history, invalid) == result, "Invalid or repeated credit rejected");
            h.assertValueEqual(result.ledger(history).wroteLedger(), mask == 31, "Only basics gate the day off");
            reload(h, result);
        }
        h.assertTrue(RoaStudy.EMPTY.ledger(tutor(31)).wroteLedger(), "No advanced lessons required");
        h.assertTrue(RoaStudy.EMPTY.study(RoaProgress.EMPTY, 1) == RoaStudy.EMPTY, "No unearned lesson");
        h.assertFalse(RoaStudy.EMPTY.study(tutor(9), 8).usable(tutor(1)), "Cannot credit a missing prerequisite");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaStudy")
    public static void skippedOccasionsAreNotRecreatedAsPersonalReceipts(GameTestHelper h) {
        var table = tutor(31);
        var ledger = RoaStudy.EMPTY.ledger(table);
        var dance = ledger.dance();
        for (var old : List.of(RoaStudy.EMPTY, ledger, dance, dance.give(true), dance.give(false),
                dance.give(true).give(false))) {
            var now = reload(h, old.align());
            h.assertTrue(now.afterJump() && now.align() == now, "World transition applied once");
            h.assertValueEqual(now.wroteLedger(), old.wroteLedger(), "No retroactive market visit");
            h.assertValueEqual(now.bothGiven(), old.bothGiven(), "No retroactive gift");
            h.assertValueEqual(now.attendedDance(), old.attendedDance(), "Keep real dance history");
            h.assertTrue(now.give(false) == now && now.dance() == now, "Expired scene cannot be resumed");
            var pending = reload(h, now.birthday());
            h.assertTrue(pending.align() == pending && !pending.claimed() && pending.omen() == pending,
                    "Pending gift must survive a reconnect");
            var received = reload(h, pending.claim());
            h.assertTrue(received.claim() == received, "No duplicate gift");
            var end = reload(h, received.omen().study(table, 4));
            h.assertTrue(end.align() == end && end.claimed() && end.checkpoint() == RoaStudy.Checkpoint.OMEN,
                    "Classes and re-joins do not rewind the ending");
            h.assertValueEqual(end.wroteLedger(), old.wroteLedger(), "A later birthday cannot invent an earlier visit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaStudy")
    public static void damagedAndFutureReceiptsRoundTripWithoutResettingAGift(GameTestHelper h) {
        var level = h.getLevel();
        var ok = (CompoundTag) RoaStudy.SERIALIZER.write(RoaStudy.EMPTY, level.registryAccess());
        var version = ok.copy(); version.putInt("version", 2);
        var claim = ok.copy(); claim.putBoolean("aqua_heartia_claimed", true);
        var mask = ok.copy(); mask.putInt("advanced_courses", -1);
        var key = ok.copy(); key.putString("checkpoint", "FUTURE");
        var missing = ok.copy(); missing.remove("aqua_heartia_claimed");
        var type = ok.copy(); type.putInt("wand_given_eris", 1);
        var unknown = ok.copy(); unknown.putString("future_field", "keep");
        var illegalJump = ok.copy(); illegalJump.putString("checkpoint", "TWO_YEARS");
        for (Tag raw : List.<Tag>of(version, claim, mask, key, missing, type, unknown, illegalJump,
                IntTag.valueOf(4), StringTag.valueOf("unexpected"))) {
            var study = RoaStudy.SERIALIZER.read(level, raw, level.registryAccess());
            h.assertTrue(!study.usable(tutor(31)) && study.study(tutor(31), 1) == study && study.align() == study,
                    "Lock writes on a corrupt record");
            h.assertValueEqual(RoaStudy.SERIALIZER.write(study, level.registryAccess()), raw,
                    "Unknown data must survive the next save and clone");
        }
        h.succeed();
    }

    private RoaStudyGameTests() {}
}
