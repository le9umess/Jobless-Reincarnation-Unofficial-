package dev.joblessreincarnation.worldgen.roa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkEntity.Role;
import dev.joblessreincarnation.npc.TownsfolkEntity.Variant;
import dev.joblessreincarnation.registry.ModContent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;

/** Public Roa residents, inserted only after the owning city chunk has been assembled. */
public final class RoaResidents {
    static final ResourceLocation RESOURCE = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa/v1/residents.json");
    // A pending city cannot silently switch roster after a resource reload. Bump together with the authored data.
    static final String ROSTER_SHA256 = "73ae6c869f7811417d6dda7171686210a0d8ecf7280b3912ecf8a937a70f9484";
    static final String CITY_SOURCE = "2e6a5cd51291e3b77026474f86033962ae1fa73231dad983c3a5223fb81222fe";
    private static final String ENTITY_ID = JoblessReincarnation.MOD_ID + ":" + TownsfolkEntity.ID;
    private static final Map<ResourceManager, List<Slot>> CACHE = new WeakHashMap<>();

    record Slot(String tile, String name, BlockPos local, float yaw, Role role, Variant variant, int radius) {
        Slot {
            if (tile == null || name == null || !name.matches("[a-z0-9_]{1,48}") || local == null || !Float.isFinite(yaw)
                    || role == null || variant == null || radius < 0 || radius > TownsfolkEntity.MAX_HOME_RADIUS
                    || local.getX() < 0 || local.getX() >= 176 || local.getY() != 4 || local.getZ() < 0 || local.getZ() >= 144) {
                throw new IllegalArgumentException("Invalid Roa resident slot " + name);
            }
            if (!tile.equals("city/r" + local.getZ() / 36 + "_c" + local.getX() / 44)) {
                throw new IllegalArgumentException("Roa slot tile does not own its template position");
            }
            local = local.immutable();
        }

        String key() {
            return tile + "/" + name;
        }

        BlockPos feet(RoaEnvironment environment) {
            return environment.landmarks().at("city_origin").offset(local);
        }

        UUID identity(UUID city) {
            String key = "jobless_reincarnation:roa_resident/" + city + "/" + key();
            return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Stable within a save; same-seed independent saves have separate entity stores. */
    static UUID cityIdentity(UUID village) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:roa/" + village).getBytes(StandardCharsets.UTF_8));
    }

    /** Resolve the authored record again on interaction. A name, spawn egg or copied slot tag alone is not an identity. */
    public static boolean ownsSlot(TownsfolkEntity person) {
        if (!(person.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || !Level.OVERWORLD.equals(level.dimension())
                || !person.isAlive() || person.isRemoved() || level.getEntity(person.getUUID()) != person
                || !"roa".equals(person.settlement()) || person.settlementInstance() == null) return false;
        var environment = RoaEnvironmentData.active(level.getChunkSource().randomState());
        if (environment == null || environment.worldSeed() != level.getSeed()) return false;
        UUID city = cityIdentity(environment.villageId());
        if (!city.equals(person.settlementInstance())) return false;
        for (Slot slot : roster(level.getServer().getResourceManager())) {
            if (!slot.key().equals(person.slot())) continue;
            BlockPos feet = slot.feet(environment);
            return slot.identity(city).equals(person.getUUID()) && feet.equals(person.origin())
                    && slot.role() == person.role() && slot.variant() == person.variant()
                    && slot.radius() == person.homeRadius() && !person.isPassenger()
                    && person.position().closerThan(Vec3.atBottomCenterOf(feet), slot.radius() + 1.5);
        }
        return false;
    }

    static List<Slot> parse(JsonObject json) {
        if (integer(json.get("format")) != 1 || !"roa".equals(json.get("city").getAsString())
                || integer(json.get("layout_version")) != RoaEnvironment.VERSION
                || !CITY_SOURCE.equals(json.get("source_signature").getAsString())) {
            throw new IllegalArgumentException("Roa resident roster does not match city v1");
        }
        List<Slot> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<BlockPos> points = new HashSet<>();
        for (var item : json.getAsJsonArray("slots")) {
            var entry = item.getAsJsonObject();
            var position = entry.getAsJsonArray("feet");
            if (position.size() != 3 || !entry.getAsJsonPrimitive("yaw").isNumber()) {
                throw new IllegalArgumentException("Invalid Roa resident position or yaw");
            }
            var local = new BlockPos(integer(position.get(0)), integer(position.get(1)), integer(position.get(2)));
            var slot = new Slot(entry.get("tile").getAsString(), entry.get("slot").getAsString(), local,
                    entry.get("yaw").getAsFloat(), Role.byId(entry.get("role").getAsString()),
                    Variant.byId(entry.get("variant").getAsString()), integer(entry.get("home_radius")));
            if (!names.add(slot.key()) || !points.add(local)) throw new IllegalArgumentException("Duplicate Roa resident slot");
            result.add(slot);
        }
        if (result.isEmpty() || result.size() > 24) throw new IllegalArgumentException("Invalid Roa resident count");
        return List.copyOf(result);
    }

    private static int integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected integer");
        }
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Invalid integer", ex);
        }
    }

    // A valid roster is never empty. Cache a failed read until the next resource manager replaces this one.
    static synchronized List<Slot> roster(ResourceManager resources) {
        return CACHE.computeIfAbsent(resources, manager -> {
            try (var input = manager.open(RESOURCE)) {
                byte[] bytes = input.readAllBytes();
                String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                if (!ROSTER_SHA256.equals(sha)) throw new IOException("Roa resident roster bytes differ from frozen v1");
                return parse(JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject());
            } catch (IOException | NoSuchAlgorithmException | RuntimeException invalid) {
                JoblessReincarnation.LOGGER.error("Cannot load the frozen Roa resident roster. Skipping residents for this resource pack set", invalid);
                return List.of();
            }
        });
    }

    /** Invoked after the city writes this protochunk. Never edits a FULL or already player-owned chunk. */
    public static void place(WorldGenLevel world, ProtoChunk chunk, RoaEnvironment environment) {
        if (!(world instanceof WorldGenRegion) || !generationChunk(chunk) || !world.getLevel().dimension().equals(Level.OVERWORLD)
                || environment.layoutVersion() != RoaEnvironment.VERSION || environment.worldSeed() != world.getSeed()
                || !RoaCity.assembled(chunk, environment)) return;
        var slots = roster(world.getLevel().getServer().getResourceManager());
        if (!slots.isEmpty()) placeAssembled(world, chunk, environment, slots);
    }

    // Package visibility lets GameTest exercise the actual protochunk insertion with a native proxy.
    static void placeAssembled(WorldGenLevel world, ProtoChunk chunk, RoaEnvironment environment, List<Slot> roster) {
        if (!generationChunk(chunk) || !RoaCity.assembled(chunk, environment)) return;
        var cp = chunk.getPos();
        var clip = new BoundingBox(cp.getMinBlockX(), chunk.getMinBuildHeight() + 1, cp.getMinBlockZ(),
                cp.getMaxBlockX(), chunk.getMaxBuildHeight() - 1, cp.getMaxBlockZ());
        UUID city = cityIdentity(environment.villageId());
        synchronized (chunk) {
            if (!RoaCity.assembled(chunk, environment)) return;
            for (var slot : roster) {
                BlockPos feet = slot.feet(environment);
                if (!belongsTo(feet, cp, clip) || RoaCity.slotDone(chunk, environment, slot.key())) continue;
                if (insertOnce(chunk, city, slot, feet, () -> spawn(world, chunk, clip, city, slot, feet))) {
                    RoaCity.markSlot(chunk, environment, slot.key());
                } else {
                    JoblessReincarnation.LOGGER.warn("Skipping Roa resident {} in {} because placement was refused or unverified", slot.key(), cp);
                }
            }
        }
    }

    static boolean generationChunk(ProtoChunk chunk) {
        return !(chunk instanceof ImposterProtoChunk) && !chunk.getPersistedStatus().isOrAfter(ChunkStatus.FULL);
    }

    static boolean belongsTo(BlockPos feet, ChunkPos chunk, BoundingBox clip) {
        return chunk.equals(new ChunkPos(feet)) && clip.isInside(feet);
    }

    private enum SavedSlot { ABSENT, MATCH, CONFLICT }

    static boolean insertOnce(ProtoChunk chunk, UUID city, Slot slot, BlockPos feet, BooleanSupplier spawn) {
        UUID id = slot.identity(city);
        var before = savedSlot(chunk, city, slot, feet, id);
        if (before != SavedSlot.ABSENT) return before == SavedSlot.MATCH;

        // WorldGenRegion can report success even when ProtoChunk did not serialize the entity.
        return spawn.getAsBoolean() && savedSlot(chunk, city, slot, feet, id) == SavedSlot.MATCH;
    }

    /** Inspect only this protochunk. A conflicting UUID or city slot stays untouched and blocks a second insertion. */
    private static SavedSlot savedSlot(ProtoChunk chunk, UUID city, Slot slot, BlockPos feet, UUID id) {
        boolean found = false;
        for (var tag : chunk.getEntities()) {
            boolean sameId = tag.hasUUID("UUID") && id.equals(tag.getUUID("UUID"));
            var data = tag.getCompound(TownsfolkEntity.DATA);
            boolean sameSlot = ENTITY_ID.equals(tag.getString("id")) && "roa".equals(data.getString("settlement"))
                    && data.hasUUID("settlement_instance") && city.equals(data.getUUID("settlement_instance"))
                    && slot.key().equals(data.getString("slot"));
            if (!sameId && !sameSlot) continue;
            if (found || !sameId || !sameSlot || !atFeet(tag, feet, chunk.getPos())
                    || data.getInt("format") != TownsfolkEntity.FORMAT
                    || !slot.role().id().equals(data.getString("role")) || !slot.variant().id().equals(data.getString("variant"))
                    || !data.contains("home_radius", Tag.TAG_INT) || data.getInt("home_radius") != slot.radius()) {
                return SavedSlot.CONFLICT;
            }
            found = true;
        }
        return found ? SavedSlot.MATCH : SavedSlot.ABSENT;
    }

    // Before the first tick the entity has exactly the authored position. Origin and home are assigned later.
    private static boolean atFeet(CompoundTag tag, BlockPos feet, ChunkPos owner) {
        var pos = tag.getList("Pos", Tag.TAG_DOUBLE);
        if (pos.size() != 3) return false;
        double x = pos.getDouble(0);
        double y = pos.getDouble(1);
        double z = pos.getDouble(2);
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && x == feet.getX() + 0.5 && y == feet.getY() && z == feet.getZ() + 0.5
                && owner.equals(new ChunkPos(BlockPos.containing(x, y, z)));
    }

    private static boolean spawn(WorldGenLevel world, ProtoChunk chunk, BoundingBox clip, UUID city, Slot slot, BlockPos feet) {
        if (!clip.isInside(feet.below()) || world.isOutsideBuildHeight(feet.below())) return false;
        var person = ModContent.TOWNSFOLK.get().create(world.getLevel());
        if (person == null) return false;
        person.setUUID(slot.identity(city));
        person.setLook(slot.role(), slot.variant());
        person.setPlacement("roa", city, slot.key(), slot.radius());
        Vec3 position = standingPosition(world, chunk, feet, person.getDimensions(person.getPose()), clip);
        if (position == null) return false;
        AABB body = person.getDimensions(person.getPose()).makeBoundingBox(position);
        if (!world.getLevel().getWorldBorder().isWithinBounds(body) || occupied(chunk.getEntities(), body)) return false;
        person.moveTo(position.x, position.y, position.z, Mth.wrapDegrees(slot.yaw()), 0);
        person.finalizeSpawn(world, world.getCurrentDifficultyAt(feet), MobSpawnType.STRUCTURE, null);
        return world.addFreshEntity(person);
    }

    static @Nullable Vec3 standingPosition(BlockGetter view, ProtoChunk chunk, BlockPos feet, EntityDimensions dimensions, BoundingBox clip) {
        if (!clip.isInside(feet.below()) || view.isOutsideBuildHeight(feet.below())) return null;
        var floor = chunk.getBlockState(feet.below());
        if (!floor.getFluidState().isEmpty() || floor.is(Blocks.FARMLAND) || floor.is(Blocks.MAGMA_BLOCK)
                || floor.is(Blocks.CACTUS) || floor.is(BlockTags.CAMPFIRES) || !floor.isFaceSturdy(view, feet.below(), Direction.UP)) return null;
        // These public slots are authored on full paving/ground, with completely empty body cells.
        Vec3 position = Vec3.atBottomCenterOf(feet);
        var box = dimensions.makeBoundingBox(position);
        if (!clip.isInside(BlockPos.containing(box.minX, box.minY, box.minZ))
                || !clip.isInside(BlockPos.containing(Math.nextDown(box.maxX), Math.nextDown(box.maxY), Math.nextDown(box.maxZ)))) return null;
        var body = Shapes.create(box);
        for (int y = feet.getY(); y < box.maxY; y++) {
            var cell = new BlockPos(feet.getX(), y, feet.getZ());
            var state = chunk.getBlockState(cell);
            if (!state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(BlockTags.CROPS)
                    || state.is(BlockTags.DOORS) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.SWEET_BERRY_BUSH)
                    || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL)
                    || state.is(BlockTags.FENCE_GATES) || Shapes.joinIsNotEmpty(body,
                    state.getCollisionShape(view, cell).move(cell.getX(), cell.getY(), cell.getZ()), BooleanOp.AND)) return null;
        }
        return position;
    }

    private static boolean occupied(List<CompoundTag> entities, AABB body) {
        for (var tag : entities) {
            var id = ResourceLocation.tryParse(tag.getString("id"));
            var pos = tag.getList("Pos", Tag.TAG_DOUBLE);
            if (id == null || pos.size() != 3) continue;
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
            if (type.isPresent() && body.intersects(type.get().getDimensions()
                    .makeBoundingBox(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2)))) return true;
        }
        return false;
    }

    private RoaResidents() {}
}
