package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.demon.portal.PortalRulesTest;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSitesTest;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonAtlasGameTests {
    private static final long SEED = 945601272413284209L;

    // Also keep the standalone Java entry points usable outside the game harness.
    @GameTest(template="empty")
    public static void portalPolicyAndSingleUseOffers(GameTestHelper h) {
        PortalRulesTest.main(new String[0]);
        h.succeed();
    }

    @GameTest(template="empty")
    public static void seededSurfaceAccessAndFallbacks(GameTestHelper h) {
        IslandSitesTest.main(new String[0]);
        h.succeed();
    }

    @GameTest(template="empty")
    public static void atlasVersionSurvivesBothStructureModesAndLegacyNbt(GameTestHelper h) {
        var access = h.getLevel().registryAccess();
        var ops = RegistryOps.create(NbtOps.INSTANCE,access);
        var dims = access.registryOrThrow(Registries.WORLD_PRESET)
                .getHolderOrThrow(ResourceKey.create(Registries.WORLD_PRESET,BuenaVillageLayout.id("fittoa")))
                .value().createWorldDimensions();
        for (boolean structures : List.of(false,true)) {
            var input = (CompoundTag) WorldGenSettings.encode(ops,new WorldOptions(SEED,structures,false),dims).getOrThrow();
            var g = generator(input);
            h.assertTrue(g.contains("demon_atlas",Tag.TAG_INT) && g.getInt("demon_atlas") == 1,"Explicit integer atlas");
            for (int ver : new int[]{1,0,2,-1}) {
                if (ver == 0) g.remove("demon_atlas");
                else if (ver == -1) g.putString("demon_atlas","unreadable");
                else g.putInt("demon_atlas",ver);
                var saved = WorldGenSettings.CODEC.parse(ops,input).getOrThrow();
                var fixed = (FittoaChunkGenerator)saved.dimensions().overworld();
                h.assertTrue(fixed.atlasVersion() == ver && saved.options().generateStructures() == structures,
                        "Read version " + ver + " independent of structures");
                var output = (CompoundTag)WorldGenSettings.encode(ops,saved.options(),saved.dimensions()).getOrThrow();
                h.assertTrue(g.equals(generator(output)),"Unknown and missing values are preserved");
            }
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void villageRejectedBeforeAdmissionDoesNotReportCorruption(GameTestHelper h) {
        var data = new CompoundTag();
        data.putInt("format",1);
        data.putBoolean("eligible",true);
        data.putBoolean("paired_creation",true);
        data.putString("note","no_suitable_unbuilt_site");
        var lookup = h.getLevel().registryAccess();
        var unbuilt = dev.joblessreincarnation.worldgen.buena.BuenaVillageData.load(data,lookup);
        h.assertTrue(DemonWorlds.confirmedNoSite(unbuilt),"A clean fixed-site rejection is a placement failure");
        data.putString("note","pending");
        h.assertTrue(!DemonWorlds.confirmedNoSite(dev.joblessreincarnation.worldgen.buena.BuenaVillageData.load(data,lookup)),
                "Pending is not a rejected site");
        data.putString("note","no_suitable_unbuilt_site");
        data.putInt("format",999);
        h.assertTrue(!DemonWorlds.confirmedNoSite(dev.joblessreincarnation.worldgen.buena.BuenaVillageData.load(data,lookup)),
                "Damage cannot hide behind the no-site message");
        h.succeed();
    }

    private static CompoundTag generator(CompoundTag input) {
        return input.getCompound("dimensions").getCompound("minecraft:overworld").getCompound("generator");
    }

    @GameTest(template="empty")
    public static void atlasGeometryCannotSilentlyShift(GameTestHelper h) {
        var a = new DemonAtlas(SEED);
        var p = a.main();
        h.assertTrue(p.x() == 8360 && p.z() == -3072 && p.radius() == 2048,"Story island v1");
        h.assertTrue(a.marks().get(1).equals(new DemonAtlas.Point(7988,-3047)),"Village v1");
        h.assertTrue(a.wild(0,0).isEmpty(),"No wild centre in start");
        h.assertTrue(DemonAtlas.column(88-6145)==-1 && DemonAtlas.row(352-6144)==0,"Floor division");
        h.assertTrue(!a.intersects(0,0,1,1) && a.intersects(p.x(),p.z(),p.x(),p.z()),"Start vs. sealed centre");
        int x0 = p.x()-4000, x1 = p.x()+4000, z = p.z()+p.gate();
        h.assertTrue(a.swept(x0,z,x0,z,x1,z,x1,z),"Tangency in the middle of the segment");
        h.assertTrue(!a.swept(x0,z+.01,x0,z+.01,x1,z+.01,x1,z+.01),"Clear tangent");
        h.assertTrue(a.swept(x0,z+1,x0+1,z+2,x1,z-2,x1+1,z+2),"Changing hitbox");
        h.assertTrue(a.intersects(Double.NaN,0,0,0) && a.swept(-100000,0,-99999,1,100000,0,100001,1),"Bound bad inputs");
        h.assertTrue(!new DemonAtlas(SEED,new DemonAtlas.Limits(-1024,-1024,1024,1024)).hasRoom(),"No partial story island");
        h.succeed();
    }

    private static VoyageService.Shore shore(DemonAtlas atlas, VoyagePass.Place place) {
        var box = net.minecraft.world.phys.AABB.ofSize(place.feet().add(0,.9,0),.6,1.8,.6);
        return VoyageService.shore(atlas, box, place.feet());
    }

    @GameTest(template="empty")
    public static void onlyMainIslandNeedsCampForDeparture(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var camp = VoyageLanding.campSpots(atlas).getFirst();
        var wild = atlas.wild(2,0).orElseThrow();
        h.assertTrue(wild.x()==25240 && wild.z()==1920, "Field seed remote island drift");
        h.assertTrue(shore(atlas, camp) == VoyageService.Shore.CAMP
                && shore(atlas,new VoyagePass.Place(camp.feet().add(24,0,0),0,0)) == VoyageService.Shore.CAMP
                && shore(atlas,new VoyagePass.Place(camp.feet().add(24.01,0,0),0,0)) == VoyageService.Shore.MAIN,
                "Main gate still requires the original 24-block radius, inclusive");
        h.assertTrue(shore(atlas,VoyagePass.Place.at(new BlockPos(wild.x(),70,wild.z()),0)) == VoyageService.Shore.REMOTE
                && shore(atlas,VoyagePass.Place.at(new BlockPos(88,70,352),0)) == VoyageService.Shore.FITTOA,
                "Never read an island or ocean as an unearned campaign visit");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void preserveReturnThroughIslandHopAndAcknowledgement(GameTestHelper h) throws IOException {
        var id = identity(UUID.randomUUID());
        var atlas = new DemonAtlas(SEED);
        var person = UUID.randomUUID();
        var camp = VoyageLanding.campSpots(atlas);
        var batch = new DemonLedger.Departure(UUID.randomUUID(),person,false,List.of(person),
                BlockPos.containing(camp.getFirst().feet()));
        var world = new DemonLedger.Snapshot(id,atlas,batch);
        var from = new VoyagePass.Place(new net.minecraft.world.phys.Vec3(581.3,91.25,-201.12),-62,31);
        var wild = atlas.wild(-2,0).orElseThrow();
        var remote = VoyagePass.Place.at(new BlockPos(wild.x(),85,wild.z()),170);
        var first = VoyagePass.intent(world,person,null,from,camp.getFirst(),true).arrive();
        var returning = VoyagePass.remote(world,person,first,remote,camp.getLast());
        h.assertTrue(returning.from().equals(remote) && returning.home().equals(from)
                && returning.recover(remote.feet()) == VoyagePass.Recovery.SOURCE
                && !returning.operation().equals(first.operation()), "Only from is a remote retry point");
        var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
        var path = root.resolve("data").resolve("qa_remote_"+person+".dat");
        DemonLedger.publish(path, null, returning.save());
        var retry = VoyagePass.parse(DemonLedger.read(path),world,person).retry(remote,camp.getFirst(),false);
        h.assertTrue(retry.home().equals(from) && retry.operation().equals(returning.operation())
                && retry.recover(camp.getFirst().feet()) == VoyagePass.Recovery.DESTINATION, "Same request on reload");
        var arrived = retry.arrive();
        var back = VoyagePass.intent(world,person,arrived,arrived.to(),arrived.home(),false);
        h.assertTrue(back.arrive().leg()==VoyagePass.Leg.HOME && back.to().equals(from)
                && back.home().equals(from), "The original position, yaw and pitch survive the detour");
        var elsewhere = returning.retry(camp.get(1),returning.home(),true);
        h.assertTrue(elsewhere.to().equals(from) && elsewhere.home().equals(from), "Recovery does not target the island");
        var newFrom = VoyagePass.Place.at(new BlockPos(146,74,311),75);
        h.assertTrue(VoyagePass.intent(world,person,back.arrive(),newFrom,camp.getFirst(),true).home().equals(newFrom),
                "A new departure from Fittoa must still update home");
        for (var bad : List.of(first,returning)) {
            try {
                VoyagePass.remote(world,bad==first?UUID.randomUUID():person,bad,remote,camp.getFirst());
                h.fail("Remote trip accepted a foreign or pending pass");
            } catch (IllegalArgumentException expected) {}
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void firstIslandVisitByBoatUsesBuenaFallback(GameTestHelper h) {
        var id = identity(UUID.randomUUID());
        var atlas = new DemonAtlas(SEED);
        var person = UUID.randomUUID();
        var camp = VoyageLanding.campSpots(atlas).getFirst();
        var batch = new DemonLedger.Departure(UUID.randomUUID(),person,false,List.of(person),
                BlockPos.containing(camp.feet()));
        var world = new DemonLedger.Snapshot(id,atlas,batch);
        var wild = atlas.wild(2,0).orElseThrow();
        var remote = VoyagePass.Place.at(new BlockPos(wild.x(),85,wild.z()),-95);
        var boat = VoyagePass.remote(world,person,null,remote,camp);
        var backup = VoyagePass.Place.at(id.home(),0);
        h.assertTrue(!boat.visited() && boat.home().equals(backup) && boat.from().equals(remote),
                "Only a confirmed camp arrival grants a personal visit");
        var reopened = VoyagePass.parse(boat.save(),world,person).arrive();
        var back = VoyagePass.intent(world,person,reopened,reopened.to(),reopened.home(),false);
        h.assertTrue(back.to().equals(backup) && back.arrive().visited()
                && !back.home().equals(remote), "Go to Buena after a maiden trip by boat");
        h.succeed();
    }

    private static DemonLedger.Identity identity(UUID world) {
        return new DemonLedger.Identity(world,SEED,new UUID(1,2),1,33L,new BlockPos(177,72,-651),
                new BlockPos(88,73,352),44L);
    }

    @GameTest(template="empty")
    public static void ledgerCommitReopenAndDuplicateRejection(GameTestHelper h) throws IOException {
        var id = identity(UUID.randomUUID());
        var atlas = new DemonAtlas(SEED);
        var folder = Files.createTempDirectory(h.getLevel().getServer().getWorldPath(LevelResource.ROOT),"atlas-check-");
        var path = folder.resolve(DemonLedger.FILE);
        var closed = DemonLedger.write(path,null,new DemonLedger.Snapshot(id,atlas,null));
        h.assertTrue(!closed.open() && !DemonBirth.pristine(folder.getParent()),"First write cannot open");
        var other = identity(UUID.randomUUID());
        reject(h,closed.save(),other);
        var temp = closed.save();
        temp.putString("phase","open");
        reject(h,temp,id);
        temp = closed.save();
        temp.putLong("atlas",1);
        reject(h,temp,id);
        temp = closed.save();
        temp.putIntArray("island",new int[]{0,0,2048});
        reject(h,temp,id);
        var member = UUID.randomUUID();
        var batch = new DemonLedger.Departure(UUID.randomUUID(),member,false,List.of(member),new BlockPos(7598,82,-2952));
        var opened = DemonLedger.write(path,closed,new DemonLedger.Snapshot(id,atlas,batch));
        var bytes = Files.readAllBytes(path);
        try {
            DemonLedger.publish(path,closed.save(),opened.save());
            h.fail("An unexpected change during staging cannot be overwritten");
        } catch (IOException expected) {
            h.assertTrue(Arrays.equals(bytes,Files.readAllBytes(path)),"Atomic staging preserved the live record");
        }
        try {
            DemonLedger.write(path,closed,opened);
            h.fail("Accepted stale sealed state");
        } catch (IOException expected) {
            h.assertTrue(Arrays.equals(bytes,Files.readAllBytes(path)),"Duplicate publication left bytes unchanged");
        }
        var recovered = DemonLedger.parse(DemonLedger.read(path),id);
        h.assertTrue(recovered.open() && batch.equals(recovered.departure()),"Recovered one world batch without claiming attendance");
        var forged = opened.save();
        forged.putLongArray("first_roster",new long[]{1,2,1,2});
        reject(h,forged,id);
        h.succeed();
    }

    @GameTest(template="empty")
    public static void voyageIntentsRequireTheirOwnWorldPlayerAndBatch(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        UUID person = UUID.randomUUID();
        var camp = VoyageLanding.campSpots(atlas);
        var id = identity(UUID.randomUUID());
        var batch = new DemonLedger.Departure(UUID.randomUUID(),person,false,List.of(person),BlockPos.containing(camp.getFirst().feet()));
        var world = new DemonLedger.Snapshot(id,atlas,batch);
        var home = VoyagePass.Place.at(id.home(),45);
        for (var edge : List.of(new BlockPos(1,319,1),new BlockPos(-2,-64,-3),
                new BlockPos(29_999_999,64,-30_000_000))) {
            var fallback = VoyageLanding.returnSpots(VoyagePass.Place.at(edge,45),id.home());
            h.assertTrue(fallback.contains(home),"An out-of-range neighbour cannot suppress the home fallback");
        }
        var intent = VoyagePass.intent(world,person,null,home,camp.get(1),true);
        h.assertTrue(camp.size()==3 && !intent.visited(),"Only the physical arrival gives a personal visit");
        h.assertTrue(intent.recover(home.feet()) == VoyagePass.Recovery.SOURCE
                && intent.recover(camp.get(1).feet()) == VoyagePass.Recovery.DESTINATION
                && intent.recover(camp.get(2).feet()) == VoyagePass.Recovery.ELSEWHERE,
                "Recovery must distinguish both ends and unknown positions");
        var retried = intent.retry(home,camp.get(2),false);
        h.assertTrue(retried.operation().equals(intent.operation()) && retried.home().equals(intent.home()),
                "A new safe camp position must not issue a second operation id");
        var displaced = VoyagePass.Place.at(new BlockPos(203,73,501),0);
        var rescued = intent.retry(displaced,home,true);
        h.assertTrue(rescued.operation().equals(intent.operation()) && rescued.home().equals(home)
                && !rescued.arrive().visited(),"A recovery cannot claim a first arrival");
        try {
            intent.retry(displaced,camp.getFirst(),false);
            h.fail("Unknown positions cannot overwrite a pending return address");
        } catch (IllegalStateException expected) {}
        var arrived = VoyagePass.parse(intent.save(),world,person).arrive();
        h.assertTrue(arrived.visited() && !arrived.pending() && arrived.operation().equals(intent.operation()),
                "Reopen and finish the same operation once");
        var back = VoyagePass.intent(world,person,arrived,camp.get(1),home,false);
        h.assertTrue(back.arrive().leg() == VoyagePass.Leg.HOME && !back.operation().equals(intent.operation()),
                "Return is a separate id and keeps the original address");
        for (String key : List.of("world","batch","player")) {
            var tag = intent.save();
            tag.putUUID(key,UUID.randomUUID());
            try {
                VoyagePass.parse(tag,world,person);
                h.fail("Accepted mismatched "+key);
            } catch (IllegalArgumentException expected) {}
        }
        h.succeed();
    }

    private static void reject(GameTestHelper h, CompoundTag tag, DemonLedger.Identity id) {
        try {
            DemonLedger.parse(tag,id);
        } catch (IllegalArgumentException expected) { return; }
        h.fail("Invalid ledger accepted");
    }
}
