package dev.joblessreincarnation.worldgen.roa;

import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import com.sun.nio.file.ExtendedOpenOption;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaEnvironmentGameTests {
    // Captured from 69b7ea5f using the published v02 village layout and the native seeded Fittoa height map.
    private static final Map<Long,Map<String,BlockPos>> V1_ANCHORS = Map.of(
            42L, Map.of("village_fork", new BlockPos(24,77,92),
                    "west_bend", new BlockPos(-126,79,92),
                    "avenue_bend", new BlockPos(-142,81,-632),
                    "west_gate", new BlockPos(163,81,-632),
                    "city_origin", new BlockPos(163,77,-719)),
            945601272413284209L, Map.of("village_fork", new BlockPos(24,75,92),
                    "west_bend", new BlockPos(-107,74,92),
                    "avenue_bend", new BlockPos(-114,76,-564),
                    "west_gate", new BlockPos(177,76,-564),
                    "city_origin", new BlockPos(177,72,-651)));

    private static WorldDimensions chosenDimensions(GameTestHelper h) {
        ResourceKey<WorldPreset> preset = ResourceKey.create(Registries.WORLD_PRESET,BuenaVillageLayout.id("fittoa"));
        return h.getLevel().registryAccess().registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(preset)
                .value().createWorldDimensions();
    }

    @GameTest(template="empty")
    public static void savedGeneratorOptsIntoRoaWithEitherStructureSetting(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        var ops = RegistryOps.create(NbtOps.INSTANCE,access);
        var dimensions = chosenDimensions(h);
        for (boolean structures : List.of(false,true)) {
            var options = new WorldOptions(42,structures,false);
            var encoded = (CompoundTag)WorldGenSettings.encode(ops,options,dimensions).getOrThrow();
            var generator = encoded.getCompound("dimensions").getCompound("minecraft:overworld").getCompound("generator");
            h.assertValueEqual(generator.getInt("roa_layout_version"),1,"New preset writes the version beside the other generator fields");
            for (int version : List.of(1,0,2)) {
                if (version == 0) generator.remove("roa_layout_version");
                else generator.putInt("roa_layout_version",version);
                var saved = WorldGenSettings.CODEC.parse(ops,encoded).getOrThrow();
                var restored = (FittoaChunkGenerator)saved.dimensions().overworld();
                h.assertTrue(saved.options().generateStructures()==structures && restored.roaLayoutVersion()==version
                        && RoaEnvironmentData.eligible(Level.OVERWORLD,restored)==(version==1),
                        "Eligibility uses saved version "+version+" with structure toggle "+structures);
                h.assertTrue(!RoaEnvironmentData.eligible(Level.NETHER,restored),"Only the Overworld is eligible");
                var reencoded = (CompoundTag)WorldGenSettings.encode(ops,saved.options(),saved.dimensions()).getOrThrow();
                var again = reencoded.getCompound("dimensions").getCompound("minecraft:overworld").getCompound("generator");
                h.assertTrue(again.equals(generator),"Reopen/save preserves even an unknown positive version and the legacy absent field");
            }
        }
        var ordinary = access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.NORMAL).value().createWorldDimensions();
        h.assertTrue(!RoaEnvironmentData.eligible(Level.OVERWORLD,ordinary.overworld()),"Vanilla preset stays outside this feature");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void separateRoaPlanVariesWithoutChangingTheBuenaLandmarks(GameTestHelper h) {
        var level=h.getLevel();
        var access=level.registryAccess();
        var ops=RegistryOps.create(JsonOps.INSTANCE,access);
        var fixed=(FittoaChunkGenerator)chosenDimensions(h).overworld();
        var oldJson=ChunkGenerator.CODEC.encodeStart(ops,fixed).getOrThrow().getAsJsonObject();
        oldJson.remove("roa_layout_version");
        var old=(FittoaChunkGenerator)ChunkGenerator.CODEC.parse(ops,oldJson).getOrThrow();
        var layout=BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        h.assertValueEqual(layout.hash,"99a0f4305062cbb4c48daf3d5df9563d0d40fc514924ec76b61f76a37a9241b3","Published 0.4 Buena layout bytes");
        h.assertTrue(layout.road(24,92),"Village fork sits on the frozen road mask");
        var gates=new java.util.HashSet<BlockPos>();
        var turns=new java.util.HashSet<BlockPos>();
        for(long seed : List.of(42L,945601272413284209L,-8343181477139119457L)) {
            var noises=access.lookupOrThrow(Registries.NOISE);
            var oldTerrain=old.layout(RandomState.create(old.generatorSettings().value(),noises,seed));
            var terrain=fixed.layout(RandomState.create(fixed.generatorSettings().value(),noises,seed));
            h.assertValueEqual(terrain.landmarks().save(),oldTerrain.landmarks().save(),"All pre-Roa landmarks are identical");
            var plan=BuenaVillagePlan.assess(seed,0,0,terrain.spawn(),layout,
                    (x,z)->new BuenaVillagePlan.Column(terrain.height(x,z),true),-64,320);
            var villageBefore=plan.save(); var startBefore=terrain.landmarks().save();
            var chosen=RoaEnvironment.planV1(seed,plan);
            var marks=chosen.landmarks();
            var golden=V1_ANCHORS.get(seed);
            if (golden!=null) h.assertValueEqual(marks.points(),golden,"Frozen Roa v1 anchors for seed "+seed);
            BlockPos fork=marks.at("village_fork"), turn=marks.at("west_bend"), avenue=marks.at("avenue_bend"), gate=marks.at("west_gate");
            h.assertTrue(fork.equals(new BlockPos(24,plan.height(24,92)+1,92)) && turn.getX()<0 && turn.getZ()==fork.getZ()
                    && avenue.getZ()<0 && avenue.getZ()==gate.getZ() && gate.getX()-avenue.getX()>120,
                    "Leave by the western road away from exams and farms, approach west gate from west");
            h.assertTrue(gate.equals(marks.at("city_origin").offset(0,4,87)), "West seam uses the authored feet coordinates");
            double distance=Math.sqrt(fork.distSqr(turn))+Math.sqrt(turn.distSqr(avenue))+Math.sqrt(avenue.distSqr(gate));
            h.assertTrue(distance>=800 && distance<=1500 && fixed.region().weight(gate.getX(),gate.getZ())==0,
                    "Finite authored corridor ends well outside the starting region");
            h.assertTrue(plan.save().equals(villageBefore) && terrain.landmarks().save().equals(startBefore)
                    && chosen.equals(RoaEnvironment.planV1(seed,BuenaVillagePlan.load(villageBefore))),
                    "Repeat construction from the same unchanged reservation");
            gates.add(gate); turns.add(turn);
        }
        h.assertTrue(gates.size()==3 && turns.size()>1,"Seeds change the city and the route");
        h.succeed();
    }

    // Catch even a write which serializes to identical bytes.
    private static final FileTime ORIGINAL_MTIME = FileTime.fromMillis(946684800000L);

    private static byte[] markOriginal(Path file) throws IOException {
        Files.setLastModifiedTime(file,ORIGINAL_MTIME);
        return Files.readAllBytes(file);
    }

    private static void assertUnchangedAfterSave(GameTestHelper h, DimensionDataStorage store, Path file,
            byte[] original, String message) throws IOException {
        store.save();
        IOUtilities.waitUntilIOWorkerComplete();
        h.assertTrue(Arrays.equals(original,Files.readAllBytes(file)) && ORIGINAL_MTIME.equals(Files.getLastModifiedTime(file)),message);
    }

    @GameTest(template="empty")
    public static void diskRestoreReadsOnlyMatchingRoaDecisions(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"Only use an isolated GameTest world");
        var layout=BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        var plan=BuenaVillagePlan.assess(42,-64,96,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(72,true),-64,320);
        var other=BuenaVillagePlan.assess(42,16,128,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(72,true),-64,320);
        var dir=Files.createTempDirectory(level.getServer().getWorldPath(LevelResource.ROOT),"roa-env-");
        var file=dir.resolve(RoaEnvironmentData.NAME+".dat");
        java.util.function.Supplier<DimensionDataStorage> open=()->new DimensionDataStorage(dir.toFile(),DataFixers.getDataFixer(),level.registryAccess());
        try {
            var store=open.get();
            h.assertTrue(RoaEnvironmentData.resolve(store,dir,42,plan,level,false)==null && Files.notExists(file),
                    "Load without a record does not invent a city");
            store.save();
            IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(Files.notExists(file),"Saving after missing-record restore must not create the file");
            var foreignTag=plan.save(); foreignTag.putString("layout_hash","different-buena-layout");
            var foreign=BuenaVillagePlan.load(foreignTag);
            h.assertTrue(RoaEnvironmentData.resolve(store,dir,42,foreign,level,true)==null,"Do not create a plan for an unrecognized village layout");
            store.save();IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(Files.notExists(file),"Unsupported village creates no file");

            var expected=RoaEnvironmentData.resolve(store,dir,42,plan,level,true);
            h.assertTrue(expected!=null && expected.equals(RoaEnvironmentData.resolve(store,dir,42,plan,level,true)),
                    "Initial spawn can repeat with the same reservation");
            store.save();
            IOUtilities.waitUntilIOWorkerComplete();
            byte[] first=markOriginal(file);
            var restarted=open.get();
            h.assertValueEqual(RoaEnvironmentData.resolve(restarted,dir,42,plan,level,false),expected,"Fresh native storage reload restores the same city");
            h.assertTrue(RoaEnvironmentData.resolve(restarted,dir,43,plan,level,false)==null
                    && RoaEnvironmentData.resolve(restarted,dir,42,other,level,true)==null,
                    "Another seed or village cannot adopt or replace this city");
            assertUnchangedAfterSave(h,restarted,file,first,"Read, mismatch and repeated creation do not rewrite the record");

            h.assertTrue(expected.westGateUpgrade() && expected.save().getInt("city_template_revision") == 2,
                    "Only a fresh reservation opts in to the west gate");
            // 0.5.0 and earlier 0.6.0 trials may have saved anchors but never visited the city.
            for (boolean explicit : List.of(false, true)) {
                var old = expected.save();
                if (explicit) old.putInt("city_template_revision", 1);
                else old.remove("city_template_revision");
                old.putString("unrelated_field", "must survive");
                var holder = new CompoundTag();
                holder.put("data", old);
                NbtIo.writeCompressed(holder, file);
                byte[] previous = markOriginal(file);
                var oldStore = open.get();
                var legacy = RoaEnvironmentData.resolve(oldStore, dir, 42, plan, level, false);
                h.assertTrue(legacy != null && !legacy.westGateUpgrade()
                        && legacy.landmarks().equals(expected.landmarks()) && legacy.layoutVersion() == 1,
                        "Do not upgrade a saved reservation or move the road");
                h.assertValueEqual(RoaEnvironmentData.resolve(oldStore, dir, 42, plan, level, true), legacy,
                        "A repeated spawn callback cannot upgrade a saved city");
                assertUnchangedAfterSave(h, oldStore, file, previous, "Keep the original environment bytes");
            }

            for (String fault : List.of("future_format","future_layout","malformed_seed","different_gate","old_internal_record",
                    "future_template", "template_zero", "template_wrong_type",
                    "wrong_origin","wrong_village_version","wrong_village_hash","missing_anchor","wrong_type","build_ceiling","roof_above_ceiling","outside_corridor")) {
                var payload=expected.save();
                var points=payload.getCompound("landmarks").getCompound("points");
                switch (fault) {
                    case "future_format" -> payload.putInt("format",8);
                    case "future_layout" -> payload.putInt("roa_layout_version",72);
                    case "future_template" -> payload.putInt("city_template_revision",3);
                    case "template_zero" -> payload.putInt("city_template_revision",0);
                    case "template_wrong_type" -> payload.putByte("city_template_revision",(byte)2);
                    case "malformed_seed" -> payload.putString("world_seed","unknown");
                    case "different_gate" -> points.putLong("city_origin",expected.landmarks().at("city_origin").east().asLong());
                    case "old_internal_record" -> {
                        for (String key : List.of("village_origin_x","village_origin_z","village_layout_version","village_layout_hash")) payload.remove(key);
                    }
                    case "wrong_origin" -> payload.putInt("village_origin_x",Integer.MAX_VALUE);
                    case "wrong_village_version" -> payload.putString("village_layout_version","v01");
                    case "wrong_village_hash" -> payload.putString("village_layout_hash","modified");
                    case "missing_anchor" -> points.remove("avenue_bend");
                    case "wrong_type" -> points.putString("west_bend","not a packed position");
                    case "build_ceiling" -> points.putLong("west_gate",new BlockPos(0,level.getMaxBuildHeight(),0).asLong());
                    case "roof_above_ceiling" -> {
                        int rise = level.getMaxBuildHeight() - 47 - expected.landmarks().at("city_origin").getY();
                        for (String name : RoaEnvironment.ANCHORS)
                            points.putLong(name, expected.landmarks().at(name).above(rise).asLong());
                    }
                    case "outside_corridor" -> points.putLong("west_bend",expected.landmarks().at("west_bend").west(1000).asLong());
                }
                var wrapper=new CompoundTag();wrapper.put("data",payload);
                NbtIo.writeCompressed(wrapper,file);
                byte[] original=markOriginal(file);
                var invalid=open.get();
                h.assertTrue(RoaEnvironmentData.resolve(invalid,dir,42,plan,level,false)==null,"Reject "+fault);
                assertUnchangedAfterSave(h,invalid,file,original,"Preserve "+fault+" NBT verbatim");
            }

            var shifted=expected.save();
            var points=shifted.getCompound("landmarks").getCompound("points");
            // The changed final run is still inside the v1 corridor and both ends retain the exact template seam.
            points.putLong("west_gate",expected.landmarks().at("west_gate").east().asLong());
            points.putLong("city_origin",expected.landmarks().at("city_origin").east().asLong());
            shifted.putString("future_extension","preserve this label");
            var wrapper=new CompoundTag();wrapper.put("data",shifted);NbtIo.writeCompressed(wrapper,file);
            byte[] goodBackup=markOriginal(file);
            var shiftedStore=open.get();
            var accepted=RoaEnvironmentData.resolve(shiftedStore,dir,42,plan,level,false);
            h.assertTrue(accepted!=null && accepted.equals(RoaEnvironment.load(shifted)) && !accepted.equals(expected),
                    "Saved legal coordinates are authoritative even when the current algorithm picks different ones");
            assertUnchangedAfterSave(h,shiftedStore,file,goodBackup,"Valid saved deviations and extensions stay byte-identical");

            if (Util.getPlatform()==Util.OS.WINDOWS) {
                var lockedStore=open.get();
                try (var lock=FileChannel.open(file,StandardOpenOption.READ,ExtendedOpenOption.NOSHARE_READ)) {
                    h.assertTrue(lock.isOpen() && RoaEnvironmentData.resolve(lockedStore,dir,42,plan,level,true)==null,
                            "An existing file with read sharing denied cannot be adopted or replaced");
                    lockedStore.save();IOUtilities.waitUntilIOWorkerComplete();
                }
                assertUnchangedAfterSave(h,lockedStore,file,goodBackup,"Read-denied native file has its original timestamp and bytes");
            }
            Files.write(file,new byte[]{0x1f,(byte)0x8b,0});
            byte[] corrupt=markOriginal(file);
            var unreadable=open.get();
            h.assertTrue(RoaEnvironmentData.resolve(unreadable,dir,42,plan,level,false)==null
                    && RoaEnvironmentData.resolve(unreadable,dir,42,plan,level,true)==null,
                    "Neither reopen nor interrupted creation replaces an unreadable file");
            assertUnchangedAfterSave(h,unreadable,file,corrupt,"Preserve unreadable file verbatim");
            Files.write(file,goodBackup);
            var recovered=open.get();
            h.assertValueEqual(RoaEnvironmentData.resolve(recovered,dir,42,plan,level,false),accepted,
                    "Next reopen can use a restored good backup including the original saved deviation");
        } finally {
            IOUtilities.waitUntilIOWorkerComplete();
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
        h.succeed();
    }

    private RoaEnvironmentGameTests() {}
}
