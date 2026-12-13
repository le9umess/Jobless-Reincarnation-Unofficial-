package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import dev.joblessreincarnation.worldgen.roa.RoaResidents.Slot;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercises city receipts and the actual protochunk entity tags before promotion to a live level. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaResidentsGameTests {
    private static final UUID VILLAGE = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID CITY = RoaResidents.cityIdentity(VILLAGE);
    private static final RoaEnvironment ENV = new RoaEnvironment(1, 42L, VILLAGE, 0, 0, "v02",
            "99a0f4305062cbb4c48daf3d5df9563d0d40fc514924ec76b61f76a37a9241b3",
            new RegionLandmarks(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_environment_v1"),
                    1L, Map.of("city_origin", new BlockPos(-173, 60, 101))));

    @GameTest(template = "empty", batch = "roaResidents")
    public static void authoredRosterAndTileIdentity(GameTestHelper h) throws Exception {
        var resources = h.getLevel().getServer().getResourceManager();
        try (var input = resources.open(RoaResidents.RESOURCE)) {
            var sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.readAllBytes()));
            h.assertTrue(sha.equals(RoaResidents.ROSTER_SHA256), "Packaged roster matches the frozen byte digest");
        }
        var slots = RoaResidents.roster(resources);
        h.assertTrue(slots == RoaResidents.roster(resources), "The same resource manager reuses its verified roster");
        h.assertTrue(slots.size() == 22 && slots.stream().map(Slot::key).distinct().count() == 22,
                "Frozen roster has 22 unique tile/slot identities");
        h.assertTrue(slots.stream().filter(s -> s.role() == Role.CHILD).count() == 4, "Four children");
        h.assertTrue(slots.stream().filter(s -> s.role() == Role.GUARD_TRAVELER && s.variant() == Variant.B).count() == 3,
                "Three guards");
        boolean rejected = false;
        try {
            new Slot("city/r0_c0", "wrong_tile", new BlockPos(40, 4, 105), 0, Role.MAN, Variant.A, 1);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        h.assertTrue(rejected, "A wrong frozen tile ID is rejected");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void allRoaResidentsRestoreFromProtoChunkNbt(GameTestHelper h) {
        var roster = RoaResidents.roster(h.getLevel().getServer().getResourceManager());
        h.assertTrue(roster.size() == 22, "The reviewed roster is present");
        Map<ChunkPos, ProtoChunk> owners = new LinkedHashMap<>();
        for (var slot : roster) {
            var owner = new ChunkPos(slot.feet(ENV));
            var chunk = owners.computeIfAbsent(owner, ignored -> {
                var freshOwner = assembled(h, slot);
                RoaResidents.placeAssembled(staging(h, freshOwner), freshOwner, ENV, roster);
                return freshOwner;
            });
            var id = slot.identity(CITY);
            var saved = chunk.getEntities().stream()
                    .filter(tag -> tag.hasUUID("UUID") && id.equals(tag.getUUID("UUID"))).findFirst().orElseThrow();
            var entity = EntityType.loadEntityRecursive(saved.copy(), h.getLevel(), actor -> actor);
            h.assertTrue(RoaCity.slotDone(chunk, ENV, slot.key()) && entity instanceof TownsfolkEntity person
                    && id.equals(person.getUUID()) && "roa".equals(person.settlement())
                    && CITY.equals(person.settlementInstance()) && slot.key().equals(person.slot())
                    && slot.feet(ENV).equals(person.blockPosition()) && person.getYRot() == Mth.wrapDegrees(slot.yaw())
                    && person.role() == slot.role() && person.variant() == slot.variant() && person.homeRadius() == slot.radius(),
                    "Saved identity, location and appearance must round trip for " + slot.key());
        }
        h.assertTrue(owners.values().stream().mapToInt(chunk -> chunk.getEntities().size()).sum() == roster.size(),
                "There is exactly one entity per roster entry across the assembled chunks");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void stableIdentityAndOwnerChunk(GameTestHelper h) {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000012");
        var first = slot(h, "coach_01");
        var feet = first.feet(ENV);
        h.assertTrue(!CITY.equals(VILLAGE) && CITY.equals(RoaResidents.cityIdentity(VILLAGE))
                && !CITY.equals(RoaResidents.cityIdentity(other)), "The Roa instance has a stable village-derived identity");
        h.assertTrue(!first.identity(CITY).equals(first.identity(RoaResidents.cityIdentity(other))),
                "Different village instances have different residents");
        h.assertTrue(first.identity(CITY).equals(slot(h, "coach_01").identity(CITY)), "Slot identity is stable");
        String buenaKey = "jobless_reincarnation:townsfolk/" + VILLAGE + "/" + first.name();
        UUID buena = UUID.nameUUIDFromBytes(buenaKey.getBytes(StandardCharsets.UTF_8));
        var otherTile = new Slot("city/r2_c1", first.name(), new BlockPos(84, 4, 105), 0, Role.MAN, Variant.A, 1);
        h.assertTrue(!first.identity(CITY).equals(buena) && !first.identity(CITY).equals(otherTile.identity(CITY)),
                "Buena and other Roa tiles have separate identities");
        h.assertTrue(feet.equals(new BlockPos(-133, 64, 206)), "City origin translates the authored feet exactly");
        var owner = new ChunkPos(feet);
        var clip = clip(owner);
        h.assertTrue(RoaResidents.belongsTo(feet, owner, clip)
                && !RoaResidents.belongsTo(feet, new ChunkPos(owner.x + 1, owner.z), clip),
                "Only the actual 16x16 owner may place a slot");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void duplicatesAndCollisionsNeverCreateAnother(GameTestHelper h) {
        var guard = slot(h, "coach_02");
        var saved = savedEntity(h, guard);
        var owner = fresh(h, new ChunkPos(guard.feet(ENV)));
        owner.addEntity(saved.copy());
        h.assertTrue(checkExisting(owner, guard), "An authentic saved entity can recover a missing receipt");
        owner.addEntity(saved.copy());
        h.assertTrue(!checkExisting(owner, guard) && owner.getEntities().size() == 2, "Duplicate tags are left untouched");

        rejectChange(h, guard, saved, tag -> tag.putString("id", "minecraft:pig"), "Different entity type");
        rejectChange(h, guard, saved, tag -> tag.putUUID("UUID", VILLAGE), "Same city slot under a different UUID");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putString("settlement", "buena"),
                "Different settlement");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putUUID("settlement_instance", VILLAGE),
                "Different instance");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putString("slot", "another"),
                "Another slot with the same UUID");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putString("role", "child"), "Wrong role");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putString("variant", "a"), "Wrong look");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).putInt("home_radius", 1), "Wrong radius");
        rejectChange(h, guard, saved, tag -> tag.getCompound(TownsfolkEntity.DATA).remove("home_radius"),
                "Missing radius must not count as a guard's explicit zero");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void roaResidentRequiresExactSavedPosition(GameTestHelper h) {
        var first = slot(h, "coach_01");
        var saved = savedEntity(h, first);
        var feet = first.feet(ENV);
        rejectChange(h, first, saved, tag -> tag.remove("Pos"), "Missing position");
        rejectChange(h, first, saved, tag -> tag.getList("Pos", Tag.TAG_DOUBLE).remove(2), "Incomplete position");
        rejectChange(h, first, saved, tag -> tag.getList("Pos", Tag.TAG_DOUBLE).set(0, DoubleTag.valueOf(Double.NaN)),
                "Non-finite X");
        rejectChange(h, first, saved, tag -> tag.getList("Pos", Tag.TAG_DOUBLE).set(1, DoubleTag.valueOf(Double.POSITIVE_INFINITY)),
                "Non-finite Y");
        rejectChange(h, first, saved, tag -> tag.getList("Pos", Tag.TAG_DOUBLE).set(2, DoubleTag.valueOf(feet.getZ() + 0.25)),
                "Displaced inside the same block");
        var owner = new ChunkPos(feet);
        var neighbor = fresh(h, new ChunkPos(owner.x + 1, owner.z));
        neighbor.addEntity(saved.copy());
        h.assertTrue(!checkExisting(neighbor, first), "Correct coordinates in a foreign chunk cannot complete the slot");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void roaResidentNeedsAnActualWrite(GameTestHelper h) {
        var first = slot(h, "coach_01");
        var chunk = assembled(h, first);
        var calls = new AtomicInteger();
        var world = staging(h, chunk, actor -> {
            calls.incrementAndGet();
            return true;
        });
        RoaResidents.placeAssembled(world, chunk, ENV, List.of(first));
        h.assertTrue(calls.get() == 1 && chunk.getEntities().isEmpty() && !RoaCity.slotDone(chunk, ENV, first.key()),
                "A reported success without serialized NBT cannot complete a slot");
        h.assertTrue(!RoaResidents.insertOnce(chunk, CITY, first, first.feet(ENV), () -> false),
                "Rejected insertion cannot complete a slot");
        var malformed = savedEntity(h, first);
        malformed.remove("Pos");
        h.assertTrue(!RoaResidents.insertOnce(chunk, CITY, first, first.feet(ENV), () -> {
            chunk.addEntity(malformed);
            return true;
        }), "Newly written tags must pass the same checks as recovered tags");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void twoRoaResidentsShareOneOwner(GameTestHelper h) {
        var first = slot(h, "coach_01");
        var second = slot(h, "coach_04");
        var chunk = assembled(h, first);
        h.assertTrue(chunk.getPos().equals(new ChunkPos(second.feet(ENV))), "Both roster points belong to this chunk");
        var roster = RoaResidents.roster(h.getLevel().getServer().getResourceManager());
        RoaResidents.placeAssembled(staging(h, chunk), chunk, ENV, roster);
        h.assertTrue(chunk.getEntities().size() == 2 && checkExisting(chunk, first) && checkExisting(chunk, second)
                && RoaCity.slotDone(chunk, ENV, first.key()) && RoaCity.slotDone(chunk, ENV, second.key()),
                "Each resident has one serialized entity and its own receipt");

        // Recover one saved entity before its receipt and insert the other resident normally.
        var partial = assembled(h, first);
        var prior = chunk.getEntities().stream()
                .filter(tag -> tag.getUUID("UUID").equals(first.identity(CITY))).findFirst().orElseThrow().copy();
        partial.addEntity(prior.copy());
        RoaResidents.placeAssembled(staging(h, partial), partial, ENV, roster);
        RoaResidents.placeAssembled(staging(h, partial), partial, ENV, roster);
        h.assertTrue(partial.getEntities().size() == 2 && partial.getEntities().contains(prior) && checkExisting(partial, second)
                && RoaCity.slotDone(partial, ENV, first.key()) && RoaCity.slotDone(partial, ENV, second.key()),
                "Partial recovery preserves the existing resident and inserts the other just once");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void feetAreCheckedInProtoChunkAndFullIsRejected(GameTestHelper h) {
        var owner = new ChunkPos(-2, 3);
        var chunk = fresh(h, owner);
        var feet = new BlockPos(owner.getMinBlockX() + 8, 75, owner.getMinBlockZ() + 8);
        var clip = clip(owner);
        var view = staging(h, chunk);
        var adult = EntityDimensions.scalable(0.6F, 1.8F);
        h.assertTrue(RoaResidents.generationChunk(chunk) && RoaResidents.standingPosition(view, chunk, feet, adult, clip) == null,
                "No support gives no placement");
        chunk.setBlockState(feet.below(), Blocks.STONE.defaultBlockState(), false);
        h.assertTrue(RoaResidents.standingPosition(view, chunk, feet, adult, clip) != null, "A clear body and solid floor permit placement");
        chunk.setBlockState(feet.above(), Blocks.STONE.defaultBlockState(), false);
        h.assertTrue(RoaResidents.standingPosition(view, chunk, feet, adult, clip) == null, "Blocked head refuses placement");
        chunk.setPersistedStatus(ChunkStatus.FULL);
        h.assertTrue(!RoaResidents.generationChunk(chunk), "A FULL chunk is never eligible for backfill");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaResidents")
    public static void twoChunkOrdersAndReloadUseActualReceipts(GameTestHelper h) {
        var first = slot(h, "coach_01");
        var second = slot(h, "square_01");
        var roster = List.of(first, second);
        var failed = assembled(h, first);
        var failedReceipt = failed.getData(ModAttachments.ROA_CHUNK).copy();
        failedReceipt.remove("assembled");
        failedReceipt.putBoolean("failed", true);
        failed.setData(ModAttachments.ROA_CHUNK, failedReceipt);
        RoaResidents.placeAssembled(staging(h, failed), failed, ENV, roster);
        h.assertTrue(failed.getEntities().isEmpty() && !RoaCity.slotDone(failed, ENV, first.key()),
                "A failed city chunk cannot spawn or mark residents");

        for (boolean reverse : new boolean[]{false, true}) {
            var a = assembled(h, first);
            var b = assembled(h, second);
            for (var chunk : reverse ? List.of(b, a) : List.of(a, b)) {
                RoaResidents.placeAssembled(staging(h, chunk), chunk, ENV, roster);
            }
            h.assertTrue(a.getEntities().size() == 1 && b.getEntities().size() == 1
                    && RoaCity.slotDone(a, ENV, first.key()) && RoaCity.slotDone(b, ENV, second.key()),
                    "Both orders insert and mark each owning chunk exactly once");
            var reopened = fresh(h, a.getPos());
            reopened.setBlockState(first.feet(ENV).below(), Blocks.STONE.defaultBlockState(), false);
            reopened.setData(ModAttachments.ROA_CHUNK, a.getData(ModAttachments.ROA_CHUNK).copy());
            for (var entity : a.getEntities()) reopened.addEntity(entity.copy());
            RoaResidents.placeAssembled(staging(h, reopened), reopened, ENV, roster);
            h.assertTrue(reopened.getEntities().size() == 1 && RoaCity.slotDone(reopened, ENV, first.key()),
                    "Replaying copied entity and receipt creates no second resident");
        }
        var full = assembled(h, first);
        full.setPersistedStatus(ChunkStatus.FULL);
        RoaResidents.placeAssembled(staging(h, full), full, ENV, roster);
        h.assertTrue(full.getEntities().isEmpty(), "An unoccupied FULL chunk remains untouched");
        h.succeed();
    }

    private static Slot slot(GameTestHelper h, String name) {
        return RoaResidents.roster(h.getLevel().getServer().getResourceManager()).stream()
                .filter(slot -> name.equals(slot.name())).findFirst().orElseThrow();
    }

    private static BoundingBox clip(ChunkPos owner) {
        return new BoundingBox(owner.getMinBlockX(), -64, owner.getMinBlockZ(), owner.getMaxBlockX(), 319, owner.getMaxBlockZ());
    }

    private static ProtoChunk fresh(GameTestHelper h, ChunkPos owner) {
        var level = h.getLevel();
        return new ProtoChunk(owner, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
    }

    private static ProtoChunk assembled(GameTestHelper h, Slot slot) {
        var chunk = fresh(h, new ChunkPos(slot.feet(ENV)));
        RoaCity.place(h.getLevel(), chunk, ENV);
        h.assertTrue(RoaCity.assembled(chunk, ENV), "City template must be assembled before placing residents");
        return chunk;
    }

    private static CompoundTag savedEntity(GameTestHelper h, Slot slot) {
        var chunk = assembled(h, slot);
        RoaResidents.placeAssembled(staging(h, chunk), chunk, ENV, List.of(slot));
        h.assertTrue(chunk.getEntities().size() == 1 && RoaCity.slotDone(chunk, ENV, slot.key()),
                "Expected exactly one serialized resident and its receipt");
        return chunk.getEntities().getFirst().copy();
    }

    private static boolean checkExisting(ProtoChunk chunk, Slot slot) {
        return RoaResidents.insertOnce(chunk, CITY, slot, slot.feet(ENV), () -> {
            throw new AssertionError("Unexpected second insertion for " + slot.key());
        });
    }

    private static void rejectChange(GameTestHelper h, Slot slot, CompoundTag saved, Consumer<CompoundTag> edit, String reason) {
        var chunk = fresh(h, new ChunkPos(slot.feet(ENV)));
        var changed = saved.copy();
        edit.accept(changed);
        chunk.addEntity(changed.copy());
        h.assertTrue(!checkExisting(chunk, slot) && chunk.getEntities().equals(List.of(changed)), reason);
    }

    private static WorldGenLevel staging(GameTestHelper h, ProtoChunk chunk) {
        return staging(h, chunk, actor -> {
            chunk.addEntity(actor);
            return true;
        });
    }

    private static WorldGenLevel staging(GameTestHelper h, ProtoChunk chunk, Predicate<Entity> write) {
        var level = h.getLevel();
        return (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("addFreshEntity")) {
                        var actor = (Entity) args[0];
                        h.assertTrue(new ChunkPos(actor.blockPosition()).equals(chunk.getPos()), "Entity writes only to its owner");
                        return write.test(actor);
                    }
                    if (method.getName().equals("getBlockState")) return chunk.getBlockState((BlockPos) args[0]);
                    if (method.getName().equals("getFluidState")) return chunk.getFluidState((BlockPos) args[0]);
                    if (method.getName().equals("getCurrentDifficultyAt")) return level.getCurrentDifficultyAt(h.absolutePos(BlockPos.ZERO));
                    return method.invoke(level, args);
                });
    }

    private RoaResidentsGameTests() {}
}
