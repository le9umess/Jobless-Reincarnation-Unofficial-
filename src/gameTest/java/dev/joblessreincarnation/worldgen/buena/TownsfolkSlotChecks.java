package dev.joblessreincarnation.worldgen.buena;

import com.google.gson.*;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.npc.TownsfolkBounds;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** In-memory checks against the packaged NBT and real plan codec. No server, level storage or player files. */
public final class TownsfolkSlotChecks {
    private static final String SLOT = """
            {"slot":"example_reader","part":"house_03","feet":[3,1,5],"yaw":90,"role":"woman","variant":"b","home_radius":1}
            """;
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static void reject(Runnable action,String message){
        try {action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError(message);
    }
    private static JsonObject manifest(BuenaVillageLayout layout,String rows) {
        var manifest=new JsonObject();
        manifest.addProperty("format",1);manifest.addProperty("settlement","buena");manifest.addProperty("layout_sha256",layout.hash);
        manifest.add("slots",JsonParser.parseString("["+rows+"]"));
        return manifest;
    }
    public static void main(String[] args) throws Exception {
        var root=Path.of(args[0]); var pack=new PathPackResources(new PackLocationInfo("frozen",Component.literal("test"),PackSource.BUILT_IN,Optional.empty()),root);
        try(var resources=new MultiPackResourceManager(PackType.SERVER_DATA,List.of(pack))) {
            var version=BuenaVillageLayout.Version.V02;
            byte[] bytes;try(var in=resources.open(version.resource)){bytes=in.readAllBytes();}
            var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var cache=new HashMap<ResourceLocation,Vec3i>();
            var layout=new BuenaVillageLayout(JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject(),hash,resources,
                    id->cache.computeIfAbsent(id,key->{
                        try(var in=resources.open(key.withPath("structure/"+key.getPath()+".nbt"))){
                            var size=NbtIo.readCompressed(in,NbtAccounter.unlimitedHeap()).getList("size",Tag.TAG_INT);
                            return new Vec3i(size.getInt(0),size.getInt(1),size.getInt(2));
                        }catch(Exception e){throw new IllegalStateException(e);}
                    }),version);
            var plan=BuenaVillagePlan.assess(42,-73,-109,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(70,true),-64,320);
            require(plan!=null && plan.matches(layout) && layout.residents.size()==5,"five original residents in the actual frozen layout");
            for (var person : layout.residents) {
                var local=BlockPos.containing(person.localFeet());
                var row=JsonParser.parseString(SLOT).getAsJsonObject();row.addProperty("part",person.part());row.addProperty("home_radius",0);
                var coord=new JsonArray();coord.add(local.getX());coord.add(local.getY());coord.add(local.getZ());row.add("feet",coord);
                require(BuenaTownsfolk.resolve(manifest(layout,row.toString()),plan,layout,List.of()).isEmpty(),"avoid original "+person.role());
            }
            var before=plan.save();var old=BuenaVillagePlan.load(before);
            require(old.townsfolk.isEmpty() && old.save().equals(before) && !before.contains("townsfolk"),"old partial/complete reservations never consult a new roster");
            var result=BuenaTownsfolk.resolve(manifest(layout,SLOT),plan,layout,List.of());
            require(result.size()==1,"authored example accepted");var slot=result.getFirst();
            require(slot.feet().equals(new BlockPos(-1,71,-1)) && slot.yaw()==0,"native quarter-turn and translated negative landing");
            var owner=new ChunkPos(-1,-1);var clip=new BoundingBox(-16,-64,-16,-1,319,-1);
            require(slot.belongsTo(owner,clip) && !slot.belongsTo(new ChunkPos(0,-1),clip) && !slot.belongsTo(owner,new BoundingBox(-16,0,-16,-1,69,-1)),"horizontal/vertical clip");
            var p=layout.byKey.get("house_03");
            for(var turn:Rotation.values()){
                int w=5,d=9;boolean swap=turn==Rotation.CLOCKWISE_90||turn==Rotation.COUNTERCLOCKWISE_90;
                var offset=switch(turn){case NONE -> BlockPos.ZERO;case CLOCKWISE_90 -> new BlockPos(d-1,0,0);case CLOCKWISE_180 -> new BlockPos(w-1,0,d-1);case COUNTERCLOCKWISE_90 -> new BlockPos(0,0,w-1);};
                var part=new BuenaVillageLayout.Part("fixture",p.template(),0,0,swap?d:w,3,swap?w:d,turn,offset,p.kind());
                var got=BuenaTownsfolk.transform(new BlockPos(1,1,2),part);
                var expect=switch(turn){case NONE -> new BlockPos(1,1,2);case CLOCKWISE_90 -> new BlockPos(6,1,1);case CLOCKWISE_180 -> new BlockPos(3,1,6);case COUNTERCLOCKWISE_90 -> new BlockPos(2,1,3);};
                require(got.equals(expect),"rectangular rotation "+turn);
            }
            var otherVillage=UUID.randomUUID();
            require(!slot.identity(plan.id).equals(slot.identity(otherVillage)),"separate settlement instances");
            require(BuenaTownsfolk.resolve(manifest(layout,SLOT),plan,layout,List.of(slot.feet().east(24))).isEmpty(),"home circle excludes exam field");
            var gate=SLOT.replace("\"part\":\"house_03\",","").replace("[3,1,5]","[80,1,174]");
            require(BuenaTownsfolk.resolve(manifest(layout,gate),plan,layout,List.of()).isEmpty(),"gate edge and home circle");
            var mismatch=manifest(layout,SLOT);mismatch.addProperty("layout_sha256","old_art");
            reject(()->BuenaTownsfolk.resolve(mismatch,plan,layout,List.of()),"wrong layout hash");
            reject(()->BuenaTownsfolk.resolve(manifest(layout,SLOT.replace("house_03","unreviewed")),plan,layout,List.of()),"unknown part");
            reject(()->BuenaTownsfolk.resolve(manifest(layout,SLOT+","+SLOT),plan,layout,List.of()),"duplicate slot must fail");
            reject(()->BuenaTownsfolk.resolve(manifest(layout,SLOT.replace("woman","guard_traveler")),plan,layout,List.of()),"village city guard must fail");
            reject(()->BuenaTownsfolk.resolve(manifest(layout,SLOT.replace("[3,1,5]","[3.1,1,5]")),plan,layout,List.of()),"fractional author grid must fail");
            var frozen=plan.withTownsfolk(result);var stored=frozen.save();
            require(stored.getInt("format")==3 && BuenaVillagePlan.load(stored).townsfolk.equals(result),"serialized roster survives partial generation/reload");
            var unversioned=stored.copy();unversioned.putInt("format",2);
            reject(()->BuenaVillagePlan.load(unversioned),"v02 legacy format cannot claim a roster");
            var invalidStored=stored.copy();invalidStored.getList("townsfolk",Tag.TAG_COMPOUND).getCompound(0).putInt("home_radius",11);
            reject(()->BuenaVillagePlan.load(invalidStored),"bad persisted radius");
            require(old.townsfolk.isEmpty() && plan.save().equals(before),"new snapshot cannot backfill earlier reservations");
            var raw=new ArrayList<CompoundTag>();
            require(!BuenaTownsfolk.insertOnce(raw,plan.id,slot,()->false),"veto cannot be acknowledged");
            var person=new CompoundTag(); person.putUUID("UUID",slot.identity(plan.id));person.putString("id","jobless_reincarnation:townsfolk");
            var fields=new CompoundTag();fields.putString("settlement","buena");fields.putUUID("settlement_instance",plan.id);fields.putString("slot",slot.name());person.put(TownsfolkEntity.DATA,fields);
            require(BuenaTownsfolk.insertOnce(raw,plan.id,slot,()->raw.add(person)),"first successful insertion");
            require(BuenaTownsfolk.insertOnce(raw,plan.id,slot,()->{throw new AssertionError("duplicate entity");}) && raw.size()==1,"existing entity recovers its receipt without spawning again");
            fields.putUUID("settlement_instance",otherVillage);
            require(!BuenaTownsfolk.insertOnce(raw,plan.id,slot,()->{throw new AssertionError("overwritten foreign identity");}),"UUID collision cannot claim another instance");
            var surface=manifest(layout,SLOT.replace("\"part\":\"house_03\",","").replace("[3,1,5]","[72,1,108]"));
            var surfaceSlot=BuenaTownsfolk.resolve(surface,plan,layout,List.of()).getFirst();
            require(surfaceSlot.feet().equals(slot.feet()) && surfaceSlot.yaw()==90,"village-relative floor and yaw");
            try (var empty=new MultiPackResourceManager(PackType.SERVER_DATA,List.of())) {
                require(BuenaTownsfolk.reserve(empty,plan,layout,List.of())==plan,"absent optional roster leaves the new reservation empty");
            }
            var approved=BuenaTownsfolk.reserve(resources,plan,layout,List.of());
            require(approved.townsfolk.size()==10 && BuenaVillagePlan.load(approved.save()).townsfolk.equals(approved.townsfolk),
                    "all ten approved slots freeze and restore in a new reservation");
            require(BuenaVillagePlan.load(before).townsfolk.isEmpty() && !old.save().contains("townsfolk"),
                    "loading the old reservation still yields no slots with the approved resource installed");
            geometry(slot.feet(),clip);
            if(args.length==3) inspectRoster(resources,layout,Path.of(args[1]),Path.of(args[2]));
            System.out.println("PASS frozen v02 layout "+hash+": 5 residents, 4 rotations, negative owning chunk, 3-format round trip, gate/field exclusion and idempotent insertion");
        }
    }
    private static void inspectRoster(MultiPackResourceManager resources,BuenaVillageLayout layout,Path manifest,Path ledger) throws Exception {
        var tag=NbtIo.readCompressed(ledger,NbtAccounter.unlimitedHeap()).getCompound("data");
        var plan=BuenaVillagePlan.load(tag.getCompound("plan"));
        List<BlockPos> fields=List.of();
        if(tag.contains("start_landmarks",Tag.TAG_COMPOUND)) {
            var marks=dev.joblessreincarnation.worldgen.region.RegionLandmarks.load(tag.getCompound("start_landmarks"));
            fields=List.of(marks.at("meadow"),marks.at("reserve_one"),marks.at("reserve_two"));
        }
        var json=JsonParser.parseString(Files.readString(manifest)).getAsJsonObject();
        var accepted=BuenaTownsfolk.resolve(json,plan,layout,fields);
        // Use the saved terrain only as input to a fresh allocation in memory. The original is never reserved again.
        var fresh=BuenaTownsfolk.reserve(resources,plan,layout,fields);
        require(accepted.size()==10 && accepted.equals(fresh.townsfolk),"the packaged resource matches the approved manifest on this terrain");
        for(var field:fields) System.out.println("saved-preset-field "+field.toShortString());
        for(var slot:accepted) {
            var foot=slot.feet();
            for(int dx=-slot.radius();dx<=slot.radius();dx++)for(int dz=-slot.radius();dz<=slot.radius();dz++){
                var at=foot.offset(dx,0,dz);
                require(!layout.road(at.getX()-plan.originX,at.getZ()-plan.originZ),"road mask inside home square "+slot.name());
                for(var field:fields)require(!new TownsfolkBounds.Zones(plan,field).excluded(at),"protected waypoint "+slot.name());
            }
            var blocked=BuenaTownsfolk.resolve(json,plan,layout,List.of(foot));
            require(blocked.stream().noneMatch(s -> s.name().equals(slot.name())),"later field removes conflicting candidate "+slot.name());
            System.out.println("slot "+slot.name()+" feet="+foot.toShortString()+" yaw="+slot.yaw()+" role="+slot.role().id()+"/"+slot.variant().id()+" radius="+slot.radius());
        }
        require(plan.townsfolk.isEmpty() && plan.save().equals(tag.getCompound("plan")),"existing dev2 village retains its original plan verbatim");
        System.out.println("packaged=10/10 presetFields="+fields.size()+" homeSquaresRoadAndZoneClear=true oldPlanUnchanged=true");
    }
    private static void geometry(BlockPos feet,BoundingBox clip) {
        // Only built-in blocks are needed here. No mod discovery or save directory is opened.
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var blocks=new HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        var ground=new net.minecraft.world.level.BlockGetter(){
            public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos p){return null;}
            public net.minecraft.world.level.block.state.BlockState getBlockState(BlockPos p){return blocks.getOrDefault(p,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());}
            public net.minecraft.world.level.material.FluidState getFluidState(BlockPos p){return getBlockState(p).getFluidState();}
            public int getMinBuildHeight(){return -64;}
            public int getHeight(){return 384;}
        };
        require(BuenaTownsfolk.standingPosition(ground,feet,net.minecraft.world.entity.EntityDimensions.scalable(.6f,1.8f),clip)==null,"no support");
        var adult=net.minecraft.world.entity.EntityDimensions.scalable(.6f,1.8f);
        var child=adult.scale(TownsfolkEntity.CHILD_SCALE);
        blocks.put(feet.below(),net.minecraft.world.level.block.Blocks.SPRUCE_PLANKS.defaultBlockState());
        require(BuenaTownsfolk.standingPosition(ground,feet,adult,clip)!=null,"real dry floor and free headroom");
        blocks.put(feet.above(),net.minecraft.world.level.block.Blocks.SPRUCE_SLAB.defaultBlockState()
                .setValue(net.minecraft.world.level.block.SlabBlock.TYPE,net.minecraft.world.level.block.state.properties.SlabType.TOP));
        require(BuenaTownsfolk.standingPosition(ground,feet,adult,clip)==null && BuenaTownsfolk.standingPosition(ground,feet,child,clip)!=null,"actual child/adult collision difference under upper slab");
        blocks.remove(feet.above());blocks.put(feet,net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
        require(BuenaTownsfolk.standingPosition(ground,feet,child,clip)==null,"flooded landing rejected");
        blocks.remove(feet);blocks.put(feet.below(),net.minecraft.world.level.block.Blocks.FARMLAND.defaultBlockState());
        require(BuenaTownsfolk.standingPosition(ground,feet,adult,clip)==null,"farmland rejected");
    }
    private TownsfolkSlotChecks(){}
}
