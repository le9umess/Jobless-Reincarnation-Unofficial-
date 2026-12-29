package dev.joblessreincarnation.worldgen.demon.site;

import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandDiscoveryLedgerGameTests {
    private static final String FILE = IslandDiscoveryData.NAME + ".dat";
    private static final UUID WORLD = new UUID(74, 1);
    private static final UUID OTHER_WORLD = new UUID(74, 2);
    private static final UUID LEGACY_COMPLETE = new UUID(74, 3);
    private static final UUID LEGACY_HALF = new UUID(74, 4);
    private static final UUID NEW_READER = new UUID(74, 5);
    private static final Site OLD_SITE = new Site(1, true, 0, 0, "ruins", new BlockPos(8765, 86, -3084));
    private static final Site NEW_SITE = new Site(1, false, -2, 3, "ruins", new BlockPos(-15370, 93, 23892));
    private static final RegistryAccess REGISTRIES = RegistryAccess.EMPTY;

    @GameTest(template = "empty")
    public static void discoveryPreservesTruncatedAndZeroByteLedgers(GameTestHelper h) throws IOException {
        checkUnreadableLedgers(testParent(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void discoveryPreservesUnknownFormatsAndNonFiles(GameTestHelper h) throws IOException {
        checkUnsupportedLedgers(testParent(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void discoveryRecoversRestoredLedgerOnlyAfterReopeningStorage(GameTestHelper h) throws IOException {
        checkRestoredLedger(testParent(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void discoveryPreservesLegacyOwnersWhileAddingAnotherObservation(GameTestHelper h) throws IOException {
        checkOwners(testParent(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void discoveryCreatesAFormatOneLedgerOnlyWhenAbsent(GameTestHelper h) throws IOException {
        checkMissingLedger(testParent(h));
        h.succeed();
    }

    static void checkUnreadableLedgers(Path parent) throws IOException {
        var clean = Fixture.create(parent);
        byte[] valid = write(clean, legacy(1));
        // Complete gzip signature, but no complete compressed NBT payload.
        refuseUnreadable(Fixture.create(parent), Arrays.copyOf(valid, 14));
        refuseUnreadable(Fixture.create(parent), new byte[0]);
    }

    private static void refuseUnreadable(Fixture fixture, byte[] original) throws IOException {
        Files.write(fixture.file(), original);
        var storage = fixture.open();
        require(fixture.observe(storage) == null, "Unreadable existing file must not authorize a new observation");
        // A first failure must not prime the cache with a writable replacement for a second player.
        require(fixture.observe(storage) == null, "A later observation must stay refused in the same storage");
        finishSave(storage);
        require(Arrays.equals(original, Files.readAllBytes(fixture.file())), "Failed read must preserve exact file bytes");
    }

    static void checkUnsupportedLedgers(Path parent) throws IOException {
        var future = Fixture.create(parent);
        byte[] original = write(future, legacy(2));
        var storage = future.open();
        var handle = future.observe(storage);
        if (handle != null) {
            require(handle.observe(WORLD, NEW_READER, NEW_SITE, Half.FIRST) == Change.UNAVAILABLE,
                    "Unknown readable format must refuse writes");
            require(!handle.isDirty() && !handle.completed(WORLD, LEGACY_COMPLETE, OLD_SITE),
                    "An unrecognized ledger must not be marked dirty or authorize existing craft knowledge");
        }
        finishSave(storage);
        require(Arrays.equals(original, Files.readAllBytes(future.file())), "Preserve unknown format byte for byte");

        var notAFile = Fixture.create(parent);
        Files.createDirectory(notAFile.file());
        Path sentinel = notAFile.file().resolve("sentinel");
        Files.writeString(sentinel, "Keep this directory intact");
        var other = notAFile.open();
        require(notAFile.observe(other) == null, "A same-name directory is not a missing ledger");
        finishSave(other);
        require(Files.isDirectory(notAFile.file()) && Files.readString(sentinel).equals("Keep this directory intact"),
                "Do not replace a non-file at the ledger path");
    }

    static void checkRestoredLedger(Path parent) throws IOException {
        var fixture = Fixture.create(parent);
        byte[] backup = write(fixture, legacy(1));
        Files.write(fixture.file(), Arrays.copyOf(backup, 14));
        var stale = fixture.open();
        require(fixture.observe(stale) == null, "The failed read must be cached by this storage instance");
        Files.write(fixture.file(), backup);
        require(fixture.observe(stale) == null, "A cached null must not initialize over a restored file");
        finishSave(stale);
        require(Arrays.equals(backup, Files.readAllBytes(fixture.file())), "The restored bytes stay untouched");

        var reopened = fixture.open();
        var loaded = fixture.observe(reopened);
        require(loaded != null && loaded.completed(WORLD, LEGACY_COMPLETE, OLD_SITE)
                && loaded.knowsRuinCraft(WORLD, LEGACY_COMPLETE, "fossil_chisel")
                && !loaded.isDirty(), "A new storage instance reads the original completion and craft");
        finishSave(reopened);
        require(Arrays.equals(backup, Files.readAllBytes(fixture.file())), "Reading a restored legacy ledger must not rewrite it");
    }

    static void checkOwners(Path parent) throws IOException {
        var fixture = Fixture.create(parent);
        CompoundTag historical = legacy(1);
        write(fixture, historical);
        var storage = fixture.open();
        var data = fixture.observe(storage);
        require(data != null && data.knowsRuinCraft(WORLD, LEGACY_COMPLETE, "trail_boots")
                && !data.knowsRuinCraft(WORLD, LEGACY_HALF, "trail_boots")
                && !data.knowsRuinCraft(WORLD, NEW_READER, "trail_boots"), "Only the legacy complete owner is authorized here");
        require(data.observe(WORLD, LEGACY_COMPLETE, OLD_SITE, Half.SECOND) == Change.ALREADY_SEEN
                && !data.isDirty(), "An old completed owner does not rewrite the ledger by rereading");
        require(data.observe(WORLD, LEGACY_HALF, OLD_SITE, Half.SECOND) == Change.COMPLETE,
                "The owner of the old half can finish that same site");
        require(data.observe(WORLD, NEW_READER, NEW_SITE, Half.SECOND) == Change.HALF,
                "A new player's first half remains independent");
        finishSave(storage);

        CompoundTag saved = readPayload(fixture);
        CompoundTag expected = historical.copy();
        var visits = expected.getCompound("visits");
        visits.putByte(key(WORLD, LEGACY_HALF, OLD_SITE), (byte) 3);
        visits.putByte(key(WORLD, NEW_READER, NEW_SITE), (byte) 2);
        require(saved.equals(expected), "Keep original format, foreign owners and opaque fields across a real save");

        var reopened = fixture.open();
        var restored = fixture.observe(reopened);
        require(restored != null && restored.completed(WORLD, LEGACY_COMPLETE, OLD_SITE)
                && restored.completed(WORLD, LEGACY_HALF, OLD_SITE) && !restored.completed(WORLD, NEW_READER, NEW_SITE)
                && restored.observe(WORLD, NEW_READER, NEW_SITE, Half.SECOND) == Change.ALREADY_SEEN
                && restored.completed(OTHER_WORLD, NEW_READER, OLD_SITE)
                && !restored.completed(WORLD, NEW_READER, OLD_SITE)
                && !restored.isDirty(), "Reloading must preserve personal and world boundaries");
        finishSave(reopened);
    }

    static void checkMissingLedger(Path parent) throws IOException {
        var fixture = Fixture.create(parent);
        require(Files.notExists(fixture.file(), LinkOption.NOFOLLOW_LINKS), "This fixture must start with no file");
        var storage = fixture.open();
        var data = fixture.observe(storage);
        require(data != null && !data.isDirty(), "A genuine missing ledger may initialize in memory");
        require(data.observe(WORLD, NEW_READER, NEW_SITE, Half.FIRST) == Change.HALF,
                "The first new observation is accepted");
        finishSave(storage);
        CompoundTag saved = readPayload(fixture);
        var visits = saved.getCompound("visits");
        require(saved.getInt("format") == 1 && visits.size() == 1
                && visits.getByte(key(WORLD, NEW_READER, NEW_SITE)) == 1, "Write only the expected legacy-format half");

        var reopened = fixture.open();
        var restored = fixture.observe(reopened);
        require(restored != null && !restored.completed(WORLD, NEW_READER, NEW_SITE)
                && restored.observe(WORLD, NEW_READER, NEW_SITE, Half.FIRST) == Change.ALREADY_SEEN,
                "The first half survives reopening without advancing or recreating it");
        finishSave(reopened);
    }

    private static Path testParent(GameTestHelper h) {
        // Write a uniquely named sibling of the GameTest world, never to its actual data directory.
        return h.getLevel().getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getParent();
    }

    private record Fixture(Path data) {
        static Fixture create(Path parent) throws IOException {
            var unique = Files.createTempDirectory(parent, "jr-discovery-ledger-");
            return new Fixture(Files.createDirectory(unique.resolve("data")));
        }

        Path file() {
            return data.resolve(FILE);
        }

        DimensionDataStorage open() {
            int version = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
            DataFixer fixer = new DataFixerBuilder(version).build().fixer();
            return new DimensionDataStorage(data.toFile(), fixer, REGISTRIES);
        }

        IslandDiscoveryData observe(DimensionDataStorage storage) {
            return IslandDiscoveryData.forObservation(storage, data);
        }
    }

    private static CompoundTag legacy(int format) {
        var tag = new CompoundTag();
        tag.putInt("format", format);
        var visits = new CompoundTag();
        visits.putByte(key(WORLD, LEGACY_COMPLETE, OLD_SITE), (byte) 3);
        visits.putByte(key(WORLD, LEGACY_HALF, OLD_SITE), (byte) 1);
        visits.putByte(key(OTHER_WORLD, NEW_READER, OLD_SITE), (byte) 3);
        tag.put("visits", visits);
        tag.putString("opaque_extra", "Original field from a synthetic dev2 save");
        return tag;
    }

    private static String key(UUID world, UUID player, Site site) {
        return world + "/" + player + "/" + site.layoutVersion() + "/" + (site.main() ? "main" : "wild")
                + "/" + site.islandColumn() + "/" + site.islandRow() + "/" + site.id() + "/" + site.origin().asLong();
    }

    private static byte[] write(Fixture fixture, CompoundTag data) throws IOException {
        var root = new CompoundTag();
        root.put("data", data);
        NbtUtils.addCurrentDataVersion(root);
        NbtIo.writeCompressed(root, fixture.file());
        return Files.readAllBytes(fixture.file());
    }

    private static CompoundTag readPayload(Fixture fixture) throws IOException {
        return NbtIo.readCompressed(fixture.file(), NbtAccounter.unlimitedHeap()).getCompound("data");
    }

    private static void finishSave(DimensionDataStorage storage) {
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private IslandDiscoveryLedgerGameTests() {}
}
