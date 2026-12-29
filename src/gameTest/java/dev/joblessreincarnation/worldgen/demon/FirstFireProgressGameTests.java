package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Store;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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
public final class FirstFireProgressGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID LATE = UUID.nameUUIDFromBytes("OfflinePlayer:Fire04".getBytes(StandardCharsets.UTF_8));

    @GameTest(template = "empty", batch = "firstFire04")
    public static void fireGraphBothOrdersAndTerminal(GameTestHelper h) {
        var edges = Set.of("NEW/ASK_FIRST", "NEW/WAKE_FIRST",
                "ASK_FIRST/CALM_AFTER_ASK", "WAKE_FIRST/NAME_AFTER_WAKE",
                "CALM_AFTER_ASK/FRIENDS", "NAME_AFTER_WAKE/FRIENDS", "FRIENDS/READY",
                "READY/TRAVELLING", "TRAVELLING/WARNED", "WARNED/CLEARED", "CLEARED/VILLAGE");
        h.assertTrue(Step.values().length == 11, "Unexpected fire stage");
        for (Step from : Step.values()) {
            for (Step to : Step.values()) {
                String pair = from.name() + "/" + to.name();
                h.assertTrue(from.canAdvanceTo(to) == edges.contains(pair), pair);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "firstFire04")
    public static void fireBothBranchesReopenAndRejectReplay(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        for (boolean askFirst : new boolean[]{true, false}) {
            var id = askFirst ? f.witness : LATE;
            var store = f.store(id);
            var current = store.read();
            h.assertTrue(current.step() == Step.NEW && Files.notExists(store.file()), "Read initialized a missing file");
            refuses(h, () -> store.advance(store.read(), Step.READY));
            h.assertTrue(Files.notExists(store.file()), "Illegal choice created a record");
            var first = askFirst ? Step.ASK_FIRST : Step.WAKE_FIRST;
            var second = askFirst ? Step.CALM_AFTER_ASK : Step.NAME_AFTER_WAKE;
            for (var next : List.of(first, second, Step.FRIENDS, Step.READY, Step.TRAVELLING,
                    Step.WARNED, Step.CLEARED, Step.VILLAGE)) {
                var old = current;
                current = f.store(id).advance(old, next);
                h.assertTrue(current.step() == next && current.equals(f.store(id).read()), "Restart lost " + next);
                var bytes = Files.readAllBytes(store.file());
                refuses(h, () -> store.advance(old, next));
                if (next == first) refuses(h, () -> store.advance(old, askFirst ? Step.WAKE_FIRST : Step.ASK_FIRST));
                h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(store.file())), "Replay changed " + next);
            }
            refuses(h, () -> store.advance(store.read(), Step.NEW));
            if (askFirst) h.assertTrue(f.store(LATE).read().step() == Step.NEW, "Shared actor granted another player credit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "firstFire04")
    public static void fireOldOpenLateVisitAndRoundTrip(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var store = f.store(LATE);
        var trip = f.trip(LATE);
        h.assertFalse(f.opened().departure().roster().contains(LATE), "Fixture must be a late visitor");
        h.assertFalse(store.admits(null, null), "No ticket");
        h.assertFalse(store.admits(trip, null), "No ACK");
        var visit = trip.arrive();
        h.assertTrue(store.admits(visit, null), "A normal visitor does not need a dream or a chapter origin");
        var intro = store.advance(store.read(), Step.WAKE_FIRST);
        var back = VoyagePass.intent(f.opened(), LATE, visit, trip.to(), trip.home(), false);
        h.assertFalse(store.admits(back, null), "Pending return is still visited");
        h.assertFalse(store.admits(back.arrive(), null), "Already home");
        var again = VoyagePass.intent(f.opened(), LATE, back.arrive(), trip.home(), trip.to(), true);
        h.assertFalse(store.admits(again, null), "A later outbound ticket also has visited=true");
        h.assertTrue(store.admits(again.arrive(), null) && intro.equals(f.store(LATE).read()),
                "A new operation lost personal progress");
        h.assertTrue(Files.notExists(f.data.resolve("jobless_first_arrival")), "Late arrival invented a dream");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "firstFire04")
    public static void firePersonalWorldBatchAndTicketIsolation(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var mine = f.store(f.witness);
        var guest = f.store(LATE);
        var pass = f.trip(f.witness).arrive();
        var initial = mine.read();
        refuses(h, () -> guest.advance(initial, Step.ASK_FIRST));
        h.assertFalse(guest.admits(pass, null), "Another visitor used my ticket");
        h.assertTrue(Files.notExists(guest.file()), "Wrong player created a record");
        mine.advance(initial, Step.ASK_FIRST);
        var bytes = Files.readAllBytes(mine.file());
        for (var alien : List.of(new Fixture(f.data, UUID.randomUUID(), f.batch, f.witness),
                new Fixture(f.data, f.world, UUID.randomUUID(), f.witness))) {
            var other = alien.store(f.witness);
            refuses(h, other::read);
            h.assertFalse(other.admits(pass, null), "Different save or batch accepted a real ticket");
            refuses(h, () -> other.advance(mine.read(), Step.CALM_AFTER_ASK));
        }
        h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(mine.file())), "Original was modified");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "firstFire04")
    public static void fireFirstReturnSplitCommitNeverReusesOldTicket(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var mine = f.store(f.witness);
        var trip = f.trip(f.witness);
        var pass = trip.arrive();
        var pos = trip.home();
        var home = new Spot(Level.NETHER, pos.feet(), 15, 5);
        var field = new Spot(Level.OVERWORLD, pos.feet(), 0, 0);
        var camp = new Spot(Level.OVERWORLD, trip.to().feet(), 180, 0);
        var reserved = new ChapterOrigin(f.world, f.batch, f.witness, Stage.PREPARED, home, home, field, null, null);
        var before = new ChapterOrigin.Store(f.data, new DemonLedger.Snapshot(f.opened().identity(), f.opened().atlas(), null), f.witness);
        before.write(null, reserved);
        h.assertFalse(mine.admits(pass, reserved), "A preparation is not a visit");
        var gathered = reserved.changed(Stage.GATHERED, null, null);
        before.write(reserved, gathered);
        h.assertTrue(mine.admits(pass, gathered), "A real participant keeps the original return address");
        var origins = new ChapterOrigin.Store(f.data, f.opened(), f.witness);
        var journal = new ChapterReturnService.Journal(origins);
        var returning = gathered.changed(Stage.RETURNING, camp, home);
        origins.write(gathered, returning);
        var proof = journal.start(returning, journal.load(returning), pass);
        h.assertFalse(mine.admits(pass, origins.read()), "Deferred return after disconnect");
        var returned = returning.changed(Stage.HOME, camp, home);
        origins.write(returning, returned);
        h.assertFalse(mine.admits(pass, returned), "HOME before closing the pass must not count as present");
        journal.write(returned, proof, new ChapterReturnService.Proof(ChapterReturnService.Kind.DONE,
                proof.operation(), pass, camp, home));
        h.assertFalse(mine.admits(pass, returned), "Settled operation replayed its old AT_CAMP ticket");
        var revisit = VoyagePass.intent(f.opened(), f.witness, proof.settled(), trip.home(), trip.to(), true).arrive();
        h.assertTrue(mine.admits(revisit, origins.read()), "Settled trip blocked a later visit");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "firstFire04")
    public static void fireUnreadableCheckpointIsNotNew(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var s = f.store(LATE);
        s.advance(s.read(), Step.ASK_FIRST);
        var canonical = DemonLedger.read(s.file());
        for (int i = 0; i < 8; i++) {
            var tag = canonical.copy();
            switch (i) {
                case 0 -> tag.putInt("format", 2);
                case 1 -> tag.putLong("format", 1L);
                case 2 -> tag.putString("step", "SOMEDAY");
                case 3 -> tag.putString("step", "NEW");
                case 4 -> tag.remove("player");
                case 5 -> tag.putUUID("player", f.witness);
                case 6 -> tag.putBoolean("extra", true);
                case 7 -> tag.remove("batch");
            }
            var root = new CompoundTag();
            root.put("data", tag);
            NbtIo.writeCompressed(root, s.file());
            preserve(h, s);
        }
        Files.write(s.file(), new byte[]{0x1f, (byte) 0x8b});
        preserve(h, s);
        h.succeed();
    }

    private static void preserve(GameTestHelper h, Store s) throws IOException {
        var bytes = Files.readAllBytes(s.file());
        refuses(h, s::read);
        var previous = new FirstFireProgress(s.opened().identity().world(), s.opened().departure().id(), s.player(), Step.ASK_FIRST);
        refuses(h, () -> s.advance(previous, Step.CALM_AFTER_ASK));
        h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(s.file())), "Bad record overwritten");
    }

    @FunctionalInterface private interface Attempt { void run() throws IOException; }
    private static void refuses(GameTestHelper h, Attempt attempt) {
        try { attempt.run(); }
        catch (IOException expected) { return; }
        h.fail("Unexpected first-fire acceptance");
    }

    private record Fixture(Path data, UUID world, UUID batch, UUID witness) {
        static Fixture open(GameTestHelper h) throws IOException {
            var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            return new Fixture(Files.createTempDirectory(root, "first-fire-04-").resolve("data"),
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        }

        DemonLedger.Snapshot opened() {
            var atlas = new DemonAtlas(SEED);
            var id = new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                    new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
            var mark = atlas.marks().getFirst();
            var departure = new DemonLedger.Departure(batch, witness, false, List.of(witness),
                    new BlockPos(mark.x(), 75, mark.z()));
            return new DemonLedger.Snapshot(id, atlas, departure);
        }

        Store store(UUID id) { return new Store(data, opened(), id); }

        VoyagePass trip(UUID id) {
            var d = opened();
            return VoyagePass.intent(d, id, null, VoyagePass.Place.at(d.identity().home(), 0),
                    VoyagePass.Place.at(d.departure().landing(), 180), true);
        }
    }
}
