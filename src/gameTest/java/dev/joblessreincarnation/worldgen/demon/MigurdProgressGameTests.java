package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Access;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Store;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdProgressGameTests {
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdSoloVillageUpgradeDoesNotRewriteTravel(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var store = f.store(f.owner);
        var fire = new FirstFireProgress.Store(f.data, f.opened, f.owner);
        var trip = f.ticket(f.owner);
        var camp = trip.arrive();
        var ticketFile = f.data.resolve("jobless_voyage").resolve(f.owner + ".dat");
        DemonLedger.publish(ticketFile, null, camp.save());
        var beforeTicket = Files.readAllBytes(ticketFile);
        h.assertFalse(store.admits(camp, null, Access.READ), "Missing first fire counted as a visit");
        h.assertTrue(Files.notExists(fire.file()), "Read created old fire data");
        var cleared = f.walk(f.owner);
        h.assertFalse(store.admits(camp, null, Access.VILLAGE), "Cleared the road but not at village");
        fire.advance(cleared, FirstFireProgress.Step.VILLAGE);
        var beforeFire = Files.readAllBytes(fire.file());
        h.assertFalse(store.admits(null, null, Access.READ) || store.admits(trip, null, Access.READ),
                "Missing or pending trip admitted");
        h.assertTrue(store.admits(camp, null, Access.VILLAGE), "Old solo visit requires no gathering files");
        h.assertFalse(store.admits(camp, null, Access.REPORT), "Reported from the island");
        var gate = store.read();
        h.assertTrue(gate.step() == Step.GATE && gate.introduction() == Introduction.NONE
                && Files.notExists(store.file().getParent()), "Old save backfilled on read");
        refuses(h, () -> store.advance(gate, Step.HEARTH, 7));
        refuses(h, () -> store.introduce(gate, Introduction.NONE));
        h.assertTrue(Files.notExists(store.file()), "Unconfirmed entry created data");
        var kin = store.introduce(gate, Introduction.TEACHER);
        var inbound = VoyagePass.intent(f.opened, f.owner, camp, trip.to(), trip.home(), false);
        h.assertFalse(store.admits(inbound, null, Access.REPORT), "Pending return admitted");
        var home = inbound.arrive();
        h.assertTrue(store.admits(home, null, Access.READ) && store.admits(home, null, Access.REPORT)
                && !store.admits(home, null, Access.VILLAGE), "Solo HOME confused with a village visit");
        refuses(h, () -> store.report(kin));
        var again = VoyagePass.intent(f.opened, f.owner, home, trip.home(), trip.to(), true);
        h.assertFalse(store.admits(again, null, Access.READ), "Pending revisit with visited=true");
        var revisit = again.arrive();
        h.assertTrue(store.admits(revisit, null, Access.VILLAGE) && f.store(f.owner).read().equals(kin),
                "Later trip lost personal progress");
        var night = store.advance(kin, Step.OVERNIGHT, 8);
        var farewell = store.advance(night, Step.FAREWELL, 8);
        var travel = store.advance(farewell, Step.TRAVEL, 8);
        var back = VoyagePass.intent(f.opened, f.owner, revisit, again.to(), again.home(), false).arrive();
        h.assertTrue(store.admits(back, null, Access.REPORT) && travel.canReport() && travel.canClaimBlade(),
                "No report available after farewell with a full pack");
        var told = store.report(travel);
        h.assertTrue(told.reported() && told.step() == Step.TRAVEL && told.canClaimBlade(),
                "Report required a blade or moved the scene");
        h.assertTrue(Arrays.equals(beforeTicket, Files.readAllBytes(ticketFile))
                && Arrays.equals(beforeFire, Files.readAllBytes(fire.file()))
                && Files.notExists(f.data.resolve("jobless_chapter_origin"))
                && Files.notExists(f.data.resolve("jobless_chapter_return")), "Old records changed");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdBothKinAnswersAndGuarantorKeepSeparatePromises(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        for (var choice : List.of(Introduction.AMULET, Introduction.TEACHER, Introduction.GUARANTOR)) {
            var id = UUID.randomUUID();
            var store = f.store(id);
            var gate = store.read();
            var hearth = store.introduce(gate, choice);
            refuses(h, () -> store.introduce(gate, Introduction.GUARANTOR));
            refuses(h, () -> store.advance(hearth, Step.FAREWELL, 6));
            refuses(h, () -> store.claimMeal(hearth, 6));
            boolean kin = choice != Introduction.GUARANTOR;
            h.assertTrue(hearth.recognized() == kin && !hearth.canReport(), "Wrong kin branch");
            refuses(h, () -> store.report(hearth));
            var night = store.advance(hearth, Step.OVERNIGHT, 6);
            refuses(h, () -> store.report(night));
            h.assertTrue(night.mealDay() == 6 && !night.canMeal(6), "Did not count first supper");
            refuses(h, () -> store.claimMeal(night, 6));
            refuses(h, () -> store.advance(night, Step.TRAVEL, 6));
            var farewell = store.advance(night, Step.FAREWELL, 6);
            refuses(h, () -> store.claimBlade(farewell));
            refuses(h, () -> store.report(farewell));
            var left = store.advance(farewell, Step.TRAVEL, 6);
            // No inventory reservation -> the caller leaves the blade pending and can return later.
            var reopened = f.store(id);
            h.assertTrue(left.equals(reopened.read()) && left.canClaimBlade(), "Pending gift lost on reopen");
            h.assertTrue(left.canReport() == kin, "Farewell did not preserve the answer");
            if (!kin) refuses(h, () -> reopened.report(left));
            // Test both orders: news before blade and blade before news.
            var pending = choice == Introduction.AMULET ? reopened.report(left) : left;
            var blade = reopened.claimBlade(pending);
            refuses(h, () -> reopened.claimBlade(pending));
            refuses(h, () -> reopened.claimBlade(blade));
            var done = choice == Introduction.TEACHER ? reopened.report(blade) : blade;
            refuses(h, () -> reopened.report(done));
            refuses(h, () -> reopened.claimMeal(done, 5));
            var lunch = reopened.claimMeal(done, 7);
            refuses(h, () -> reopened.claimMeal(done, 8));
            refuses(h, () -> reopened.claimMeal(lunch, 7));
            var latest = store.read();
            h.assertTrue(lunch.equals(latest) && latest.bladeClaimed() && latest.reported() == kin
                    && latest.introduction() == choice && latest.canMeal(8)
                    && !latest.canClaimBlade() && !latest.canReport(), "Mixed rewards or rewritten introduction");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdLaterRecognitionPreservesSceneAndAllClaims(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        for (var answer : List.of(Introduction.AMULET, Introduction.TEACHER)) {
            for (var stage : List.of(Step.HEARTH, Step.OVERNIGHT, Step.FAREWELL, Step.TRAVEL)) {
                var store = f.store(UUID.randomUUID());
                var gate = store.read();
                refuses(h, () -> store.recognizeLater(gate, Introduction.AMULET));
                var hearth = store.introduce(gate, Introduction.GUARANTOR);
                refuses(h, () -> store.recognizeLater(hearth, Introduction.NONE));
                refuses(h, () -> store.recognizeLater(hearth, Introduction.GUARANTOR));
                var before = hearth;
                if (stage != Step.HEARTH) before = store.advance(before, Step.OVERNIGHT, 4);
                if (stage == Step.FAREWELL || stage == Step.TRAVEL) before = store.advance(before, Step.FAREWELL, 4);
                if (stage == Step.TRAVEL) {
                    var offered = store.advance(before, Step.TRAVEL, 4);
                    refuses(h, () -> store.recognizeLater(offered, Introduction.AMULET));
                    var awarded = store.claimBlade(offered);
                    before = store.claimMeal(awarded, 5);
                    refuses(h, () -> store.recognizeLater(offered, Introduction.TEACHER));
                    refuses(h, () -> store.recognizeLater(awarded, Introduction.AMULET));
                    h.assertTrue(store.read().equals(before), "Old dialogue reverted a reward");
                }
                var prior = before;
                if (stage != Step.TRAVEL) {
                    refuses(h, () -> store.recognizeLater(prior, Introduction.AMULET));
                    refuses(h, () -> store.recognizeLater(prior, Introduction.TEACHER));
                    h.assertValueEqual(store.read(), prior, "No introduction can interrupt the meal or farewell");
                    continue;
                }
                var updated = store.recognizeLater(prior, answer);
                h.assertTrue(updated.equals(f.store(prior.player()).read()) && updated.step() == stage
                        && updated.recognized() && updated.introduction() == answer
                        && updated.mealDay() == prior.mealDay() && updated.bladeClaimed() == prior.bladeClaimed()
                        && updated.reported() == prior.reported() && updated.canReport() == (stage == Step.TRAVEL),
                        "Recognition lost the checkpoint or granted early news");
                refuses(h, () -> store.recognizeLater(prior, answer));
                refuses(h, () -> store.recognizeLater(updated, Introduction.AMULET));
                refuses(h, () -> store.recognizeLater(updated, Introduction.TEACHER));
                if (stage == Step.TRAVEL) {
                    var told = store.report(updated);
                    refuses(h, () -> store.report(told));
                    refuses(h, () -> store.claimBlade(told));
                    refuses(h, () -> store.claimMeal(told, 5));
                    refuses(h, () -> store.recognizeLater(told, Introduction.TEACHER));
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdNoLeaderTransferOrReplayedGroupChoices(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var late = UUID.randomUUID();
        var host = f.store(f.owner);
        var guest = f.store(late);
        var all = new FirstFireProgress.Store(f.data, f.opened, late);
        all.advance(f.walk(late), FirstFireProgress.Step.VILLAGE);
        h.assertTrue(guest.admits(f.ticket(late).arrive(), null, Access.VILLAGE),
                "Late player needed an opening roster slot");
        h.assertFalse(guest.admits(f.ticket(f.owner).arrive(), null, Access.VILLAGE), "Leader's ticket leaked");
        var old = host.read();
        refuses(h, () -> guest.introduce(old, Introduction.TEACHER));
        h.assertTrue(Files.notExists(guest.file()), "Wrong owner created a record");
        var a = host.introduce(old, Introduction.AMULET);
        var b = guest.introduce(guest.read(), Introduction.GUARANTOR);
        refuses(h, () -> guest.advance(a, Step.OVERNIGHT, 1));
        var night = host.advance(a, Step.OVERNIGHT, 2);
        refuses(h, () -> host.advance(a, Step.OVERNIGHT, 2));
        h.assertTrue(night.recognized() && !night.canReport() && b.equals(guest.read()),
                "Stale speaker or group action changed another player's history");
        var bytes = Files.readAllBytes(host.file());
        for (var other : List.of(f.foreign(UUID.randomUUID(), f.batch), f.foreign(f.world, UUID.randomUUID()))) {
            var invalid = other.store(f.owner);
            refuses(h, invalid::read);
            refuses(h, () -> invalid.advance(night, Step.FAREWELL, 3));
            h.assertFalse(invalid.admits(f.ticket(f.owner).arrive(), null, Access.VILLAGE), "Foreign visit");
        }
        h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(host.file())), "Foreign write overwrote the owner");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdSplitFirstReturnRequiresSettledTickets(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var store = f.store(f.owner);
        var fire = new FirstFireProgress.Store(f.data, f.opened, f.owner);
        fire.advance(f.walk(f.owner), FirstFireProgress.Step.VILLAGE);
        var trip = f.ticket(f.owner);
        var pass = trip.arrive();
        var home = new Spot(Level.NETHER, trip.home().feet(), 15, 5);
        var field = new Spot(Level.OVERWORLD, trip.home().feet(), 0, 0);
        var camp = new Spot(Level.OVERWORLD, trip.to().feet(), 180, 0);
        var before = new ChapterOrigin.Store(f.data, new DemonLedger.Snapshot(f.opened.identity(), f.opened.atlas(), null), f.owner);
        var prepared = new ChapterOrigin(f.world, f.batch, f.owner, Stage.PREPARED, home, home, field, null, null);
        before.write(null, prepared);
        var gathered = prepared.changed(Stage.GATHERED, null, null);
        before.write(prepared, gathered);
        h.assertTrue(store.admits(pass, gathered, Access.VILLAGE), "Gathered player cannot visit");
        var origins = new ChapterOrigin.Store(f.data, f.opened, f.owner);
        var journal = new ChapterReturnService.Journal(origins);
        var returning = gathered.changed(Stage.RETURNING, camp, home);
        origins.write(gathered, returning);
        var pending = journal.start(returning, journal.load(returning), pass);
        var returned = returning.changed(Stage.HOME, camp, home);
        origins.write(returning, returned);
        h.assertFalse(store.admits(pass, returned, Access.VILLAGE), "Old camp ticket survived origin HOME");
        h.assertFalse(store.admits(pending.settled(), returned, Access.REPORT), "Unsealed first return");
        journal.write(returned, pending, new ChapterReturnService.Proof(ChapterReturnService.Kind.DONE,
                pending.operation(), pass, camp, home));
        h.assertTrue(store.admits(pending.settled(), returned, Access.REPORT), "Settled home rejected");
        h.assertFalse(store.admits(pass, returned, Access.VILLAGE), "Replayed old camp operation");
        var revisit = VoyagePass.intent(f.opened, f.owner, pending.settled(), trip.home(), trip.to(), true).arrive();
        h.assertTrue(store.admits(revisit, returned, Access.VILLAGE), "Fresh revisit rejected");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdProgress")
    public static void migurdRejectsDamagedRecordsWithoutRepair(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var store = f.store(f.owner);
        var valid = store.introduce(store.read(), Introduction.GUARANTOR);
        var canonical = DemonLedger.read(store.file());
        for (int i = 0; i < 15; i++) {
            var tag = canonical.copy();
            switch (i) {
                case 0 -> tag.putInt("format", 2);
                case 1 -> tag.putLong("format", 1);
                case 2 -> tag.remove("batch");
                case 3 -> tag.putUUID("player", UUID.randomUUID());
                case 4 -> tag.putString("step", "GATE");
                case 5 -> tag.putString("step", "UNKNOWN");
                case 6 -> tag.putString("introduction", "NONE");
                case 7 -> tag.putBoolean("reported", true);
                case 8 -> tag.putBoolean("blade_claimed", true);
                case 9 -> tag.putLong("meal_day", 5);
                case 10 -> tag.putInt("meal_day", -1);
                case 11 -> tag.remove("reported");
                case 12 -> tag.putByte("reported", (byte) 2);
                case 13 -> tag.putString("unexpected", "identity");
                case 14 -> {
                    tag.putString("introduction", "TEACHER");
                    tag.putBoolean("reported", true);
                }
            }
            var root = new CompoundTag();
            root.put("data", tag);
            NbtIo.writeCompressed(root, store.file());
            preserve(h, store, valid);
        }
        Files.write(store.file(), new byte[]{0x1f, (byte) 0x8b});
        preserve(h, store, valid);
        h.succeed();
    }

    private static void preserve(GameTestHelper h, Store store, MigurdProgress before) throws IOException {
        byte[] damaged = Files.readAllBytes(store.file());
        refuses(h, store::read);
        refuses(h, () -> store.advance(before, Step.OVERNIGHT, 1));
        h.assertTrue(Arrays.equals(damaged, Files.readAllBytes(store.file())), "Damaged record overwritten");
    }

    @FunctionalInterface private interface Attempt { void run() throws IOException; }
    private static void refuses(GameTestHelper h, Attempt operation) {
        try { operation.run(); }
        catch (IOException expected) { return; }
        h.fail("Unexpected Migurd acceptance");
    }

    private record Fixture(Path data, UUID owner, UUID world, UUID batch, DemonLedger.Snapshot opened) {
        static Fixture open(GameTestHelper h) throws IOException {
            var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            var data = Files.createTempDirectory(root, "migurd-progress-").resolve("data");
            return snapshot(data, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new DemonAtlas(SEED));
        }

        Fixture foreign(UUID world, UUID batch) {
            return snapshot(data, owner, world, batch, opened.atlas());
        }

        private static Fixture snapshot(Path data, UUID owner, UUID world, UUID batch, DemonAtlas atlas) {
            var id = new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                    new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
            var mark = atlas.marks().getFirst();
            var group = new DemonLedger.Departure(batch, owner, false, List.of(owner),
                    new BlockPos(mark.x(), 75, mark.z()));
            return new Fixture(data, owner, world, batch, new DemonLedger.Snapshot(id, atlas, group));
        }

        Store store(UUID who) { return new Store(data, opened, who); }

        VoyagePass ticket(UUID who) {
            return VoyagePass.intent(opened, who, null, VoyagePass.Place.at(opened.identity().home(), 0),
                    VoyagePass.Place.at(opened.departure().landing(), 180), true);
        }

        FirstFireProgress walk(UUID who) throws IOException {
            var fire = new FirstFireProgress.Store(data, opened, who);
            var p = fire.read();
            for (var next : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                    FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                    FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED))
                p = fire.advance(p, next);
            return p;
        }
    }
}
