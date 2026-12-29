package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.reward.DemonChests;
import dev.joblessreincarnation.worldgen.demon.reward.DenGround;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import dev.joblessreincarnation.worldgen.demon.site.IslandChart;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The flat GameTest server cannot issue a Fittoa click. Verify real detached FEATURES, then
 * exercise the post-verification receipt on connected players, never a synthetic win. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenClueGameTests {
    private static final String BATCH = "denClue04";
    private static final long SEED = 945601272413284209L;
    private static final String PACK = "creature_pax_coyote";
    private static final BlockPos PLAYER = new BlockPos(4, 2, 1);
    private static final BlockPos PEER = new BlockPos(6, 2, 5);

    private DenClueGameTests() {}

    private static DiaryHistory history(ServerPlayer p) {
        return p.hasData(ModAttachments.DIARY) ? p.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
    }

    private static DiaryHistory reload(DiaryHistory old) {
        return DiaryHistory.CODEC.parse(NbtOps.INSTANCE, DiaryHistory.CODEC.encodeStart(NbtOps.INSTANCE, old)
                .getOrThrow()).getOrThrow();
    }

    private static boolean sighted(ServerPlayer player) {
        return DiaryFacts.read(player).earned().contains(DiaryFacts.Fact.CREATURE_PAX_COYOTE);
    }

    private static void forgetSession(ServerPlayer p) {
        PlayerDiary.logout(new PlayerEvent.PlayerLoggedOutEvent(p));
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 300)
    public static void authenticatedChestUnlocksOnlyTheLocalClueAndNotTheThreeSeals(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(PLAYER).getBottomCenter());
            var other = party.add(h.absolutePos(PEER).getBottomCenter());
            try {
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    var world = DemonWorlds.identity(level).orElseThrow();
                    var surface = new IslandSurface(atlas, true, world);
                    var den = generated(h, world, surface);
                    var original = new DiaryHistory(List.of("future:keep", "birth"), true);
                    owner.setData(ModAttachments.DIARY, original);
                    var hidden = project(owner, world, surface, den.chest());
                    h.assertTrue(hidden.den() == -1 && hidden.seals().size() == 3 && hidden.visitedOnly(),
                            "Unknown den still has exactly the three ordinary map slots");
                    WildNotes.inspectedChest(owner);
                    var recorded = history(owner);
                    h.assertTrue(recorded.issued() && recorded.memoryIds().equals(original.memoryIds())
                            && recorded.wildNotes().size() == 1 && WildNotes.knowsCoyote(owner) && !sighted(owner),
                            "A clasp is a clue, not an animal sighting or a new diary page");
                    WildNotes.inspectedChest(owner);
                    h.assertTrue(history(owner) == recorded && !WildNotes.knowsCoyote(other), "Idempotent and private");
                    var received = project(owner, world, surface, den.chest());
                    h.assertTrue(received.den() == -2 && received.visitedOnly() && !received.complete()
                            && received.seals().equals(hidden.seals()) && received.extras().equals(hidden.extras())
                            && !received.next() && IslandDiscovery.memories(owner).isEmpty() && !DenRewards.knows(owner),
                            "Clue survives the real diary codec without a survey stamp, victory or craft");
                    h.assertTrue(project(other, world, surface, den.chest()).equals(hidden), "Guest saw another clue");
                });
            } finally {
                forgetSession(owner);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void clueRequiresAnOpenWorldAndSurvivesDeathOnlyForItsOwner(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(PLAYER).getBottomCenter());
            var other = party.add(h.absolutePos(PEER).getBottomCenter());
            try {
                DemonMusicAdmission.check(level, DemonWorlds.Phase.SEALED, atlas, true, () -> {
                    WildNotes.inspectedChest(owner);
                    h.assertTrue(history(owner).wildNotes().isEmpty() && !WildNotes.knowsCoyote(owner), "Before opening");
                });
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    owner.setData(ModAttachments.DIARY, new DiaryHistory(List.of(PACK, "den_witness"), false));
                    h.assertFalse(WildNotes.knowsCoyote(owner) || sighted(owner), "Copied names do not count");
                    WildNotes.inspectedChest(owner);
                    var source = reload(history(owner));
                    other.copyAttachmentsFrom(owner, true);
                    h.assertTrue(history(other).equals(source) && !WildNotes.knowsCoyote(other) && !sighted(other),
                            "Real death-copy keeps data but cannot confer another player's clue");
                    owner.removeData(ModAttachments.DIARY);
                    owner.copyAttachmentsFrom(other, true);
                    h.assertTrue(history(owner).equals(source) && WildNotes.knowsCoyote(owner) && !sighted(owner),
                            "Death-copy back to the same reader restores the original proof");
                    owner.setData(ModAttachments.DIARY, reload(history(owner)));
                    h.assertTrue(WildNotes.knowsCoyote(owner), "Same reader NBT reload");
                    var connection = owner.connection;
                    try {
                        owner.connection = other.connection;
                        h.assertFalse(WildNotes.knowsCoyote(owner), "A stale reader cannot use an existing proof");
                    } finally {
                        owner.connection = connection;
                    }
                });
                // check() creates a distinct verified save identity even with exactly the same seed.
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                    h.assertFalse(WildNotes.knowsCoyote(owner) || sighted(owner), "Old world proof in a new world");
                });
            } finally {
                forgetSession(owner);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sightedWolfAndChestRemainIndependentAcrossReaders(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var wolf = Objects.requireNonNull(ModContent.PAX_COYOTE.get().create(level));
        var barrier = new BlockPos(4, 2, 3);
        try (var party = new StoneTreantParty(h)) {
            var hidden = party.add(h.absolutePos(PLAYER).getBottomCenter());
            var watcher = party.add(h.absolutePos(PEER).getBottomCenter());
            wolf.moveTo(h.absolutePos(new BlockPos(4, 2, 5)).getBottomCenter());
            h.assertTrue(level.addFreshEntity(wolf), "Live coyote");
            h.setBlock(barrier, Blocks.STONE);
            h.setBlock(barrier.above(), Blocks.STONE);
            try {
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                    WildNotes.observe(wolf, null);
                    h.assertTrue(!WildNotes.knowsCoyote(hidden) && !sighted(hidden)
                            && WildNotes.knowsCoyote(watcher) && sighted(watcher), "Only the unblocked reader sees it");
                    var observation = reload(history(watcher));
                    hidden.setData(ModAttachments.DIARY, observation);
                    h.assertFalse(WildNotes.knowsCoyote(hidden) || sighted(hidden), "Copied full sighting proof");
                    hidden.removeData(ModAttachments.DIARY);
                    WildNotes.inspectedChest(hidden);
                    h.assertTrue(WildNotes.knowsCoyote(hidden) && !sighted(hidden), "A separate chest-only reader");
                    h.setBlock(barrier, Blocks.AIR);
                    h.setBlock(barrier.above(), Blocks.AIR);
                    WildNotes.observe(wolf, hidden.getUUID());
                    WildNotes.observe(wolf, hidden.getUUID());
                    var both = reload(history(hidden));
                    h.assertTrue(sighted(hidden) && both.wildNotes().size() == 2
                            && both.memoryIds().stream().filter(PACK::equals).count() == 1
                            && history(watcher).equals(observation), "One chest and one sighting, one creature page");
                    var view = DiaryNodes.current(level.getServer().getResourceManager()).view(both, DiaryFacts.read(hidden));
                    h.assertTrue(view.pages().stream().filter(p -> PACK.equals(p.id())).count() == 1
                            && IslandDiscovery.memories(hidden).isEmpty(), "Real sighting never signs a survey");
                    var link = watcher.connection.getConnection().channel();
                    h.assertTrue(WildNotes.knowsCoyote(watcher) && link instanceof EmbeddedChannel && link.isOpen(),
                            "The original connected reader has proof");
                    link.close().syncUninterruptibly();
                    h.assertFalse(WildNotes.knowsCoyote(watcher), "No knowledge lookup on a disconnected identity");
                    WildNotes.inspectedChest(watcher);
                    h.assertValueEqual(history(watcher), observation, "No new chest proof after disconnection");
                });
            } finally {
                forgetSession(hidden);
            }
        } finally {
            wolf.discard();
            h.setBlock(barrier, Blocks.AIR);
            h.setBlock(barrier.above(), Blocks.AIR);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void placedBoxAndInvalidReadersCannotCreateAClue(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var box = new BlockPos(4, 2, 3);
        try (var party = new StoneTreantParty(h)) {
            var p = party.add(h.absolutePos(PLAYER).getBottomCenter());
            var other = party.add(h.absolutePos(PEER).getBottomCenter());
            h.setBlock(box, DemonChests.get("coyote_seal_chest"));
            try {
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                    var pos = h.absolutePos(box);
                    var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
                    IslandDiscovery.onRightClickBlock(new PlayerInteractEvent.RightClickBlock(p, InteractionHand.MAIN_HAND, pos, hit));
                    h.assertTrue(DenGround.at(level, pos) == null && history(p).wildNotes().isEmpty(), "Player-placed box");
                    other.setGameMode(GameType.SPECTATOR);
                    WildNotes.inspectedChest(other);
                    h.assertTrue(other.isSpectator() && history(other).wildNotes().isEmpty(), "Spectator");
                    p.setHealth(0);
                    WildNotes.inspectedChest(p);
                    h.assertTrue(history(p).wildNotes().isEmpty(), "Dead reader");
                    p.setHealth(p.getMaxHealth());
                    var old = p.connection;
                    try {
                        p.connection = other.connection;
                        WildNotes.inspectedChest(p);
                        h.assertTrue(history(p).wildNotes().isEmpty(), "Connection now belongs to another actor");
                    } finally {
                        p.connection = old;
                    }
                    var link = p.connection.getConnection().channel();
                    h.assertTrue(link instanceof EmbeddedChannel && link.isOpen(), "Only close our test channel");
                    link.close().syncUninterruptibly();
                    WildNotes.inspectedChest(p);
                    h.assertTrue(history(p).wildNotes().isEmpty() && !WildNotes.knowsCoyote(p), "Disconnected reader");
                });
            } finally {
                forgetSession(p);
                forgetSession(other);
            }
        } finally {
            h.setBlock(box, Blocks.AIR);
        }
        h.succeed();
    }

    // The two production entry points below are intentionally package-private. Keep that boundary in production.
    private static DenGround generated(GameTestHelper h, UUID world, IslandSurface surface) {
        var level = h.getLevel();
        var main = surface.atlas().main();
        var centre = new BlockPos(main.x(), 0, main.z());
        var chest = Objects.requireNonNull(surface.caches(centre).plannedDen(world, main));
        var site = surface.footprints(main.x(), main.z()).stream().filter(f -> f.site().kind() == IslandSites.Kind.DEN)
                .findFirst().orElseThrow();
        var keys = new HashSet<>(site.chunks());
        keys.add(new ChunkPos(chest));
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        var gen = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSeed" -> SEED;
                    case "registryAccess" -> level.registryAccess();
                    default -> throw new AssertionError("Unexpected world read " + method.getName());
                });
        for (var key : keys) {
            var part = new ProtoChunk(key, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
            h.assertTrue(surface.fill(part).join() == part, "Detached formation");
            part.setPersistedStatus(ChunkStatus.CARVERS);
            h.assertTrue(surface.decorate(gen, part), "Detached original feature");
            part.setPersistedStatus(ChunkStatus.FEATURES);
            chunks.put(key, part);
        }
        var boxChunk = chunks.get(new ChunkPos(chest));
        var tag = Objects.requireNonNull(boxChunk.getBlockEntityNbtForSaving(chest, level.registryAccess()));
        var box = Objects.requireNonNull(BlockEntity.loadStatic(chest, boxChunk.getBlockState(chest), tag.copy(), level.registryAccess()));
        try {
            var check = DenGround.class.getDeclaredMethod("verify", UUID.class, IslandSurface.class, BlockPos.class,
                    Function.class, Function.class);
            check.setAccessible(true);
            Function<ChunkPos, ProtoChunk> parts = chunks::get;
            Function<BlockPos, BlockEntity> entity = p -> p.equals(chest) ? box : null;
            Function<BlockPos, BlockEntity> missing = p -> null;
            h.assertTrue(check.invoke(null, world, surface, chest, parts, missing) == null, "No chest entity, no proof");
            var den = (DenGround) check.invoke(null, world, surface, chest, parts, entity);
            h.assertTrue(den != null && world.equals(den.world()) && den.chest().equals(chest), "Real chest and all shards");
            return den;
        } catch (ReflectiveOperationException fail) {
            throw new AssertionError("DenGround.verify", fail);
        }
    }

    private static SeaChart.Island project(ServerPlayer p, UUID world, IslandSurface surface, BlockPos chest) {
        try {
            var dataType = Class.forName(IslandChart.class.getPackageName() + ".IslandDiscoveryData");
            var method = IslandChart.class.getDeclaredMethod("project", UUID.class, UUID.class, dataType,
                    IslandSurface.class, ResourceKey.class, Vec3.class, Predicate.class, BooleanSupplier.class, BiPredicate.class);
            method.setAccessible(true);
            Predicate<DemonAtlas.Island> border = i -> true;
            BooleanSupplier known = () -> WildNotes.knowsCoyote(p);
            BiPredicate<UUID, BlockPos> won = (id, box) -> {
                if (!p.getUUID().equals(id) || !box.equals(chest)) throw new AssertionError("Wrong reader or chest");
                return DenRewards.won(p.serverLevel(), id, box);
            };
            var read = IslandChart.class.getDeclaredMethod("data", ServerPlayer.class);
            read.setAccessible(true);
            var chart = (SeaChart) method.invoke(null, world, p.getUUID(), read.invoke(null, p), surface, Level.OVERWORLD,
                    chest.getBottomCenter(), border, known, won);
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                var packet = new DiarySnapshotPayload(1, List.of(), java.util.Optional.empty(), false, false, chart);
                DiarySnapshotPayload.STREAM_CODEC.encode(buf, packet);
                var back = DiarySnapshotPayload.STREAM_CODEC.decode(buf);
                if (buf.isReadable() || !back.equals(packet)) throw new AssertionError("Changed personal chart on wire");
                return back.chart().islands().stream().filter(SeaChart.Island::here).findFirst().orElseThrow();
            } finally {
                buf.release();
            }
        } catch (ReflectiveOperationException fail) {
            throw new AssertionError("IslandChart.project", fail);
        }
    }
}
