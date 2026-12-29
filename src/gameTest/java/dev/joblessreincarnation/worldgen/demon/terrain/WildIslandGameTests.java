package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat.Kind;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Detached atlas-v1 geography. Population, live sight and actual natural births are separate checks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WildIslandGameTests {
    private WildIslandGameTests() {}

    private static final long SEED = 945601272413284209L;
    private static final String BATCH = "wildIsland02";

    @GameTest(template = "empty", batch = BATCH)
    public static void coldWildAndNoDenAreDifferentAndCacheCollisionsCannotSwapOwners(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var a = atlas.wild(8,-3).orElseThrow();
        var b = atlas.wild(3,-2).orElseThrow();
        var surface = new IslandSurface(atlas,true,UUID.randomUUID());
        var salt = new BlockPos(96992,77,-36378);
        h.assertTrue(a.x()==96968 && a.z()==-36416 && a.radius()==1536
                && b.x()==35224 && b.z()==-22576 && b.radius()==1792, "Wrong exploration fixtures");
        h.assertTrue(((11*a.col()+23*a.row()) & 31)==((11*b.col()+23*b.row()) & 31), "Same area cache slot");
        cold(h,surface,salt);
        var first = ready(h,surface,a);
        var plots = new IslandSites(atlas,first.terrain(),true);
        h.assertTrue(plots.all().stream().noneMatch(s -> s.kind()==IslandSites.Kind.DEN)
                && first.awayFromDen(salt.getX(),salt.getZ()), "A published island can have no den");
        h.assertTrue(!first.story() && first.contains(a.x(),a.z()) && !first.contains(b.x(),b.z())
                && !first.contains(atlas.main().x(),atlas.main().z()), "Coverage belongs to one island");
        for (var site:plots.all()) {
            h.assertFalse(first.outsideSites(site.x(),site.z()) || WildHabitat.chaseColumn(surface,site.x(),site.z()),
                    "Retaliation cannot enter a reserved site");
        }
        // A hot layout must not warm a second cell or even touch the detached chunk provider.
        cold(h,surface,new BlockPos(b.x(),86,b.z()));
        var second = ready(h,surface,b);
        var den = new IslandSites(atlas,second.terrain(),true).all().stream()
                .filter(s -> s.kind()==IslandSites.Kind.DEN).findFirst().orElseThrow();
        h.assertTrue(!second.awayFromDen(den.x()+64,den.z()) && second.awayFromDen(den.x()+65,den.z()),
                "The exploration den still owns the inclusive 64-block exclusion");
        for (var kind:Kind.values()) {
            h.assertFalse(WildHabitat.safeColumn(surface,den.x()+64,den.z(),kind),"Crossed the den buffer");
        }
        h.assertFalse(WildHabitat.chaseColumn(surface,den.x()+64,den.z()),"Retaliation erased the den");
        var retained = surface.habitat(a.x(),a.z());
        h.assertTrue(retained==null || retained.island().equals(a),"Aliased another published geometry");
        h.assertFalse(second.contains(salt.getX(),salt.getZ()),"Foreign salt channel");
        h.assertTrue(ready(h,surface,a).awayFromDen(salt.getX(),salt.getZ()),"Restored owner has no den");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void wildHotSeamsUseRealGroundAndRejectIncompletePads(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var island = atlas.wild(8,-3).orElseThrow();
        for (boolean structures:new boolean[]{true,false}) {
            var surface = new IslandSurface(atlas,structures,UUID.randomUUID());
            var place = ready(h,surface,island);
            var dry = seam(h,surface,Kind.ADULT);
            verify(h,surface,dry,Kind.ADULT);
            verify(h,surface,dry,Kind.TORTOISE);
            h.assertFalse(dry.admits(Kind.ACID_WOLF),"No hunter on a dry plateau");
            var acid = seam(h,surface,Kind.ACID_WOLF);
            verify(h,surface,acid,Kind.ACID_WOLF);
            h.assertFalse(acid.admits(Kind.TORTOISE) || acid.admits(Kind.ADULT),"No grazers on salt");
            int x=acid.feet().getX(), z=acid.feet().getZ();
            h.assertTrue(place.terrain().sample(x,z).salt() && WildHabitat.chaseColumn(surface,x,z)
                    && !WildHabitat.safeColumn(surface,x,z,Kind.ADULT), "Salt remains species-specific");
            int shore=island.x()+(int)Math.floor(island.shore(0))-1;
            var coast=place.terrain().sample(shore,island.z());
            h.assertTrue(!coast.sea() && coast.region()==IslandTerrain.Region.COAST
                    && !WildHabitat.safeColumn(surface,shore,island.z(),Kind.TORTOISE)
                    && !WildHabitat.safeColumn(surface,shore,island.z(),Kind.ADULT),
                    "The dry side of the coast is not grazing land");
            for (int radius:new int[]{island.radius()+256,island.reach()-64,island.reach()+1}) {
                var edge = new BlockPos(island.x()+radius,75,island.z());
                var column = place.terrain().sample(edge.getX(),edge.getZ());
                h.assertTrue(column.sea() || column.blend()!=1, "Expected sea, blend or exterior");
                denied(h,surface,edge);
            }
            h.assertTrue(surface.treantTerrain()==null, "No story layout needed to inspect a wild island");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void storyBandAndRoadExceptionsKeepTheirPreviousBoundaries(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas,true,UUID.randomUUID());
        var place = ready(h,surface,atlas.main());
        h.assertTrue(place.story() && place.terrain()==surface.treantTerrain(),"Expected the existing main terrain");
        var origin=atlas.marks().getFirst();
        boolean checked=false;
        for (int dx:new int[]{-1,1}) {
            int z=origin.z()-3;
            int x=origin.x()+392*dx;
            if (!WildHabitat.band(atlas,x,z,Kind.ADULT)) continue;
            h.assertFalse(WildHabitat.band(atlas,x-dx,z,Kind.TORTOISE) || WildHabitat.band(atlas,x,z,Kind.ACID_WOLF),
                    "391/392 and the predator's inner exclusion");
            checked=true;
        }
        h.assertTrue(checked,"No unobstructed 392 boundary control");
        var den=Objects.requireNonNull(surface.coyoteDen());
        for (var p:new BlockPos[]{new BlockPos(7096,87,-2823),new BlockPos(7310,77,-2086),
                new BlockPos(8121,86,-3178),new BlockPos(8168,86,-3177),new BlockPos(den.x()+64,den.y(),den.z())}) {
            int x=p.getX(), z=p.getZ();
            var c=surface.treantTerrain().sample(x,z);
            boolean base=CoyoteHabitat.outsideDen(den,x,z) && c.blend()==1 && !c.sea();
            for (var kind:Kind.values()) {
                boolean expected=base && WildHabitat.band(atlas,x,z,kind) && !c.trail()
                        && (kind==Kind.ACID_WOLF || !c.salt()) && surface.treantMarginsClear(x,z);
                h.assertTrue(WildHabitat.safeColumn(surface,x,z,kind)==expected,"Story travel "+kind+" at "+p);
            }
            boolean chase=base && StoneTreantHabitat.inBand(atlas,x,z)
                    && StoneTreantHabitat.Margins.outsideSites(surface,x,z);
            h.assertTrue(WildHabitat.chaseColumn(surface,x,z)==chase,"Story retaliation at "+p);
        }
        h.succeed();
    }

    private static IslandSurface.Habitat ready(GameTestHelper h,IslandSurface surface,DemonAtlas.Island island) {
        // Off-thread precomputation for this detached fixture only; no world reference crosses threads.
        boolean done=CompletableFuture.supplyAsync(() -> surface.prepareHabitat(island),Util.backgroundExecutor()).join();
        var place=surface.habitat(island.x(),island.z());
        h.assertTrue(done && place!=null && place.island().equals(island),"Cold or mismatched detached habitat");
        return Objects.requireNonNull(place);
    }

    private static void cold(GameTestHelper h,IslandSurface surface,BlockPos feet) {
        h.assertTrue(surface.habitat(feet.getX(),feet.getZ())==null,"Expected a cold slot");
        denied(h,surface,feet);
        h.assertTrue(surface.habitat(feet.getX(),feet.getZ())==null,"Admission constructed a cold layout");
    }

    private static void denied(GameTestHelper h,IslandSurface surface,BlockPos feet) {
        for (var kind:Kind.values()) {
            h.assertFalse(WildHabitat.safeColumn(surface,feet.getX(),feet.getZ(),kind)
                    || WildHabitat.spawnTerrain(surface,feet,kind,at -> {
                        throw new AssertionError("Unexpected detached chunk lookup "+at);
                    }),"Accepted "+kind+" at "+feet);
        }
        h.assertFalse(WildHabitat.chaseColumn(surface,feet.getX(),feet.getZ()),"Cold/wet pursuit");
    }

    // Small, fixed seam windows in a salt gully and on a level highland. Let the actual
    // biome selector, decoration and live floor checks decide which candidate qualifies.
    private static Patch seam(GameTestHelper h,IslandSurface surface,Kind kind) {
        boolean acid=kind==Kind.ACID_WOLF;
        var windows=acid
                ? new int[][]{{96992,-36378},{96992,-36364},{97008,-36364},{96960,-36348}}
                : new int[][]{{96864,-36458},{96848,-36396},{96848,-36380},{96992,-36300}};
        for (var window:windows) {
            int x=window[0], z=window[1];
            var place=Objects.requireNonNull(surface.habitat(x,z));
            var area=patch(h,surface,new BlockPos(x,80,z),kind.radius);
            int base=z & ~15;
            for (int v=base+3;v<=base+12;v++) {
                var column=place.terrain().sample(x,v);
                if (acid && !column.salt()) continue;
                var feet=new BlockPos(x,column.ground()+1,v);
                var test=new Patch(surface,feet,area.chunks(),area.selector());
                if (test.admits(kind)) return test;
            }
        }
        throw new AssertionError("No intact "+kind+" pad on the selected exploration seams");
    }

    private static void verify(GameTestHelper h,IslandSurface surface,Patch patch,Kind kind) {
        var feet=patch.feet();
        var own=patch.chunks().get(new ChunkPos(feet));
        h.assertTrue(own!=null && patch.chunks().size()==2 && patch.admits(kind)
                && WildHabitat.safeColumn(surface,feet.getX(),feet.getZ(),kind)
                && !WildHabitat.band(surface.atlas(),feet.getX(),feet.getZ(),kind),
                "A real detached wild site outside the old story band: "+kind);
        h.assertFalse(WildHabitat.spawnTerrain(surface,feet,kind,p -> p.equals(own.getPos()) ? own : null)
                || WildHabitat.spawnTerrain(surface,feet,kind,p -> own),"Missing or aliased seam neighbour");
        var outer=feet.west(kind.radius);
        var other=patch.chunks().get(new ChunkPos(outer));
        h.assertTrue(other!=null && other!=own,"Exercise the opposite chunk");
        var spot=Objects.requireNonNull(surface.habitat(feet.getX(),feet.getZ()));
        var ground=outer.atY(spot.terrain().sample(outer.getX(),outer.getZ()).ground());
        for (var pos:new BlockPos[]{ground,ground.above()}) {
            var original=other.getBlockState(pos);
            try {
                var changed=pos.equals(ground) ? Blocks.STONE : Blocks.WATER;
                other.setBlockState(pos,changed.defaultBlockState(),false);
                h.assertFalse(patch.admits(kind),"Changed outer column admitted "+kind+" at "+pos);
            } finally {
                other.setBlockState(pos,original,false);
            }
            h.assertTrue(patch.admits(kind),"Restored seam did not recover "+kind);
        }
    }

    private static Patch patch(GameTestHelper h, IslandSurface surface, BlockPos feet, int r) {
        var level = h.getLevel();
        var seed = surface.atlas().seed();
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> seed;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        for (int x = (feet.getX() - r) >> 4; x <= (feet.getX() + r) >> 4; x++) {
            for (int z = (feet.getZ() - r) >> 4; z <= (feet.getZ() + r) >> 4; z++) {
                var at = new ChunkPos(x, z);
                var part = new ProtoChunk(at, UpgradeData.EMPTY, level, registry, null);
                var filled = surface.fill(part);
                h.assertTrue(filled != null && filled.join() == part, "Island fill at " + at);
                part.setPersistedStatus(ChunkStatus.CARVERS);
                h.assertTrue(surface.decorate(world, part), "Island FEATURES at " + at);
                part.setPersistedStatus(ChunkStatus.FEATURES);
                chunks.put(at, part);
            }
        }
        var badlands = registry.getHolderOrThrow(ResourceKey.create(Registries.BIOME,
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon_salt_badlands")));
        var mesa = registry.getHolderOrThrow(CoyoteHabitat.MESA);
        var canyon = registry.getHolderOrThrow(ResourceKey.create(Registries.BIOME,
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon_rift_canyon")));
        var other = registry.getHolderOrThrow(Biomes.PLAINS);
        var selector = new BiomeManager((x, y, z) -> switch (surface.region(x << 2, z << 2)) {
            case BADLANDS -> badlands;
            case MESA -> mesa;
            case CANYON -> canyon;
            default -> other;
        }, BiomeManager.obfuscateSeed(seed));
        return new Patch(surface, feet, chunks, selector);
    }

    private record Patch(IslandSurface surface, BlockPos feet, Map<ChunkPos, ProtoChunk> chunks, BiomeManager selector) {
        boolean admits(Kind kind) {
            return WildHabitat.accepts(kind, selector.getBiome(feet))
                    && WildHabitat.spawnTerrain(surface, feet, kind, chunks::get);
        }
    }
}
