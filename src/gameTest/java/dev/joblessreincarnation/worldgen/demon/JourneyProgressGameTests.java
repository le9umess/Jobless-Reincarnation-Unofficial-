package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Opening;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Step;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Store;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Access;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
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
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyProgressGameTests {
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty", batch = "journeyProgress")
    public static void journeyRequiresPersonalFarewellAndOnlyWritesItsOwnFile(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var id = f.owner;
        var village = f.village(id);
        var journey = new Store(village, Access.VILLAGE);
        var diary = new Store(village, Access.READ);
        var trip = f.outbound(id);
        var camp = trip.arrive();
        var ticket = f.data.resolve("jobless_voyage").resolve(id + ".dat");
        DemonLedger.publish(ticket, null, camp.save());
        h.assertFalse(village.admits(camp, null, Access.VILLAGE), "No village visit yet");
        var fire = f.arrive(id);
        h.assertTrue(village.admits(camp, null, Access.VILLAGE), "Solo visitor without gathering proof rejected");
        var fake = new JourneyProgress(f.world, f.batch, id, Step.SCOUT, Opening.NONE, false);
        refuses(h, diary::read);
        refuses(h, () -> journey.clear(fake, Opening.PLAYER));
        var hearth = village.introduce(village.read(), Introduction.GUARANTOR);
        refuses(h, diary::read);
        var night = village.advance(hearth, MigurdProgress.Step.OVERNIGHT, 3);
        refuses(h, journey::read);
        var farewell = village.advance(night, MigurdProgress.Step.FAREWELL, 3);
        refuses(h, () -> journey.clear(fake, Opening.PEACEFUL));
        village.advance(farewell, MigurdProgress.Step.TRAVEL, 3);
        var oldTicket = Files.readAllBytes(ticket);
        var oldFire = Files.readAllBytes(fire.file());
        var oldVillage = Files.readAllBytes(village.file());
        var scout = diary.read();
        h.assertTrue(scout.equals(fake) && Files.notExists(journey.file().getParent()), "Reading created a file");
        var home = VoyagePass.intent(f.opened, id, camp, trip.to(), trip.home(), false).arrive();
        h.assertTrue(village.admits(home, null, Access.READ) && !village.admits(home, null, Access.VILLAGE),
                "Home pass must only admit diary reads");
        refuses(h, () -> diary.clear(scout, Opening.ERIS));
        h.assertTrue(Files.notExists(journey.file()), "A read-only visit committed the encounter");
        var result = journey.clear(scout, Opening.PLAYER);
        h.assertTrue(result.equals(diary.read()), "Home reader lost the current milestone");
        refuses(h, () -> diary.claimMeat(result));
        refuses(h, () -> diary.advance(result, Step.MEAL));
        h.assertTrue(journey.read().equals(result) && Arrays.equals(oldTicket, Files.readAllBytes(ticket))
                && Arrays.equals(oldFire, Files.readAllBytes(fire.file()))
                && Arrays.equals(oldVillage, Files.readAllBytes(village.file())), "Unrelated save data changed");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyProgress")
    public static void journeyAllOpeningsKeepMeatAndStopAtTheLastPage(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var path = List.of(Step.CAMP, Step.MEAL, Step.SPEAR, Step.CLIMB, Step.VIEWED, Step.COMPLETE);
        for (var result : List.of(Opening.PLAYER, Opening.ERIS, Opening.PEACEFUL)) {
            var who = UUID.randomUUID();
            var store = f.afterFarewell(who);
            var scout = store.read();
            refuses(h, () -> store.clear(scout, Opening.NONE));
            refuses(h, () -> store.clear(scout, null));
            refuses(h, () -> store.claimMeat(scout));
            for (var next : Step.values()) refuses(h, () -> store.advance(scout, next));
            var camp = store.clear(scout, result);
            refuses(h, () -> store.clear(scout, Opening.PLAYER));
            h.assertTrue(camp.canClaimMeat() && camp.equals(store.read()), "No portion after scout");
            boolean claimed = result != Opening.ERIS; // One traveller cooks their own ingredient.
            if (claimed) {
                store.claimMeat(camp);
                refuses(h, () -> store.claimMeat(camp));
                refuses(h, () -> store.advance(camp, Step.MEAL));
            }
            for (int i = 0; i < path.size(); i++) {
                var reopened = new Store(f.village(who), Access.VILLAGE);
                var at = reopened.read();
                h.assertTrue(at.step() == path.get(i) && at.opening() == result && at.meatClaimed() == claimed,
                        "Reopen corrupted " + result + " / " + path.get(i));
                refuses(h, () -> reopened.clear(at, result));
                if (claimed || i > 0) refuses(h, () -> reopened.claimMeat(at));
                var next = i + 1 == path.size() ? null : path.get(i + 1);
                for (var bad : Step.values())
                    if (bad != next) refuses(h, () -> reopened.advance(at, bad));
                if (next != null) {
                    reopened.advance(at, next);
                    refuses(h, () -> reopened.advance(at, next));
                }
            }
            refuses(h, () -> store.claimMeat(camp));
            h.assertTrue(store.read().step() == Step.COMPLETE && !store.read().canClaimMeat(),
                    "Replaying the camp changed the ending");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyProgress")
    public static void journeyNoCompanionWorldOrBatchSubstitution(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var late = UUID.randomUUID();
        var owner = f.afterFarewell(f.owner);
        var other = f.afterFarewell(late);
        h.assertTrue(other.village().admits(f.outbound(late).arrive(), null, Access.VILLAGE),
                "Late visitor incorrectly requires a roster slot");
        var scout = owner.read();
        refuses(h, () -> other.clear(scout, Opening.PLAYER));
        h.assertTrue(Files.notExists(other.file()), "Leader's choice created a guest record");
        var a = owner.clear(scout, Opening.PLAYER);
        var b = other.clear(other.read(), Opening.ERIS);
        refuses(h, () -> other.claimMeat(a));
        refuses(h, () -> owner.advance(b, Step.MEAL));
        var claimed = owner.claimMeat(a);
        h.assertTrue(other.read().equals(b) && b.canClaimMeat(), "Leader took the guest's portion");
        for (var identity : List.of(f.foreign(UUID.randomUUID(), f.batch), f.foreign(f.world, UUID.randomUUID()))) {
            var alien = new Store(identity.village(f.owner), Access.VILLAGE);
            refuses(h, alien::read);
            refuses(h, () -> alien.advance(claimed, Step.MEAL));
        }
        // A later recognition changes the old record but cannot reset the paid portion.
        var village = owner.village();
        var unpaid = village.read();
        refuses(h, () -> village.recognizeLater(unpaid,Introduction.TEACHER));
        h.assertTrue(owner.read().equals(claimed), "Delayed blade claim cannot reopen the encounter");
        var armed = village.claimBlade(unpaid);
        village.recognizeLater(armed, Introduction.TEACHER);
        h.assertTrue(owner.read().equals(claimed), "Later recognition restarted the encounter");
        refuses(h, () -> owner.claimMeat(claimed));
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyProgress")
    public static void journeyNeverRepairsForeignOrMalformedEvidence(GameTestHelper h) throws IOException {
        var f = Fixture.open(h);
        var store = f.afterFarewell(f.owner);
        var scout = store.read();
        var camp = store.clear(scout, Opening.PEACEFUL);
        var canonical = DemonLedger.read(store.file());
        for (int i = 0; i < 15; i++) {
            var tag = canonical.copy();
            switch (i) {
                case 0 -> tag.putInt("format", 2);
                case 1 -> tag.putLong("format", 1L);
                case 2 -> tag.putUUID("world", UUID.randomUUID());
                case 3 -> tag.putUUID("batch", UUID.randomUUID());
                case 4 -> tag.putUUID("player", UUID.randomUUID());
                case 5 -> tag.remove("opening");
                case 6 -> tag.putString("opening", "NONE");
                case 7 -> tag.putString("opening", "UNKNOWN");
                case 8 -> tag.putString("step", "SCOUT");
                case 9 -> {
                    tag.putString("step", "SCOUT");
                    tag.putString("opening", "NONE");
                }
                case 10 -> tag.putString("step", "FUTURE");
                case 11 -> tag.remove("meat_claimed");
                case 12 -> tag.putInt("meat_claimed", 0);
                case 13 -> tag.putByte("meat_claimed", (byte) 2);
                case 14 -> tag.putInt("extra", 1);
            }
            var root = new CompoundTag();
            root.put("data", tag);
            NbtIo.writeCompressed(root, store.file());
            preserve(h, store, scout, camp);
        }
        Files.write(store.file(), new byte[]{0x1f, (byte) 0x8b});
        preserve(h, store, scout, camp);
        h.succeed();
    }

    private static void preserve(GameTestHelper h, Store store, JourneyProgress scout, JourneyProgress camp) throws IOException {
        var bytes = Files.readAllBytes(store.file());
        refuses(h, store::read);
        refuses(h, () -> store.clear(scout, Opening.PLAYER));
        refuses(h, () -> store.claimMeat(camp));
        h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(store.file())), "Overwrote unsupported data");
    }

    @FunctionalInterface private interface Attempt { void run() throws IOException; }
    private static void refuses(GameTestHelper h, Attempt task) {
        try { task.run(); }
        catch (IOException expected) { return; }
        h.fail("Expected an invalid journey transition to fail");
    }

    private record Fixture(Path data, UUID owner, UUID world, UUID batch, DemonLedger.Snapshot opened) {
        static Fixture open(GameTestHelper h) throws IOException {
            var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            return create(Files.createTempDirectory(root, "journey-progress-").resolve("data"),
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new DemonAtlas(SEED));
        }

        Fixture foreign(UUID world, UUID batch) {
            return create(data, owner, world, batch, opened.atlas());
        }

        private static Fixture create(Path data, UUID owner, UUID world, UUID batch, DemonAtlas atlas) {
            var id = new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                    new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
            var mark = atlas.marks().getFirst();
            var departure = new DemonLedger.Departure(batch, owner, false, List.of(owner),
                    new BlockPos(mark.x(), 75, mark.z()));
            return new Fixture(data, owner, world, batch, new DemonLedger.Snapshot(id, atlas, departure));
        }

        MigurdProgress.Store village(UUID id) { return new MigurdProgress.Store(data, opened, id); }
        VoyagePass outbound(UUID id) {
            return VoyagePass.intent(opened, id, null, VoyagePass.Place.at(opened.identity().home(), 0),
                    VoyagePass.Place.at(opened.departure().landing(), 180), true);
        }

        FirstFireProgress.Store arrive(UUID id) throws IOException {
            var s = new FirstFireProgress.Store(data, opened, id);
            var current = s.read();
            for (var next : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                    FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                    FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED, FirstFireProgress.Step.VILLAGE))
                current = s.advance(current, next);
            return s;
        }

        Store afterFarewell(UUID id) throws IOException {
            arrive(id);
            var v = village(id);
            var hearth = v.introduce(v.read(), Introduction.GUARANTOR);
            var night = v.advance(hearth, MigurdProgress.Step.OVERNIGHT, 4);
            var farewell = v.advance(night, MigurdProgress.Step.FAREWELL, 4);
            v.advance(farewell, MigurdProgress.Step.TRAVEL, 4);
            return new Store(v, Access.VILLAGE);
        }
    }
}
