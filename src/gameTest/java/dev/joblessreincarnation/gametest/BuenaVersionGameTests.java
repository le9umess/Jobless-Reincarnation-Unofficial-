package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.GraduationJourney;
import dev.joblessreincarnation.worldgen.buena.*;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuenaVersionGameTests {
    private static BuenaVillagePlan plan(BuenaVillageLayout layout) {
        return BuenaVillagePlan.assess(42,16,-912,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(70,true),-64,320);
    }

    @GameTest(template="empty")
    public static void partialLegacyAndNewVillagesRestoreTheirOwnPlansAndPieces(GameTestHelper h) {
        var level=h.getLevel();
        var resources=level.getServer().getResourceManager();
        var templates=level.getStructureManager();
        var context=StructurePieceSerializationContext.fromLevel(level);
        var legacy=BuenaVillageLayout.load(resources,templates);
        var fresh=BuenaVillageLayout.forNewWorld(resources,templates);
        h.assertTrue(legacy.version==BuenaVillageLayout.Version.V01 && legacy.hash.equals("998575e548cb14b5ae15fe896a4c926cef9061d8f1198f493509cc23578db15d"),"Frozen phase-one layout remains resolvable");
        h.assertTrue(fresh.version==BuenaVillageLayout.Version.V02 && !fresh.hash.equals(legacy.hash),"New reservations resolve the separate V02 resource");
        var previous=BuenaVillageData.get(level);
        try {
            for(var layout:new BuenaVillageLayout[]{legacy,fresh}){
                var p=plan(layout);
                CompoundTag initial=new CompoundTag(); initial.putInt("format",1);initial.putBoolean("eligible",true);
                var d=BuenaVillageData.load(initial,level.registryAccess());
                d.reserve(p,1,15); d.chunkFinished(p.id,p.anchor());
                for(var person:layout.residents)d.residentSeen(p.id,person.role(),p.residentUuid(person.role()));
                CompoundTag saved=d.save(new CompoundTag(),level.registryAccess());
                level.getDataStorage().set(BuenaVillageData.NAME,BuenaVillageData.load(saved,level.registryAccess()));
                var restored=BuenaVillageData.get(level);
                var oldPlan=restored.plan();
                h.assertTrue(restored.generatedChunks()==1 && !restored.complete() && restored.residents().size()==5 && saved.equals(restored.save(new CompoundTag(),level.registryAccess())),"Partial receipts and five actual identities survive reload");
                h.assertTrue(GraduationJourney.villagePlan(level)==oldPlan && oldPlan.matches(layout),"The exam resolves the recorded village version");
                h.assertTrue((layout==legacy && !p.save().contains("layout_version") && p.save().getInt("format")==1)
                        || (layout==fresh && p.save().getString("layout_version").equals("v02") && p.save().getInt("format")==2),"New format is explicit and legacy remains byte-compatible");
                var pieces=new java.util.ArrayList<BuenaVillagePiece>();
                BuenaVillageStructure.pieces(new BuenaVillageGeneration.Handle(level.getServer(),layout,p),templates,pieces::add);
                for(var piece:pieces){
                    var original=piece.createTag(context);
                    var loaded=BuenaVillagePiece.restore(context,original);
                    h.assertTrue(loaded instanceof BuenaVillagePiece && original.equals(loaded.createTag(context)),"Stored "+original.getString("Receipt")+" keeps its actual template, transform and identity");
                }
                boolean refused=false;
                try {restored.reserve(plan(layout==legacy?fresh:legacy),2,30);}catch(IllegalStateException expected){refused=true;}
                h.assertTrue(refused,"The same village UUID cannot migrate to a different set of templates");
            }
        } finally {level.getDataStorage().set(BuenaVillageData.NAME,previous);}
        h.succeed();
    }

    @GameTest(template="empty")
    public static void orphanedLayoutAndFuturePiecesRoundTripWithoutBuilding(GameTestHelper h) {
        var level=h.getLevel();
        var registries=level.registryAccess();
        var legacy=BuenaVillageLayout.load(level.getServer().getResourceManager(),level.getStructureManager());
        var p=plan(legacy);
        var previous=BuenaVillageData.get(level);
        try {
            for(String invalid:new String[]{"hash","future","wrong_type"}){
                CompoundTag raw=new CompoundTag();raw.putInt("format",1);raw.putBoolean("eligible",true);
                CompoundTag bad=p.save(); raw.put("plan",bad);
                switch(invalid){
                    case "hash" -> bad.putString("layout_hash","unknown-art");
                    case "future" -> {bad.putInt("format",3);bad.putString("layout_version","v03");}
                    case "wrong_type" -> raw.putString("plan","preserve malformed ledger");
                }
                raw.putIntArray("unknown_extension",new int[]{8,1,4});
                level.getDataStorage().set(BuenaVillageData.NAME,BuenaVillageData.load(raw,registries));
                var data=BuenaVillageData.get(level);
                h.assertTrue(!data.compatible() && data.plan()==null && GraduationJourney.villagePlan(level)==null
                        && BuenaVillageGeneration.onStart(data,true)==BuenaVillageGeneration.OnStart.INCOMPATIBLE && raw.equals(data.save(new CompoundTag(),registries)),"Preserve "+invalid+" ledger including unknown fields");
            }
            var context=StructurePieceSerializationContext.fromLevel(level);
            var future=BuenaVillagePiece.terrain(BuenaVillagePiece.Step.SURFACE,p,legacy).createTag(context);
            future.putInt("BuenaFormat",4);future.putString("future_piece","preserve");
            var inert=BuenaVillagePiece.restore(context,future);
            h.assertTrue(!(inert instanceof BuenaVillagePiece) && inert.createTag(context).equals(future),"Unknown piece stays inert and retains its complete NBT");
            CompoundTag noSite=new CompoundTag();noSite.putInt("format",1);noSite.putBoolean("eligible",true);noSite.putString("note","no_suitable_unbuilt_site");
            h.assertTrue(BuenaVillageGeneration.onStart(BuenaVillageData.load(noSite,registries),true)==BuenaVillageGeneration.OnStart.NOTHING
                    && BuenaVillageGeneration.onStart(null,true)==BuenaVillageGeneration.OnStart.NOTHING,"Old worlds with or without an empty reservation stay unplanned");
        } finally {level.getDataStorage().set(BuenaVillageData.NAME,previous);}
        h.succeed();
    }

    private record Container(CompoundTag state,CompoundTag data) {}

    private static Map<String,Container> homeInventory(GameTestHelper h,BuenaVillageLayout layout) throws Exception {
        var id=layout.byKey.get("greyrat_home").template();
        h.assertTrue(id.equals(layout.version.homeTemplate),"Home registration resolves the correct courtyard");
        try(var in=h.getLevel().getServer().getResourceManager().open(id.withPath("structure/"+id.getPath()+".nbt"))){
            var root=NbtIo.readCompressed(in,NbtAccounter.unlimitedHeap());
            var palette=root.getList("palette",Tag.TAG_COMPOUND);
            var blocks=root.getList("blocks",Tag.TAG_COMPOUND);
            var found=new HashMap<String,Container>();
            for(var entry:blocks){
                var block=(CompoundTag)entry;
                var state=palette.getCompound(block.getInt("state"));
                String type=state.getString("Name");
                if(type.equals("minecraft:chest") || type.equals("minecraft:chiseled_bookshelf"))
                    found.put(block.get("pos").toString(),new Container(state,block.getCompound("nbt")));
            }
            return found;
        }
    }

    @GameTest(template="empty")
    public static void newHomeKeepsNineOriginalChestsAndSixOriginalBooks(GameTestHelper h) throws Exception {
        var level=h.getLevel();var resources=level.getServer().getResourceManager();var templates=level.getStructureManager();
        var old=homeInventory(h,BuenaVillageLayout.load(resources,templates));
        var current=homeInventory(h,BuenaVillageLayout.forNewWorld(resources,templates));
        long chests=old.values().stream().filter(b->b.state().getString("Name").equals("minecraft:chest")).count();
        int books=old.values().stream().filter(b->b.state().getString("Name").equals("minecraft:chiseled_bookshelf")).mapToInt(b->b.data().getList("Items",Tag.TAG_COMPOUND).size()).sum();
        h.assertTrue(chests==9 && books==6,"Read original story inventory from native NBT, got "+chests+" chests and "+books+" books");
        h.assertTrue(current.entrySet().containsAll(old.entrySet()),"Every legacy chest and book retains its true coordinate and NBT");
        h.succeed();
    }
}
