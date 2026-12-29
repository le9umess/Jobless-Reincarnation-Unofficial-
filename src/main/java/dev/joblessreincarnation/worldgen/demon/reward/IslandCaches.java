package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.CRC32C;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One plan per island. Generation writes only the owning protochunk. Opening never requests a chunk. */
public final class IslandCaches {
    static final String SOURCE = "jobless_cache";
    private static final String BOXES = "caches";
    private static final int FORMAT = 1;
    private static final String MINE_SURVEY = "mine_survey";
    private static final int MINE_GENERATION = 1;

    enum Tier {
        CAMP("camp_crate", "camp"),
        WORKSHOP("workshop_chest", "workshop"),
        SPIRAL("spiral_coffer", "spiral"),
        DEN("coyote_seal_chest", null);

        final String block;
        final @Nullable ResourceKey<LootTable> table;
        Tier(String block, @Nullable String pool) {
            this.block = block;
            table = pool == null ? null : ResourceKey.create(Registries.LOOT_TABLE,
                    ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "chests/demon/" + pool));
        }
    }

    record Seat(Tier tier, BlockPos box, Direction face, BlockPos feet, String source,
                @Nullable IslandLandmarks.Footprint site) {
        BlockState state() {
            return DemonChests.get(tier.block).defaultBlockState().setValue(DemonChestBlock.FACING, face);
        }
        CompoundTag marker(UUID world) {
            var tag = new CompoundTag();
            tag.putInt("format", FORMAT);
            tag.putUUID("world", world);
            tag.putLong("pos", box.asLong());
            tag.putLong("feet", feet.asLong());
            tag.putString("id", tier.block);
            tag.putString("source", source);
            tag.putString("face", face.getName());
            if (site != null) tag.putLong("origin", site.site().centre().asLong());
            return tag;
        }
    }

    private final UUID world;
    private final DemonAtlas.Island island;
    private final Map<BlockPos, Seat> seats;
    private final Map<Long, List<Seat>> byChunk;
    private final @Nullable BlockPos fire;
    private final @Nullable IslandCaves.MaintenanceChest workshop;
    private final @Nullable MineSurvey mine;

    /** Expected marks only. A plan alone cannot authorize an investigation. */
    private record MineSurvey(BlockPos lamp, Map<ChunkPos, Long> marks) {
        static @Nullable MineSurvey plan(UUID world, DemonAtlas.Island island, IslandCaves.MaintenanceChest niche) {
            BlockPos lamp = null;
            var counts = new HashMap<ChunkPos, Integer>();
            var target = DemonBlocks.get("directional_mine_lamp");
            for (var w : niche.witnesses()) {
                counts.merge(new ChunkPos(w.pos()), 1, Integer::sum);
                if (w.state().is(target)) {
                    if (lamp != null || w.pos().equals(niche.box())) return null;
                    lamp = w.pos();
                }
            }
            if (lamp == null || !counts.containsKey(new ChunkPos(niche.box()))) return null;
            // Like SurveyEvidence: a generation number and a cross-copy/corruption check per shard.
            String identity = world + "/" + DemonAtlas.VERSION + "/" + island.story() + "/" + island.col()
                    + "/" + island.row() + "/mine/" + niche.box().asLong() + "/" + niche.feet().asLong()
                    + "/" + lamp.asLong() + "/";
            var marks = new HashMap<ChunkPos, Long>();
            counts.forEach((pos, count) -> {
                var crc = new CRC32C();
                crc.update((identity + pos.toLong() + "/" + count).getBytes(StandardCharsets.UTF_8));
                marks.put(pos, ((long) MINE_GENERATION << 32) | crc.getValue());
            });
            return new MineSurvey(lamp, Map.copyOf(marks));
        }
    }

    public IslandCaches(UUID world, DemonAtlas atlas, IslandTerrain terrain, IslandLandmarks landmarks,
                        IslandCaves caves, boolean structures) {
        this.world = world;
        island = terrain.island();
        Map<BlockPos, Seat> map = new HashMap<>();
        var footprints = landmarks.footprints();
        for (var slot : landmarks.allBoxSlots()) {
            var kind = slot.site().kind();
            if (!structures && kind != IslandSites.Kind.RUINS && kind != IslandSites.Kind.DEN) continue;
            var tier = switch (kind) {
                case RUINS -> Tier.SPIRAL;
                case DEN -> Tier.DEN;
                case SALT_FALL, HUNTERS, BONES, WRECK -> Tier.CAMP;
            };
            var site = footprints.stream().filter(f -> f.site().equals(slot.site())).findFirst().orElseThrow();
            map.put(slot.box(), new Seat(tier, slot.box(), slot.facing(), slot.feet(), slot.anchorName(), site));
        }
        if (structures && island.story()) {
            var at = atlas.marks().getFirst();
            fire = new BlockPos(at.x(), terrain.sample(at.x(), at.z()).ground() + 1, at.z() - 3);
            var pos = new BlockPos(fire.getX() + 5, terrain.sample(fire.getX() + 5, fire.getZ()).ground() + 1, fire.getZ());
            map.put(pos, new Seat(Tier.CAMP, pos, Direction.WEST, pos.west(), "arrival", null));
        } else fire = null;
        workshop = caves.maintenanceChest(structures).orElse(null);
        mine = workshop == null ? null : MineSurvey.plan(world, island, workshop);
        if (workshop != null) {
            map.put(workshop.box(), new Seat(Tier.WORKSHOP, workshop.box(), workshop.facing(),
                    workshop.feet(), "maintenance", null));
        }
        seats = Map.copyOf(map);
        byChunk = seats.values().stream().collect(java.util.stream.Collectors.groupingBy(
                s -> new ChunkPos(s.box()).toLong(), java.util.stream.Collectors.toUnmodifiableList()));
    }

    private static boolean bare(ProtoChunk chunk, BlockPos p) {
        return !chunk.isOutsideBuildHeight(p.getY()) && chunk.getBlockEntityNbt(p) == null
                && chunk.getBlockEntity(p) == null && chunk.getBlockState(p).isAir();
    }

    private static boolean place(ProtoChunk chunk, Seat slot, CompoundTag mark) {
        var pos = slot.box();
        var floor = pos.below();
        if (!chunk.getPos().equals(new ChunkPos(pos)) || !bare(chunk, pos) || !bare(chunk, pos.above())
                || chunk.isOutsideBuildHeight(floor.getY()) || chunk.getBlockEntityNbt(floor) != null
                || chunk.getBlockEntity(floor) != null) return false;
        var ground = chunk.getBlockState(floor);
        if (ground.hasBlockEntity() || !ground.getFluidState().isEmpty()
                || !ground.isFaceSturdy(chunk, floor, Direction.UP)) return false;
        BlockState state = slot.state();
        chunk.setBlockState(pos, state, false);
        if (chunk.getBlockState(pos) != state) return false;
        var nbt = new CompoundTag();
        nbt.putString("id", JoblessReincarnation.MOD_ID + ":demon_chest");
        nbt.putInt("x", pos.getX());
        nbt.putInt("y", pos.getY());
        nbt.putInt("z", pos.getZ());
        nbt.put(SOURCE, mark.copy());
        chunk.setBlockEntityNbt(nbt);
        return nbt.equals(chunk.getBlockEntityNbt(pos));
    }

    /** Add to the chunk receipt built by IslandSurface, after all of its authored edits. */
    public void record(ProtoChunk chunk, CompoundTag stamp) {
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)
                || chunk.hasData(ModAttachments.ISLAND_FEATURES) || !belongs(stamp, chunk.getPos())) return;
        var owner = chunk.getPos();
        boolean verified = workshop != null
                && workshop.witnesses().stream().anyMatch(w -> owner.equals(new ChunkPos(w.pos())))
                && workshop.witnesses().stream().allMatch(w -> !owner.equals(new ChunkPos(w.pos()))
                    || chunk.getBlockState(w.pos()) == w.state() && chunk.getBlockEntityNbt(w.pos()) == null
                    && chunk.getBlockEntity(w.pos()) == null);
        if (verified) stamp.putLong("maintenance", workshop.box().asLong());
        var boxes = new CompoundTag();
        for (var slot : byChunk.getOrDefault(owner.toLong(), List.of())) {
            if (slot.tier() == Tier.WORKSHOP && !stamp.contains("maintenance", Tag.TAG_LONG)) continue;
            if (slot.site() != null && slot.site().chunks().contains(owner)
                    && !stamp.contains(siteTag(slot), Tag.TAG_COMPOUND)) continue;
            if (slot.source().equals("arrival") && owner.equals(new ChunkPos(fire))
                    && !stamp.contains("camp", Tag.TAG_LONG)) continue;
            var mark = slot.marker(world);
            if (place(chunk, slot, mark)) boxes.put(Long.toString(slot.box().asLong()), mark);
        }
        if (!boxes.isEmpty()) stamp.put(BOXES, boxes);
        // The ordinary witness excludes the box. Its owning shard also needs a successful first placement.
        if (verified && mine != null && (!owner.equals(new ChunkPos(workshop.box()))
                || boxes.contains(Long.toString(workshop.box().asLong()), Tag.TAG_COMPOUND))) {
            stamp.putLong(MINE_SURVEY, mine.marks().get(owner));
        }
    }

    /** Private chart guidance only. A planned clasp can never authorize a challenge. */
    public @Nullable BlockPos plannedDen(UUID expectedWorld, DemonAtlas.Island expectedIsland) {
        if (!world.equals(expectedWorld) || !island.equals(expectedIsland)) return null;
        for (var seat : seats.values()) if (seat.tier() == Tier.DEN) return seat.box();
        return null;
    }

    /** Fixed candidate, never proof of successful placement or personal discovery. */
    public @Nullable IslandDiscovery.Site plannedMine() {
        return mine == null ? null : new IslandDiscovery.Site(DemonAtlas.VERSION, island.story(), island.col(),
                island.row(), "mine", workshop.box());
    }

    /** Filtering only. Do not initialize the island for an ordinary wall or floor lamp. */
    public static boolean possibleSurveyLamp(CompoundTag stamp, BlockState lamp) {
        return stamp.contains(MINE_SURVEY, Tag.TAG_LONG) && stamp.contains("maintenance", Tag.TAG_LONG)
                && isNicheLamp(lamp);
    }

    private static boolean isNicheLamp(BlockState state) {
        return state.is(DemonBlocks.get("directional_mine_lamp"))
                && state.getValue(BlockStateProperties.ATTACH_FACE) == AttachFace.CEILING;
    }

    /** Loaded-only lookup supplied by the server. The hanging lamp can rotate and the chest can be removed. */
    public @Nullable IslandDiscovery.Site surveyedMine(BlockPos hit, BlockState liveState,
                                                       Function<ChunkPos, @Nullable CompoundTag> receipts) {
        if (mine == null || !mine.lamp().equals(hit) || !isNicheLamp(liveState)) return null;
        var box = workshop.box();
        var boxOwner = new ChunkPos(box);
        for (var part : mine.marks().entrySet()) {
            var owner = part.getKey();
            var tag = receipts.apply(owner);
            if (!belongs(tag, owner) || tag.getByte("story") != (island.story() ? 1 : 0)
                    || !matches(tag, "maintenance", box) || !tag.contains(MINE_SURVEY, Tag.TAG_LONG)
                    || tag.getLong(MINE_SURVEY) != part.getValue()) return null;
            // Compare the generation receipt only, never the present block, inventory or pending loot.
            if (owner.equals(boxOwner) && !seats.get(box).marker(world).equals(
                    tag.getCompound(BOXES).get(Long.toString(box.asLong())))) return null;
        }
        return new IslandDiscovery.Site(DemonAtlas.VERSION, island.story(), island.col(), island.row(), "mine", box);
    }

    private static String siteTag(Seat slot) {
        return "site_" + slot.site().site().kind().name().toLowerCase(java.util.Locale.ROOT);
    }

    private boolean belongs(@Nullable CompoundTag tag, ChunkPos owner) {
        return tag != null && tag.hasUUID("world") && world.equals(tag.getUUID("world"))
                && tag.contains("atlas", Tag.TAG_INT) && tag.getInt("atlas") == DemonAtlas.VERSION
                && tag.contains("chunk", Tag.TAG_LONG) && tag.getLong("chunk") == owner.toLong()
                && tag.contains("story", Tag.TAG_BYTE) && tag.getBoolean("story") == island.story()
                && tag.contains("col", Tag.TAG_INT) && tag.getInt("col") == island.col()
                && tag.contains("row", Tag.TAG_INT) && tag.getInt("row") == island.row();
    }

    private static @Nullable CompoundTag receipt(ServerLevel level, ChunkPos at) {
        var chunk = level.getChunkSource().getChunkNow(at.x, at.z);
        return chunk != null && chunk.hasData(ModAttachments.ISLAND_FEATURES)
                ? chunk.getData(ModAttachments.ISLAND_FEATURES) : null;
    }

    boolean witnessed(Seat seat, CompoundTag marker, Function<ChunkPos, @Nullable CompoundTag> stamps) {
        var owner = new ChunkPos(seat.box());
        var tag = stamps.apply(owner);
        if (!seat.equals(seats.get(seat.box())) || !belongs(tag, owner) || !marker.equals(seat.marker(world))
                || !marker.equals(tag.getCompound(BOXES).get(Long.toString(seat.box().asLong())))) return false;
        if (seat.site() != null) {
            if (!IslandDiscovery.hasAllReceipts(world, seat.site(), stamps)) return false;
            var floor = stamps.apply(new ChunkPos(seat.feet()));
            return floor != null && matches(floor.getCompound(siteTag(seat)).getCompound("anchors"),
                    seat.source(), seat.feet());
        }
        if (seat.tier() == Tier.WORKSHOP && workshop != null) {
            for (var pos : workshop.witnesses().stream().map(w -> new ChunkPos(w.pos())).distinct().toList()) {
                var data = stamps.apply(pos);
                if (!belongs(data, pos) || !matches(data, "maintenance", seat.box())) return false;
            }
            return true;
        }
        if (fire == null || !seat.source().equals("arrival")) return false;
        var hearth = new ChunkPos(fire);
        var source = stamps.apply(hearth);
        return belongs(source, hearth) && matches(source, "camp", fire);
    }

    private static boolean matches(CompoundTag tag, String key, BlockPos position) {
        return tag.contains(key, Tag.TAG_LONG) && tag.getLong(key) == position.asLong();
    }

    // Require the whole original generation record, not a reconstruction of the surroundings later.
    // Players may have moved the drying rack, mined a beam or put out a fire in the meantime.
    @Nullable Seat original(BlockPos pos, BlockState state, CompoundTag marker,
                            Function<ChunkPos, @Nullable CompoundTag> stamps) {
        var slot = seats.get(pos);
        return slot != null && slot.state() == state && witnessed(slot, marker, stamps) ? slot : null;
    }

    static boolean admitted(ResourceKey<Level> dimension, DemonWorlds.Phase phase) {
        return dimension == Level.OVERWORLD && phase == DemonWorlds.Phase.OPEN;
    }

    static boolean open(ServerPlayer owner, DemonChestEntity box, CompoundTag marker) {
        var level = owner.serverLevel();
        if (!level.getServer().isSameThread() || !admitted(level.dimension(), DemonWorlds.phase(level))
                || owner.isFakePlayer() || owner.isSpectator()
                || !owner.isAlive() || owner.isRemoved() || owner.connection == null
                || owner.hasDisconnected() || !owner.connection.isAcceptingMessages()
                || level.getServer().getPlayerList().getPlayer(owner.getUUID()) != owner
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)
                || !owner.canInteractWithBlock(box.getBlockPos(), 0) || !level.mayInteract(owner, box.getBlockPos())
                || !level.hasChunkAt(box.getBlockPos()) || !box.stillValid(owner)) return false;
        var id = DemonWorlds.identity(level).orElse(null);
        var surface = fixed.islands(level.getChunkSource().randomState());
        var active = DemonWorlds.active(level.getChunkSource().randomState());
        // Opening reparses the ledger. Compare world, seed and bounds across the two snapshots.
        if (surface == null || id == null || active == null || active.seed() != level.getSeed()
                || active.seed() != surface.atlas().seed() || !active.limits().equals(surface.atlas().limits()))
            return false;
        var pos = box.getBlockPos();
        var caches = surface.caches(pos);
        if (caches == null || !caches.world.equals(id)) return false;
        var slot = caches.original(pos, box.getBlockState(), marker, key -> receipt(level, key));
        return slot != null && slot.tier().table != null && box.unpack(slot.tier(), id);
    }

    static @Nullable SimpleContainer roll(ServerLevel level, BlockPos pos, Tier tier, UUID world) {
        if (tier.table == null) return null;
        var table = level.getServer().reloadableRegistries().getLootTable(tier.table);
        if (table == LootTable.EMPTY || table.getParamSet() != LootContextParamSets.CHEST) return null;
        var params = new LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .create(LootContextParamSets.CHEST);
        var result = new SimpleContainer(27);
        long seed = net.minecraft.util.Mth.getSeed(pos) ^ world.getMostSignificantBits()
                ^ Long.rotateLeft(world.getLeastSignificantBits(), 19);
        table.fill(result, params, seed == 0L ? 1L : seed);
        return result.isEmpty() ? null : result;
    }
}
