package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.SpiralCarabidEntity.Motion;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.CarabidShelf;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.CarabidHabitat;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpiralCarabidGameTests {
    private static final long SEED = 945601272413284209L;
    private static final String BATCH = "spiralCarabid02";

    @GameTest(template = "empty", batch = BATCH)
    public static void shelfNeedsTheOriginalShallowStoneAndLoadedFossils(GameTestHelper h) {
        var level = h.getLevel();
        var atlas = new DemonAtlas(SEED);
        var kit = level.getServer().getResourceManager();
        MigurdVillage.prepare(kit);
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world query " + method.getName());
                });
        for (boolean structures : new boolean[]{true, false}) {
            var shelf = CarabidShelf.plan(atlas, atlas.main(), structures).orElseThrow();
            h.assertValueEqual(CarabidHabitat.pos(shelf.centre()), new BlockPos(9453, 55, -3464), "Shallow spiral");
            h.assertTrue(CarabidHabitat.awayFromStory(atlas, atlas.main(), shelf), "The hiking road is clear");
            var surface = new IslandSurface(atlas, structures, UUID.randomUUID());
            var chunks = new HashMap<ChunkPos, ProtoChunk>();
            for (var points : List.of(shelf.feet(), shelf.fossils())) for (var point : points) {
                var key = new ChunkPos(CarabidHabitat.pos(point));
                if (chunks.containsKey(key)) continue;
                var chunk = new ProtoChunk(key, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
                var fill = surface.fill(chunk);
                h.assertTrue(fill != null && fill.join() == chunk, "Island terrain");
                chunk.setPersistedStatus(ChunkStatus.CARVERS);
                h.assertTrue(surface.decorate(world, chunk), "Original shelf after carving and decoration");
                chunks.put(key, chunk);
            }
            var places = CarabidHabitat.restingPlaces(shelf, chunks::get);
            h.assertTrue(places.size() >= 2, "A pair fits both structure settings");
            for (var key : chunks.keySet()) {
                h.assertTrue(CarabidHabitat.restingPlaces(shelf, k -> k.equals(key) ? null : chunks.get(k)).isEmpty(),
                        "A cold shard never authorizes a pair");
            }
            var first = places.getFirst();
            var chunk = chunks.get(new ChunkPos(first));
            chunk.setBlockState(first, Blocks.WATER.defaultBlockState(), false);
            h.assertFalse(CarabidHabitat.restingPlaces(shelf, chunks::get).contains(first), "No wet feet");
            chunk.setBlockState(first, Blocks.AIR.defaultBlockState(), false);
            chunk.setBlockState(first.above(), Blocks.STONE.defaultBlockState(), false);
            h.assertFalse(CarabidHabitat.restingPlaces(shelf, chunks::get).contains(first), "Antenna clearance");
            for (var fossil : shelf.fossils().subList(1, shelf.fossils().size())) {
                var at = CarabidHabitat.pos(fossil);
                chunks.get(new ChunkPos(at)).setBlockState(at, Blocks.STONE.defaultBlockState(), false);
            }
            h.assertTrue(CarabidHabitat.restingPlaces(shelf, chunks::get).isEmpty(), "A single fossil is insufficient");
        }
        h.assertTrue(CarabidHabitat.admitted(level) == null, "A normal flat GameTest world cannot start the population");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void onlyFourInlandBiomesAcceptCarabidsAndNoSecondPoolCanSpawnOne(GameTestHelper h) {
        var biomes = h.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        var expected = java.util.Set.of("demon_salt_badlands", "demon_ochre_mesa", "demon_rift_canyon", "demon_blackridge_rim");
        int allowed = 0;
        for (var entry : biomes.entrySet()) {
            var id = entry.getKey().location();
            boolean present = biomes.getHolderOrThrow(entry.getKey()).is(CarabidHabitat.BIOMES);
            if (present) allowed++;
            h.assertTrue(present == (id.getNamespace().equals(JoblessReincarnation.MOD_ID) && expected.contains(id.getPath())),
                    "Habitat allow-list " + id);
            h.assertFalse(entry.getValue().getMobSettings().getMobs(MobCategory.AMBIENT).unwrap().stream()
                    .anyMatch(e -> e.type == ModContent.SPIRAL_CARABID.get()), "No single-spawn bypass " + id);
        }
        h.assertValueEqual(allowed, 4, "The shelf is not tied to a single canyon biome");
        h.succeed();
    }

    private static SpiralCarabidEntity member(GameTestHelper h, UUID world, BlockPos centre, int slot) {
        var bug = ModContent.SPIRAL_CARABID.get().create(h.getLevel());
        bug.setUUID(SpiralCarabidSpawns.id(world, centre, slot));
        bug.moveTo(centre.east(slot * 2).getBottomCenter(), 0, 0);
        bug.bind(world, centre, slot);
        return bug;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void pairIsSharedAndSecondSpawnFailureRollsBackTheFirst(GameTestHelper h) {
        var level = h.getLevel();
        var world = UUID.randomUUID();
        var home = h.absolutePos(new BlockPos(8, 2, 8));
        var a = member(h, world, home, 0);
        var b = member(h, world, home, 1);
        h.assertTrue(!SpiralCarabidSpawns.addPair(a, b, bug -> bug == a && level.addFreshEntity(bug))
                && level.getEntity(a.getUUID()) == null && a.isRemoved() && b.isRemoved(), "No partial pair");
        var x = member(h, world, home, 0);
        var y = member(h, world, home, 1);
        try {
            h.assertTrue(x.getUUID().equals(a.getUUID()) && !x.getUUID().equals(y.getUUID())
                    && !x.getUUID().equals(SpiralCarabidSpawns.id(UUID.randomUUID(), home, 0)), "Stable world/seat identity");
            h.assertTrue(x.getType().getCategory() == MobCategory.AMBIENT && x.getBbWidth() == .70F
                    && x.getBbHeight() == .40F, "Small ambient resident");
            h.assertTrue(SpiralCarabidSpawns.addPair(x, y, level::addFreshEntity)
                    && !SpiralCarabidSpawns.room(level, home), "Second observer cannot create a second pair");
            y.discard();
            h.assertFalse(SpiralCarabidSpawns.room(level, home), "A survivor is not an invitation to clone");
        } finally { x.discard(); y.discard(); }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aMoltIsPersistentAndOnlyItsOwnLandingIsChecked(GameTestHelper h) {
        var level = h.getLevel();
        var centre = h.absolutePos(new BlockPos(8, 2, 8));
        for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++)
            level.setBlock(centre.offset(dx,-1,dz), DemonBlocks.get("ochre_shale").defaultBlockState(), 2);
        var bug = member(h, UUID.randomUUID(), centre, 0);
        var drop = bug.rear();
        var scan = AABB.ofSize(drop, 2, 2, 2);
        h.assertTrue(Math.abs(drop.distanceTo(bug.position()) - .44) < .0001, "Shell is behind the beetle");
        h.assertTrue(SpiralCarabidEntity.shellSpace(level, drop, bug), "Clear dry support");
        var blocked = centre.north();
        level.setBlock(blocked, Blocks.STONE.defaultBlockState(), 2);
        h.assertFalse(SpiralCarabidEntity.shellSpace(level, drop, bug), "Even a partial obstruction stops handover");
        level.setBlock(blocked, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(blocked.below(), Blocks.AIR.defaultBlockState(), 2);
        h.assertFalse(SpiralCarabidEntity.shellSpace(level, drop, bug), "No overhang");
        level.setBlock(blocked.below(), DemonBlocks.get("ochre_shale").defaultBlockState(), 2);
        h.assertTrue(SpiralCarabidEntity.deposit(level, drop, bug), "Natural item entity inserted");
        var shells = level.getEntitiesOfClass(ItemEntity.class, scan, e -> e.getItem().is(DemonSupplies.get("beetle_molt")));
        h.assertValueEqual(shells.size(), 1, "One collectible shell");
        var shell = shells.getFirst();
        try {
            h.assertTrue(shell.getItem().getCount() == 1 && shell.getAge() == Short.MIN_VALUE
                    && !SpiralCarabidEntity.shellSpace(level, drop, bug)
                    && !SpiralCarabidEntity.deposit(level, drop.add(1, 0, 0), bug),
                    "An existing shell excludes the second beetle in this same tick");
            var saved = shell.saveWithoutId(new CompoundTag());
            var restored = new ItemEntity(EntityType.ITEM, level);
            restored.load(saved);
            h.assertTrue(restored.getAge() == Short.MIN_VALUE && restored.getItem().is(DemonSupplies.get("beetle_molt")),
                    "No-despawn age and item survive reloading");
            shell.discard();
            try {
                h.assertTrue(level.addFreshEntity(restored) && !SpiralCarabidEntity.deposit(level, drop, bug),
                        "The restored uncollected shell still prevents a second handover");
            } finally { restored.discard(); }
        } finally { shell.discard(); }
        h.assertTrue(SpiralCarabidEntity.shellSpace(level, drop, bug), "The shell was picked up");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void savedQuietTimeAndRealDamageDoNotReissueShells(GameTestHelper h) {
        var level = h.getLevel();
        var home = h.absolutePos(new BlockPos(8, 2, 8));
        var id = UUID.randomUUID();
        var first = member(h, id, home, 0);
        var second = member(h, id, home, 1);
        int left = first.saveWithoutId(new CompoundTag()).getCompound("JrCarabid").getInt("remaining");
        int right = second.saveWithoutId(new CompoundTag()).getCompound("JrCarabid").getInt("remaining");
        h.assertTrue(left + 24 >= 2400 && right + 24 <= 6000 && left < right, "Staggered first intervals");
        var site = new CarabidCycle.Site() {
            public boolean leave() { return false; }
            public boolean step() { return false; }
            public boolean canShed() { return true; }
            public boolean shed() { throw new AssertionError("No shell before T24 or after injury"); }
        };
        var beginning = first.saveWithoutId(new CompoundTag());
        beginning.getCompound("JrCarabid").putInt("remaining", 2);
        first.load(beginning);
        first.advance(100, true, false, site);
        var quiet = first.saveWithoutId(new CompoundTag());
        h.assertTrue(quiet.getCompound("JrCarabid").getInt("remaining") == 1, "Saved actual quiet ticks");
        first.load(quiet);
        first.advance(90000, true, false, site);
        h.assertTrue(first.visualPhase() == Motion.MOLT && first.motionStartTick() == 90000,
                "Start on the next active tick, independent of elapsed save time");
        var mid = first.saveWithoutId(new CompoundTag());
        first.load(mid);
        first.advance(100000, true, false, site);
        h.assertTrue(first.visualPhase() == Motion.IDLE &&
                first.saveWithoutId(new CompoundTag()).getCompound("JrCarabid").getInt("remaining") == 199,
                "Unfinished animation cannot survive loading");
        first.load(quiet);
        try {
            h.assertTrue(level.addFreshEntity(first), "Real ambient entity");
            first.advance(level.getGameTime(), true, false, site);
            h.assertTrue(first.visualPhase() == Motion.MOLT && first.hurt(level.damageSources().generic(), 1)
                    && first.visualPhase() == Motion.HURT, "Real damage interrupts MOLT");
            first.setTarget(second);
            h.assertTrue(first.getTarget() == null && !first.doHurtTarget(second) && !first.shouldDropLoot()
                    && !first.shouldDropExperience(), "No retaliation, drops or experience");
            first.hurt(level.damageSources().generic(), 100);
            h.assertTrue(!first.isAlive() && first.visualPhase() == Motion.DEATH, "Death overrides the pose");
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, first.getBoundingBox().inflate(2),
                    e -> e.getItem().is(DemonSupplies.get("beetle_molt"))).isEmpty(), "No shell on death");
        } finally { first.discard(); }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void suddenLightAndQuickStepsAlarmButCrouchingDoesNot(GameTestHelper h) {
        h.assertTrue(SpiralCarabidEntity.bright(1, 7) && SpiralCarabidEntity.bright(-1, 12)
                && !SpiralCarabidEntity.bright(1, 3) && !SpiralCarabidEntity.bright(7, 7), "Block light threshold");
        h.assertTrue(SpiralCarabidEntity.hurried(false, false, .2 * .2)
                && SpiralCarabidEntity.hurried(false, true, .1 * .1)
                && !SpiralCarabidEntity.hurried(true, true, .25 * .25)
                && !SpiralCarabidEntity.hurried(false, false, .1 * .1), "Slow and crouched observers stay quiet");
        h.succeed();
    }

    private SpiralCarabidGameTests() {}
}
