package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.gametest.MountedTestPlayer;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaMilestoneGameTests {
    private static final List<String> ORDER = List.of("roa_arrival", "roa_tutor", "roa_sunday",
            "roa_banquet", "aqua_heartia", "turning_point_omen");

    private static RoaProgress tutor() {
        UUID trip = UUID.randomUUID();
        var history = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(trip, RoaProgress.Line.ESCORT))
                .readLetter(trip).arrive(trip).admit().challenge().showMagic().appoint();
        for (int bit : List.of(1,2,4,8,16)) history = history.finish(bit);
        return history;
    }

    private static Set<String> earned(ServerPlayer player) {
        var earned = new HashSet<String>();
        for (String name : ORDER) {
            var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "story/" + name);
            if (StoryAdvancements.hasCompleted(player, id)) earned.add(name);
        }
        return earned;
    }

    @GameTest(template = "empty", batch = "roaReceipts")
    public static void transferringAHostRestoresMilestonesOnlyFromRealPersonalFacts(GameTestHelper h) {
        var point = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4,2,4)));
        try (var host = new MountedTestPlayer(h.getLevel(), point);
             var missed = new MountedTestPlayer(h.getLevel(), point.add(3,0,0))) {
            RoaEra.restoreMilestones(host);
            h.assertTrue(earned(host).isEmpty() && !host.hasData(ModAttachments.ROA_STUDY), "A fresh host has no credit");
            host.setData(ModAttachments.ROA, RoaProgress.EMPTY.visit());
            RoaEra.restoreMilestones(host);
            h.assertValueEqual(earned(host), Set.of("roa_arrival"), "Arrival without appointment");
            var history = tutor();
            host.setData(ModAttachments.ROA, history);
            RoaEra.restoreMilestones(host);
            h.assertTrue(earned(host).equals(Set.of("roa_arrival", "roa_tutor"))
                    && !host.hasData(ModAttachments.ROA_STUDY), "The 0.5 host needs no 0.6 extension");
            var ledger = RoaStudy.EMPTY.ledger(history);
            var partial = ledger.dance().give(false);
            host.setData(ModAttachments.ROA_STUDY, partial);
            RoaEra.restoreMilestones(host);
            h.assertValueEqual(earned(host), Set.copyOf(ORDER.subList(0,3)), "One handover does not earn both");
            var pending = partial.give(true).align().birthday();
            host.setData(ModAttachments.ROA_STUDY, pending);
            RoaEra.restoreMilestones(host);
            h.assertValueEqual(earned(host), Set.copyOf(ORDER.subList(0,4)), "Pending is not the same as delivered");
            var done = pending.claim().omen();
            host.setData(ModAttachments.ROA_STUDY, done);
            RoaEra.restoreMilestones(host);
            RoaEra.restoreMilestones(host);
            h.assertTrue(earned(host).equals(Set.copyOf(ORDER)) && RoaStudy.read(host).equals(done)
                    && host.getInventory().countItem(ModContent.AQUA_HEARTIA.get()) == 0, "Repeat login gives no items");
            h.assertTrue(earned(missed).isEmpty(), "No cross-player milestone");
            missed.setData(ModAttachments.ROA, history);
            var catchUp = RoaStudy.EMPTY.align().birthday().claim();
            missed.setData(ModAttachments.ROA_STUDY, catchUp);
            RoaEra.restoreMilestones(missed);
            h.assertTrue(earned(missed).equals(Set.of("roa_arrival", "roa_tutor", "aqua_heartia"))
                    && !RoaStudy.read(missed).attendedDance() && !RoaStudy.read(missed).wroteLedger(),
                    "A real late gift never creates a missed Sunday, banquet or ending");
        }
        h.succeed();
    }

    private RoaMilestoneGameTests() {}
}
