package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.keepsake.KeepsakeEntity;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Anchor;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Role;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.SiteKey;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class IslandDiscovery {
    public record Site(int layoutVersion, boolean main, int islandColumn, int islandRow, String id, BlockPos origin) {
        public Site {
            if (!id.matches("[a-z0-9_]+")) throw new IllegalArgumentException("Invalid discovery site id");
            origin = origin.immutable();
        }

        public static Site from(SiteKey key) {
            return new Site(key.layoutVersion(), key.main(), key.islandColumn(), key.islandRow(),
                    key.kind().name().toLowerCase(Locale.ROOT), key.centre());
        }
    }

    public enum Scene {
        BONES, SALT_FALL, HUNTERS, WRECK, MINE, RUINS;

        static @Nullable Scene named(String id) {
            return switch (id) {
                case "bones" -> BONES;
                case "salt_fall" -> SALT_FALL;
                case "hunters" -> HUNTERS;
                case "wreck" -> WRECK;
                case "mine" -> MINE;
                case "ruins" -> RUINS;
                default -> null;
            };
        }
    }

    enum Half {
        FIRST("first_seal", 1), SECOND("second_seal", 2);

        final String anchor;
        final int bit;

        Half(String anchor, int bit) {
            this.anchor = anchor;
            this.bit = bit;
        }
    }

    private record Seal(Anchor anchor, Half half) {}

    private static final double APPROACH_DISTANCE_SQUARED = 9.0;
    private static final String MESSAGE = "message.jobless_reincarnation.island_discovery.";

    private IslandDiscovery() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer owner) || owner instanceof FakePlayer
                || !owner.isAlive() || owner.isSpectator() || event.getUseBlock() == TriState.FALSE) return;
        var level = owner.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || owner.isFakePlayer() || owner.isRemoved() || owner.connection == null
                || owner.connection.player != owner || owner.hasDisconnected() || !owner.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(owner.getUUID()) != owner || level.getEntity(owner.getUUID()) != owner)
            return;
        UUID world = openIdentity(level);
        BlockPos pos = event.getPos();
        if (world == null || !owner.canInteractWithBlock(pos, 0) || !level.mayInteract(owner, pos)) return;

        var loaded = new LoadedBlocks(level);
        var state = loaded.getBlockState(pos);
        boolean emptyMain = event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                && owner.getMainHandItem().isEmpty();
        if (emptyMain && state.is(Keepsakes.relief())) {
            if (seesPanel(loaded, owner.getEyePosition(), pos, event.getHitVec(), CollisionContext.of(owner))
                    && level.getBlockEntity(pos) instanceof KeepsakeEntity token) {
                var access = knowledge(owner);
                if (access != null && access.world().equals(world)
                        && SurveyRewards.wall(owner, world, access.data(), token.mark())) {
                    SurveyPrompt.protect(owner);
                    event.setCancellationResult(InteractionResult.SUCCESS);
                    event.setCanceled(true);
                }
            }
            return;
        }
        var stamp = loaded.receipt(new ChunkPos(pos));
        if (stamp == null || !stamp.hasUUID("world") || !world.equals(stamp.getUUID("world"))) return;
        if (event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                && (emptyMain && state.is(DemonBlocks.get("charrock_bricks")) && stamp.contains("site_den",Tag.TAG_COMPOUND)
                || state.is(dev.joblessreincarnation.worldgen.demon.reward.DemonChests.get("coyote_seal_chest")))
                && seesPanel(loaded,owner.getEyePosition(),pos,event.getHitVec(),CollisionContext.of(owner))
                && !SurveyPrompt.occluded(owner,event.getHitVec()) && SurveyPrompt.idle(owner)) {
            var den = dev.joblessreincarnation.worldgen.demon.reward.DenGround.at(level,pos);
            if (den != null) {
                SurveyPrompt.protect(owner);
                if (pos.equals(den.chest()))
                    dev.joblessreincarnation.encounter.coyote.DenBattles.chest(owner,den);
                else if (pos.equals(den.lookout()))
                    dev.joblessreincarnation.encounter.coyote.DenBattles.inspect(owner,den);
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
                return;
            }
        }
        if (emptyMain && state.is(DemonBlocks.get("camp_stone_hearth"))
                && originalHearth(level, pos, stamp)
                && seesPanel(loaded, owner.getEyePosition(), pos, event.getHitVec(), CollisionContext.of(owner))) {
            var access = knowledge(owner);
            if (access != null && access.world().equals(world) && SurveyRewards.atHearth(owner, world, access.data())) {
                SurveyPrompt.protect(owner);
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
            }
            return;
        }
        if (!state.is(DemonBlocks.get("spiral_wall_panel"))) {
            if (event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND && possibleTarget(stamp, state)
                    && seesPanel(loaded, owner.getEyePosition(), pos, event.getHitVec(), CollisionContext.of(owner))) {
                var site = ordinary(level, world, pos, state, loaded);
                if (site != null) survey(owner, world, site);
            }
            // This observation never consumes the original click, swing, use-on or container interaction.
            return;
        }
        if (!stamp.contains("site_ruins", Tag.TAG_COMPOUND)) return;
        for (var footprint : DemonWorlds.landmarks(level, pos.getX(), pos.getZ())) {
            if (footprint.site().kind() != IslandSites.Kind.RUINS) continue;
            var half = reachableSeal(footprint, pos, owner.position(), loaded);
            if (half == null || !seesPanel(loaded, owner.getEyePosition(), pos, event.getHitVec(), CollisionContext.of(owner))) continue;
            var origin = SurveyEvidence.origin(world, footprint, loaded::receipt);
            if (origin == SurveyEvidence.Origin.UNKNOWN) continue;
            SurveyPrompt.protect(owner);

            var data = IslandDiscoveryData.forObservation(level.getDataStorage(),
                    level.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
            boolean known = data != null && data.knowsRuinCraft(world, owner.getUUID(), "fossil_chisel");
            var progress = data == null ? IslandDiscoveryData.Change.UNAVAILABLE
                    : data.examine(world, owner.getUUID(), Site.from(footprint.site()), half, origin);
            if (progress == IslandDiscoveryData.Change.UNAVAILABLE)
                owner.sendSystemMessage(Component.translatable(MESSAGE + "unavailable"), true);
            if (progress == IslandDiscoveryData.Change.HALF)
                owner.sendSystemMessage(Component.translatable(MESSAGE + "ruins_half"), true);
            if (progress == IslandDiscoveryData.Change.COMPLETE)
                owner.sendSystemMessage(Component.translatable(MESSAGE + "ruins_complete"), true);
            boolean learned = !known && data != null && data.knowsRuinCraft(world, owner.getUUID(), "fossil_chisel");
            if (learned || progress == IslandDiscoveryData.Change.COMPLETE)
                dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench.syncBook(owner);
            if (learned) owner.sendSystemMessage(Component.translatable(MESSAGE + "ruins_crafts"));
            if (origin == SurveyEvidence.Origin.CURRENT && data != null
                    && (progress == IslandDiscoveryData.Change.COMPLETE || progress == IslandDiscoveryData.Change.ALREADY_SEEN))
                SurveyRewards.afterSurvey(owner, world, data, Site.from(footprint.site()));
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            return;
        }
    }

    /** Cheap negative check before doing any ray cast or reconstructing an island plan. */
    static boolean possibleTarget(CompoundTag stamp, BlockState state) {
        if (IslandCaches.possibleSurveyLamp(stamp, state)) return true;
        if (stamp.contains("site_bones", Tag.TAG_COMPOUND) && (state.is(DemonBlocks.get("chalkstone"))
                || state.is(DemonBlocks.get("halite_stone")))) return true;
        if (stamp.contains("site_salt_fall", Tag.TAG_COMPOUND) && (state.is(DemonBlocks.get("chalkstone"))
                || state.is(DemonBlocks.get("halite_stone")) || state.is(DemonBlocks.get("dry_salt_crust")))) return true;
        if (stamp.contains("site_hunters", Tag.TAG_COMPOUND) && (state.is(DemonBlocks.get("camp_stone_hearth"))
                || state.is(DemonBlocks.get("drying_rack")))) return true;
        return stamp.contains("site_wreck", Tag.TAG_COMPOUND) && (state.is(DemonBlocks.get("windbent_planks"))
                || state.is(DemonBlocks.get("stonebark_planks")));
    }

    static @Nullable Site ordinary(ServerLevel level, UUID world, BlockPos pos, BlockState state, LoadedBlocks loaded) {
        if (!(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var surface = fixed.islands(level.getChunkSource().randomState());
        if (surface == null) return null;
        if (state.is(DemonBlocks.get("directional_mine_lamp"))) {
            var caches = surface.caches(pos);
            return caches == null ? null : caches.surveyedMine(pos, state, loaded::receipt);
        }
        for (var plan : surface.footprints(pos.getX(), pos.getZ())) {
            if (verifiedTarget(world, plan, pos, state, loaded::receipt)) return Site.from(plan.site());
        }
        return null;
    }

    static boolean verifiedTarget(UUID world, Footprint plan, BlockPos pos, BlockState state,
                                  Function<ChunkPos, @Nullable CompoundTag> receipts) {
        var expected = plan.surveyTargets().get(pos);
        if (expected == null || !state.is(expected.getBlock())) return false;
        // The player may have relit or doused the original hearth since generation.
        if (state != expected && plan.site().kind() != IslandSites.Kind.HUNTERS) return false;
        return switch (plan.site().kind()) {
            case BONES, SALT_FALL, HUNTERS, WRECK ->
                    plan.chunks().contains(new ChunkPos(pos))
                    && SurveyEvidence.origin(world, plan, receipts) == SurveyEvidence.Origin.CURRENT;
            default -> false;
        };
    }

    private static void survey(ServerPlayer owner, UUID world, Site site) {
        SurveyPrompt.protect(owner);
        var level = owner.serverLevel();
        var data = IslandDiscoveryData.forObservation(level.getDataStorage(),
                level.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
        var result = data == null ? IslandDiscoveryData.Change.UNAVAILABLE
                : data.visit(world, owner.getUUID(), site, SurveyEvidence.Origin.CURRENT);
        if (result == IslandDiscoveryData.Change.COMPLETE)
            owner.displayClientMessage(Component.translatable(MESSAGE + site.id()), true);
        else if (result == IslandDiscoveryData.Change.UNAVAILABLE)
            owner.displayClientMessage(Component.translatable(MESSAGE + "unavailable"), true);
        if (data != null && (result == IslandDiscoveryData.Change.COMPLETE || result == IslandDiscoveryData.Change.ALREADY_SEEN))
            SurveyRewards.afterSurvey(owner, world, data, site);
    }

    /** Check the v1 camp footprint even if the fire was put out. No light or story transition. */
    static boolean originalHearth(ServerLevel level, BlockPos pos, CompoundTag stamp) {
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        if (atlas == null || atlas.seed() != level.getSeed()
                || !stamp.hasUUID("world") || DemonWorlds.identity(level).filter(stamp.getUUID("world")::equals).isEmpty()
                || !stamp.contains("atlas", Tag.TAG_INT) || stamp.getInt("atlas") != DemonAtlas.VERSION
                || !stamp.contains("story", Tag.TAG_BYTE) || stamp.getByte("story") != 1
                || !stamp.contains("col", Tag.TAG_INT) || stamp.getInt("col") != 0
                || !stamp.contains("row", Tag.TAG_INT) || stamp.getInt("row") != 0
                || !samePosition(stamp, "chunk", new ChunkPos(pos).toLong()) || !samePosition(stamp, "camp", pos.asLong()))
            return false;
        var camp = atlas.marks().getFirst();
        return pos.getX() == camp.x() && pos.getZ() == camp.z() - 3
                && pos.getY() == new dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain(atlas, atlas.main())
                        .sample(camp.x(), camp.z()).ground() + 1;
    }

    public static int selectedRelief(ServerPlayer owner) {
        var access = knowledge(owner);
        if (access == null) return 0;
        var selected = access.data().rewards().selection(access.world(), owner.getUUID());
        var atlas = DemonWorlds.active(owner.serverLevel().getServer().overworld().getChunkSource().randomState());
        return IslandSurveyBook.matchesAtlas(atlas, selected) ? selected.mark() : 0;
    }

    /** The diary story pages use only a compact set of observed types. */
    public static Set<Scene> memories(ServerPlayer owner) {
        var access = knowledge(owner);
        return access == null ? Set.of() : access.data().memories(access.world(), owner.getUUID());
    }

    /** The active server player owns the craft, including after returning to Fittoa.
     * The short ID is the local recipe result path, never an arbitrary item or a tier number. */
    public static boolean knowsRuinCraft(ServerPlayer owner, String shortId) {
        var access = knowledge(owner);
        return access != null && access.data().knowsRuinCraft(access.world(), owner.getUUID(), shortId);
    }

    /** Island ornament only. The caller supplies a server-derived atlas identity. */
    public static boolean knowsIslandPattern(ServerPlayer owner, int layoutVersion, boolean main,
                                              int islandColumn, int islandRow) {
        var access = knowledge(owner);
        return access != null && access.data().knowsIslandPattern(access.world(), owner.getUUID(),
                layoutVersion, main, islandColumn, islandRow);
    }

    private record Knowledge(UUID world, IslandDiscoveryData data) {}

    private static @Nullable Knowledge knowledge(ServerPlayer owner) {
        if (owner == null || owner instanceof FakePlayer || owner.isFakePlayer()) return null;
        var server = owner.serverLevel().getServer();
        if (!server.isSameThread() || !owner.isAlive() || owner.isRemoved() || owner.isSpectator()
                || owner.hasDisconnected() || server.getPlayerList().getPlayer(owner.getUUID()) != owner) return null;
        var overworld = server.overworld();
        UUID world = overworld == null ? null : openIdentity(overworld);
        if (world == null) return null;
        var data = overworld.getDataStorage().get(IslandDiscoveryData.FACTORY, IslandDiscoveryData.NAME);
        return data == null ? null : new Knowledge(world, data);
    }

    /** Read a permanent personal completion while the same world's voyage is open. */
    public static boolean completed(ServerPlayer owner, Site site) {
        var overworld = owner.serverLevel().getServer().overworld();
        UUID world = overworld == null ? null : openIdentity(overworld);
        if (world == null) return false;
        var data = overworld.getDataStorage().get(IslandDiscoveryData.FACTORY, IslandDiscoveryData.NAME);
        return data != null && data.completed(world, owner.getUUID(), site);
    }

    /** Use the frozen footprint from DemonWorlds. An unloaded or unstamped shard never qualifies. */
    public static boolean hasOriginalFootprint(ServerLevel level, Footprint footprint) {
        UUID world = openIdentity(level);
        return world != null && hasAllReceipts(world, footprint, new LoadedBlocks(level)::receipt);
    }

    static @Nullable UUID openIdentity(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD || !level.getServer().isSameThread()
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN
                || DemonWorlds.active(level.getChunkSource().randomState()) == null) return null;
        return DemonWorlds.identity(level).orElse(null);
    }

    public static boolean hasAllReceipts(UUID world, Footprint footprint, Function<ChunkPos, @Nullable CompoundTag> loadedReceipt) {
        if (footprint.chunks().isEmpty()) return false;
        var key = footprint.site();
        String name = "site_" + key.kind().name().toLowerCase(Locale.ROOT);
        for (ChunkPos pos : footprint.chunks()) {
            CompoundTag tag = loadedReceipt.apply(pos);
            if (tag == null || !tag.hasUUID("world") || !world.equals(tag.getUUID("world"))
                    || !tag.contains("atlas", Tag.TAG_INT) || tag.getInt("atlas") != key.layoutVersion()
                    || !tag.contains("story", Tag.TAG_BYTE) || tag.getBoolean("story") != key.main()
                    || !tag.contains("col", Tag.TAG_INT) || tag.getInt("col") != key.islandColumn()
                    || !tag.contains("row", Tag.TAG_INT) || tag.getInt("row") != key.islandRow()
                    || !samePosition(tag, "chunk", pos.toLong()) || !tag.contains(name, Tag.TAG_COMPOUND)) return false;

            var site = tag.getCompound(name);
            if (!samePosition(site, "origin", key.centre().asLong()) || !site.contains("verified", Tag.TAG_INT)
                    || site.getInt("verified") <= 0) return false;
            var feet = site.getCompound("anchors");
            var targets = site.getCompound("targets");
            for (var point : footprint.anchors()) {
                if (pos.equals(new ChunkPos(point.feet())) && (!samePosition(feet, point.name(), point.feet().asLong())
                        || !samePosition(targets, point.name(), point.target().asLong()))) return false;
            }
        }
        return true;
    }

    private static boolean samePosition(CompoundTag tag, String key, long expected) {
        return tag.contains(key, Tag.TAG_LONG) && tag.getLong(key) == expected;
    }

    static @Nullable Half reachableSeal(Footprint footprint, BlockPos pos, Vec3 feet, BlockGetter blocks) {
        var seal = sealAt(footprint, pos);
        return seal != null && feet.distanceToSqr(Vec3.atBottomCenterOf(seal.anchor().feet())) <= APPROACH_DISTANCE_SQUARED
                && matchesPanel(blocks, seal.anchor()) ? seal.half() : null;
    }

    private static @Nullable Seal sealAt(Footprint footprint, BlockPos pos) {
        for (Anchor anchor : footprint.anchors()) {
            if (anchor.role() != Role.INVESTIGATE || !anchor.target().equals(pos)) continue;
            for (Half half : Half.values()) if (half.anchor.equals(anchor.name())) return new Seal(anchor, half);
        }
        return null;
    }

    static boolean matchesPanel(BlockGetter blocks, Anchor anchor) {
        var target = anchor.target();
        BlockState panel = blocks.getBlockState(target);
        BlockState expected = DemonBlocks.get("spiral_wall_panel").defaultBlockState();
        if (!panel.is(expected.getBlock())) return false;
        var facing = panel.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var front = target.relative(facing);
        return panel == expected.setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                && front.getX() == anchor.feet().getX() && front.getZ() == anchor.feet().getZ()
                && blocks.getBlockState(target.relative(facing.getOpposite())).is(DemonBlocks.get("charrock_bricks"))
                && blocks.getBlockState(anchor.feet().below()) == anchor.witness();
    }

    static boolean seesPanel(BlockGetter blocks, Vec3 eye, BlockPos pos, BlockHitResult hit, CollisionContext context) {
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) return false;
        Vec3 offset = hit.getLocation().subtract(Vec3.atCenterOf(pos));
        double limit = 0.500001;
        if (!(Math.abs(offset.x) <= limit && Math.abs(offset.y) <= limit && Math.abs(offset.z) <= limit)) return false;
        // Continue a fraction into the thin panel so a hit on its exact face is also accepted.
        Vec3 end = hit.getLocation().add(hit.getLocation().subtract(eye).scale(0.00001));
        var traced = blocks.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, context));
        return traced.getType() == HitResult.Type.BLOCK && traced.getBlockPos().equals(pos);
    }

    /** Expose only already-loaded blocks to the sight test. An unknown cell blocks the trace. */
    record LoadedBlocks(ServerLevel level) implements BlockGetter {
        private @Nullable LevelChunk chunk(ChunkPos pos) {
            return level.getChunkSource().getChunkNow(pos.x, pos.z);
        }

        @Nullable CompoundTag receipt(ChunkPos pos) {
            var chunk = chunk(pos);
            return chunk != null && chunk.hasData(ModAttachments.ISLAND_FEATURES)
                    ? chunk.getData(ModAttachments.ISLAND_FEATURES) : null;
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            var chunk = chunk(new ChunkPos(pos));
            return chunk == null ? Blocks.BEDROCK.defaultBlockState() : chunk.getBlockState(pos);
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getHeight() { return level.getHeight(); }
        @Override public int getMinBuildHeight() { return level.getMinBuildHeight(); }
    }
}
