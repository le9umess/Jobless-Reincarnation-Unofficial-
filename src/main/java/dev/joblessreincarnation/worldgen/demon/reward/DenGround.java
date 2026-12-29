package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Anchor;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Role;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** A den address is not a permit. Revalidate before a fight, a return to a pad or a claim. */
public record DenGround(UUID world, BlockPos centre, BlockPos lookout, BlockPos chest, List<BlockPos> pads) {
    public DenGround {
        centre = centre.immutable();
        lookout = lookout.immutable();
        chest = chest.immutable();
        pads = pads.stream().map(BlockPos::immutable).toList();
    }

    private static boolean live(ServerLevel level) {
        return level.getServer().isSameThread() && level == level.getServer().overworld()
                && level.dimension() == Level.OVERWORLD && DemonWorlds.phase(level) == DemonWorlds.Phase.OPEN;
    }

    private static boolean hot(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null
                && level.areEntitiesLoaded(ChunkPos.asLong(pos)) && level.isPositionEntityTicking(pos);
    }

    public static @Nullable DenGround at(ServerLevel level, BlockPos clicked) {
        if (!live(level) || !hot(level, clicked)) return null;
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var world = DemonWorlds.identity(level).orElse(null);
        var state = source.randomState();
        var atlas = DemonWorlds.active(state);
        if (world == null || atlas == null || atlas.seed() != level.getSeed()) return null;
        var surface = fixed.islands(state);
        if (surface == null || surface.atlas().seed() != atlas.seed()
                || !surface.atlas().limits().equals(atlas.limits())) return null;
        var den = verify(world, surface, clicked, p -> source.getChunkNow(p.x, p.z), pos -> {
            var chunk = source.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
                    instanceof DemonChestEntity entity) || entity.getLevel() != level) return null;
            return entity;
        });
        return den != null && hot(level, den.centre) && hot(level, den.chest) && hot(level, den.lookout) ? den : null;
    }

    public boolean authentic(ServerLevel level) {
        return equals(at(level, chest));
    }

    /** A movement column, not a wild-spawn test: the inside of this ring is protected from wild packs. */
    public boolean safe(ServerLevel level, BlockPos feet) {
        return inside(centre, feet) && live(level) && DemonWorlds.identity(level).filter(world::equals).isPresent()
                && hot(level, feet) && NpcLoadedChunks.ready(level, new AABB(feet));
    }

    // The box remains an authenticated personal claim point. Never expose a public inventory.
    public boolean releaseClasp(ServerLevel level,boolean showLid) {
        if (!authentic(level)) return false;
        var previous = level.getBlockState(chest);
        var next = previous.setValue(DemonChestBlock.LOCKED,false)
                .setValue(DemonChestBlock.OPEN,showLid);
        if (next != previous && !level.setBlock(chest,next,net.minecraft.world.level.block.Block.UPDATE_CLIENTS))
            return false;
        if (showLid) {
            level.scheduleTick(chest,next.getBlock(),16);
            level.playSound(null,chest,net.minecraft.sounds.SoundEvents.CHEST_OPEN,
                    net.minecraft.sounds.SoundSource.BLOCKS,.5F,1F);
        }
        return true;
    }

    static boolean inside(BlockPos centre, BlockPos feet) {
        long dx = (long) feet.getX() - centre.getX(), dz = (long) feet.getZ() - centre.getZ();
        return Math.abs(dx) <= 18 && Math.abs(dz) <= 18 && dx * dx + dz * dz <= 18 * 18
                && Math.abs((long) feet.getY() - centre.getY()) <= 7;
    }

    /** Zero-based guard index. Supply the scaled actor for the final check, especially for the founder. */
    public @Nullable BlockPos pad(ServerLevel level, int slot, @Nullable Entity wolf) {
        if (slot < 0 || slot >= 6 || !authentic(level)) return null;
        var feet = pads.get(slot);
        if (!safe(level, feet)) return null;
        var chunk = level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
        return guard(chunk, feet) && clear(level, feet, wolf) ? feet : null;
    }

    static boolean guard(@Nullable ChunkAccess part, BlockPos feet) {
        if (part == null || !part.getPos().equals(new ChunkPos(feet))) return false;
        var rubble = DemonBlocks.get("gravel_wash_stone").defaultBlockState();
        return witness(part, feet, rubble) && part.getBlockState(feet).isAir()
                && part.getBlockState(feet.above()).isAir()
                && part.getBlockEntityNbt(feet) == null && part.getBlockEntityNbt(feet.above()) == null;
    }

    static boolean clear(ServerLevel level, BlockPos feet, @Nullable Entity wolf) {
        var type = ModContent.PAX_COYOTE.get();
        if (wolf != null && (wolf.getType() != type || wolf.level() != level || !wolf.isAlive()
                || wolf.isRemoved() || wolf.isPassenger() || wolf.isVehicle())) return false;
        var size = wolf == null ? type.getDimensions() : wolf.getDimensions(wolf.getPose());
        var box = size.makeBoundingBox(feet.getBottomCenter());
        var border = level.getWorldBorder();
        return box.minX >= border.getMinX() && box.maxX <= border.getMaxX()
                && box.minZ >= border.getMinZ() && box.maxZ <= border.getMaxZ()
                && NpcLoadedChunks.ready(level, box)
                && level.noCollision(wolf, box) && !level.containsAnyLiquid(box)
                && level.getEntities(wolf, box, other -> other.isAlive() && !other.isSpectator()
                        && (other instanceof LivingEntity || other.blocksBuilding || other.canBeCollidedWith())).isEmpty();
    }

    private static boolean witness(@Nullable ChunkAccess chunk, BlockPos feet, BlockState expected) {
        return chunk != null && chunk.getPos().equals(new ChunkPos(feet))
                && chunk.getBlockState(feet.below()) == expected && chunk.getBlockState(feet.below(2)) == expected
                && chunk.getBlockEntityNbt(feet.below()) == null && chunk.getBlockEntityNbt(feet.below(2)) == null;
    }

    private static @Nullable Anchor anchor(Footprint plot, Role role, String name) {
        for (var a : plot.anchors()) if (a.role() == role && a.name().equals(name)) return a;
        return null;
    }

    /** Check the clicked shard before asking for a deterministic footprint. No chunk requests or block writes. */
    static @Nullable DenGround verify(UUID world, IslandSurface surface, BlockPos clicked,
                                     Function<ChunkPos, @Nullable ChunkAccess> chunks,
                                     Function<BlockPos, @Nullable DemonChestEntity> entities) {
        Function<ChunkPos, @Nullable CompoundTag> receipts = pos -> {
            var part = chunks.apply(pos);
            return part != null && part.getPos().equals(pos) && part.hasData(ModAttachments.ISLAND_FEATURES)
                    ? part.getData(ModAttachments.ISLAND_FEATURES) : null;
        };
        var stamp = receipts.apply(new ChunkPos(clicked));
        if (stamp == null || !stamp.hasUUID("world") || !world.equals(stamp.getUUID("world"))
                || stamp.getInt("atlas") != DemonAtlas.VERSION) return null;
        var targets = stamp.getCompound("site_den").getCompound("targets");
        boolean brick = targets.contains("lookout", Tag.TAG_LONG) && targets.getLong("lookout") == clicked.asLong();
        var tier = IslandCaches.Tier.DEN;
        if (!brick && !tier.block.equals(stamp.getCompound("caches")
                .getCompound(Long.toString(clicked.asLong())).getString("id"))) return null;
        for (var plot : surface.footprints(clicked.getX(), clicked.getZ())) {
            if (plot.site().kind() != IslandSites.Kind.DEN) continue;
            var lookout = anchor(plot, Role.INVESTIGATE, "lookout");
            var claim = anchor(plot, Role.CONTAINER, "claim_site");
            if (lookout == null || claim == null || !lookout.target().equals(lookout.feet().below())
                    || (brick && !lookout.target().equals(clicked))) return null;
            var centre = plot.site().centre();
            // The original box is one column outward from claim_site. Its grade can differ by one.
            int dx = Integer.compare(centre.getX(), lookout.feet().getX());
            int dz = Integer.compare(centre.getZ(), lookout.feet().getZ());
            int x = claim.feet().getX() - dz, z = claim.feet().getZ() + dx;
            var column = surface.sample(x, z);
            if (column == null || column.sea() || column.blend() != 1) return null;
            var pos = new BlockPos(x, column.ground() + 1, z);
            if (!brick && !pos.equals(clicked)) return null;
            var owner = chunks.apply(new ChunkPos(pos));
            if (owner == null || !owner.getPos().equals(new ChunkPos(pos))) return null;
            var state = owner.getBlockState(pos);
            if (!state.is(DemonChests.get(tier.block))) return null;
            var box = entities.apply(pos);
            if (box == null || box.isRemoved() || box.getType() != DemonChests.TYPE.get()
                    || !box.getBlockPos().equals(pos) || box.getBlockState() != state) return null;
            var marker = box.denMarker();
            var caches = surface.caches(pos);
            if (marker == null || caches == null) return null;
            // Only the transient model state is normalized. Facing, seat, marker and all receipts stay exact.
            var original = state.setValue(DemonChestBlock.LOCKED, true).setValue(DemonChestBlock.OPEN, false);
            var seat = caches.original(pos, original, marker, receipts);
            if (seat == null || seat.tier() != tier || !plot.equals(seat.site()) || !seat.feet().equals(claim.feet())
                    || !world.equals(marker.getUUID("world"))
                    || SurveyEvidence.origin(world, plot, receipts) != SurveyEvidence.Origin.CURRENT) return null;
            var floor = pos.below();
            var natural = surface.column(x, z, column, owner.getHeightAccessorForGeneration(), null);
            if (owner.getBlockState(floor) != natural.getBlock(floor.getY()) || owner.getBlockEntityNbt(floor) != null
                    || !witness(chunks.apply(new ChunkPos(lookout.feet())), lookout.feet(), lookout.witness())
                    || !witness(chunks.apply(new ChunkPos(claim.feet())), claim.feet(), claim.witness())) return null;
            var pads = new ArrayList<BlockPos>(6);
            for (int i = 1; i <= 6; i++) {
                var guard = anchor(plot, Role.GUARD, "guard_" + i);
                if (guard == null || !inside(centre, guard.feet())) return null;
                pads.add(guard.feet());
            }
            return new DenGround(world, centre, lookout.target(), pos, pads);
        }
        return null;
    }
}
