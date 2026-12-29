package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.CampLessonProbe;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Recovery;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Store;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterOriginGameTests {
    private static final long SEED = 945601272413284209L;
    private static final Spot FROM = new Spot(Level.NETHER, new Vec3(14.125, 68.25, 28.75), -49.5F, 20F);
    private static final Spot SAFE = new Spot(Level.NETHER, new Vec3(15.5, 69, 28.5), -49.5F, 20F);
    private static final Spot FIELD = new Spot(Level.OVERWORLD, new Vec3(222.5, 76, -699.5), 180, 0);
    private static final Spot CAMP = new Spot(Level.OVERWORLD, new Vec3(-9045.5, 72, 8080.5), 90, 0);

    @GameTest(template = "empty", batch = "chapterOrigin04")
    public static void chapterOriginUnmovedCanCancelAfterReopen(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var s = f.sealed();
        h.assertTrue(s.read() == null && Files.notExists(s.file()), "No side file for a late arrival");
        var first = f.prepared();
        s.write(null, first);
        var old = f.sealed().read();
        h.assertTrue(old.equals(first) && old.classify(FROM) == Recovery.UNMOVED, "Prepared save lost original feet");
        h.assertTrue(old.classify(new Spot(Level.OVERWORLD, FROM.feet(), 0, 0)) == Recovery.ELSEWHERE,
                "Equal coordinates in another dimension are not the original");
        var canceled = old.changed(Stage.HOME, null, null);
        f.sealed().write(old, canceled);
        h.assertTrue(f.sealed().read().classify(FROM) == Recovery.NONE, "Cancellation did not persist");
        refuses(h, () -> s.write(canceled, first));
        var next = new ChapterOrigin(first.world(), UUID.randomUUID(), first.player(), Stage.PREPARED, FROM, SAFE, FIELD, null, null);
        s.write(canceled, next);
        refuses(h, () -> s.write(first, canceled));
        h.assertTrue(f.sealed().read().equals(next), "A late callback canceled a different attempt");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterOrigin04")
    public static void chapterOriginAbortBeforeOrAfterGatherAck(GameTestHelper h) throws IOException {
        for (boolean confirmed : new boolean[]{false, true}) {
            var f = Fixture.create(h);
            var old = f.prepared();
            f.sealed().write(null, old);
            if (confirmed) f.sealed().write(old, old.changed(Stage.GATHERED, null, null));
            var atField = f.sealed().read();
            h.assertTrue(atField.classify(FIELD) == Recovery.AT_FIELD, "Field was not recognized");
            var returning = atField.changed(Stage.RETURNING, FIELD, SAFE);
            f.sealed().write(atField, returning);
            var pending = f.sealed().read();
            h.assertTrue(pending.classify(FIELD) == Recovery.RETRY_RETURN, "Rollback intent not recoverable");
            h.assertTrue(pending.classify(SAFE) == Recovery.AT_DESTINATION, "Rollback landing not recoverable");
            f.sealed().write(pending, pending.changed(Stage.HOME, FIELD, SAFE));
            h.assertFalse(f.sealed().read().pending(), "Rollback did not settle");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterOrigin04")
    public static void chapterOriginOpeningRequiresMatchingRosterAndBatch(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var old = f.prepared();
        f.sealed().write(null, old);
        refuses(h, () -> f.open(f.batch, f.player).read());
        f.sealed().write(old, old.changed(Stage.GATHERED, null, null));
        var bytes = Files.readAllBytes(f.sealed().file());
        refuses(h, () -> f.open(UUID.randomUUID(), f.player).read());
        refuses(h, () -> f.open(f.batch, UUID.randomUUID()).read());
        var other = new Fixture(f.data, UUID.randomUUID(), f.batch, f.player);
        refuses(h, () -> other.sealed().read());
        h.assertTrue(Arrays.equals(bytes, Files.readAllBytes(f.sealed().file())), "Foreign read rewrote the origin");
        h.assertTrue(f.open(f.batch, f.player).read().stage() == Stage.GATHERED, "Valid participant rejected");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterOrigin04")
    public static void chapterOriginReturnKeepsOriginalAcrossRetries(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var old = f.prepared();
        f.sealed().write(null, old);
        var gathered = old.changed(Stage.GATHERED, null, null);
        f.sealed().write(old, gathered);
        var s = f.open(f.batch, f.player);
        var pass = f.data.resolve("jobless_voyage").resolve(f.player + ".dat");
        var outbound = VoyagePass.intent(s.snapshot(), f.player, null, VoyagePass.Place.at(BlockPos.containing(FIELD.feet()), 180),
                VoyagePass.Place.at(BlockPos.containing(CAMP.feet()), 90), true);
        DemonLedger.publish(pass, null, outbound.arrive().save());
        var untouched = Files.readAllBytes(pass);
        var first = gathered.changed(Stage.RETURNING, CAMP, SAFE);
        s.write(gathered, first);
        var home = new Spot(Level.OVERWORLD, s.snapshot().identity().home().getBottomCenter(), FROM.yaw(), FROM.pitch());
        var retry = first.changed(Stage.RETURNING, CAMP, home);
        f.open(f.batch, f.player).write(first, retry);
        refuses(h, () -> s.write(first, first.changed(Stage.HOME, CAMP, SAFE)));
        var actual = f.open(f.batch, f.player).read();
        h.assertTrue(actual.classify(CAMP) == Recovery.RETRY_RETURN && actual.classify(SAFE) == Recovery.ELSEWHERE
                && actual.classify(home) == Recovery.AT_DESTINATION, "Wrong retry endpoint");
        h.assertTrue(actual.source().equals(FROM) && actual.safe().equals(SAFE), "Retargeting destroyed the original");
        refuses(h, () -> s.write(retry, retry.changed(Stage.HOME, CAMP, SAFE)));
        var done = retry.changed(Stage.HOME, CAMP, home);
        s.write(retry, done);
        f.open(f.batch, f.player).write(done, done);
        refuses(h, () -> s.write(done, retry));
        h.assertTrue(Arrays.equals(untouched, Files.readAllBytes(pass)), "The old voyage pass was modified");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterOrigin04")
    public static void chapterOriginRejectsNonCanonicalRecords(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var s = f.sealed();
        for (int kind = 0; kind < 6; kind++) {
            var data = f.prepared().save();
            switch (kind) {
                case 0 -> data.putInt("format", 2);
                case 1 -> data.putBoolean("extra", true);
                case 2 -> data.putUUID("player", UUID.randomUUID());
                case 3 -> data.getCompound("safe").putDouble("z", Double.NaN);
                case 4 -> data.getCompound("field").putString("dimension", "minecraft:the_nether");
                case 5 -> data.getCompound("source").putDouble("yaw", FROM.yaw());
            }
            // A deliberately malformed value (especially NaN) cannot pass the real writer's
            // staged round-trip. Supply the corrupt file directly to test its reader instead.
            Files.createDirectories(s.file().getParent());
            var raw = new net.minecraft.nbt.CompoundTag();
            raw.put("data", data);
            net.minecraft.nbt.NbtIo.writeCompressed(raw, s.file());
            var before = Files.readAllBytes(s.file());
            refuses(h, s::read);
            refuses(h, () -> s.write(null, f.prepared()));
            h.assertTrue(Arrays.equals(before, Files.readAllBytes(s.file())), "Malformed origin overwritten");
        }
        h.succeed();
    }

    private static final TicketType<UUID> SUPPORT = TicketType.create("jr_origin_test", UUID::compareTo, 140);

    @GameTest(template = "empty", batch = "chapterOrigin04", timeoutTicks = 140)
    public static void chapterOriginLoadedSupportAndObstruction(GameTestHelper h) {
        var level = h.getLevel();
        var at = new BlockPos(2, 2, 2);
        // The test-cell chunk is kept ticking by the harness. Its neighbours may be cold when
        // the generated structure straddles a chunk edge. Warm the same halo as the real lease.
        var absolute = h.absolutePos(at);
        var chunk = new ChunkPos(absolute);
        var ticket = UUID.randomUUID();
        level.getChunkSource().addRegionTicket(SUPPORT, chunk, 3, ticket, false);
        h.onEachTick(() -> {
            for (int x = (absolute.getX() - 4) >> 4; x <= (absolute.getX() + 4) >> 4; x++) {
                for (int z = (absolute.getZ() - 4) >> 4; z <= (absolute.getZ() + 4) >> 4; z++) {
                    if (level.getChunkSource().getChunkNow(x, z) == null || !level.areEntitiesLoaded(ChunkPos.asLong(x, z))
                            || !level.isPositionEntityTicking(new BlockPos(x << 4, absolute.getY(), z << 4))) return;
                }
            }
            try { checkLanding(h, at); }
            finally { level.getChunkSource().removeRegionTicket(SUPPORT, chunk, 3, ticket, false); }
        });
    }

    private static void checkLanding(GameTestHelper h, BlockPos at) {
        var level = h.getLevel();
        var feet = h.absolutePos(at).getBottomCenter();
        h.setBlock(at, Blocks.AIR);
        h.setBlock(at.above(), Blocks.AIR);
        h.setBlock(at.below(), Blocks.STONE);
        try (var p = new CampLessonProbe(level, feet)) {
            var exact = Spot.of(p);
            h.assertTrue(ChapterLanding.safe(level, p, exact), "Dry clear landing rejected");
            h.setBlock(at.above(), Blocks.STONE);
            h.assertFalse(ChapterLanding.safe(level, p, exact), "Blocked head accepted");
            h.setBlock(at.above(), Blocks.AIR);
            h.setBlock(at.below(), Blocks.MAGMA_BLOCK);
            h.assertFalse(ChapterLanding.safe(level, p, exact), "Magma accepted");
            h.setBlock(at.below(), Blocks.DIRT_PATH);
            var path = new Spot(level.dimension(), feet.add(0, -1.0 / 16, 0), exact.yaw(), exact.pitch());
            h.assertTrue(ChapterLanding.safe(level, p, path), "Path feet were rounded to the wrong height");
            h.assertFalse(ChapterLanding.safe(level, p, exact), "Floating one sixteenth above a path");
            var other = level.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER;
            h.assertFalse(ChapterLanding.safe(level, p, new Spot(other, path.feet(), 0, 0)), "Wrong level");
        }
        h.succeed();
    }

    @FunctionalInterface private interface Attempt { void run() throws IOException; }
    private static void refuses(GameTestHelper h, Attempt attempt) {
        try { attempt.run(); }
        catch (IOException expected) { return; }
        h.fail("Invalid origin transition accepted");
    }

    private record Fixture(Path data, UUID world, UUID batch, UUID player) {
        static Fixture create(GameTestHelper h) throws IOException {
            var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            var data = Files.createTempDirectory(root, "chapter-origin-04-").resolve("data");
            return new Fixture(data, UUID.randomUUID(), UUID.randomUUID(),
                    UUID.nameUUIDFromBytes("offline04".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        ChapterOrigin prepared() {
            return new ChapterOrigin(world, batch, player, Stage.PREPARED, FROM, SAFE, FIELD, null, null);
        }
        Store sealed() { return new Store(data, snapshot(null), player); }
        Store open(UUID opening, UUID participant) {
            var mark = new DemonAtlas(SEED).marks().getFirst();
            var departure = new DemonLedger.Departure(opening, participant, false, List.of(participant),
                    new BlockPos(mark.x(), 75, mark.z()));
            return new Store(data, snapshot(departure), player);
        }
        DemonLedger.Snapshot snapshot(DemonLedger.Departure departure) {
            var id = new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                    new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
            return new DemonLedger.Snapshot(id, new DemonAtlas(SEED), departure);
        }
    }
}
