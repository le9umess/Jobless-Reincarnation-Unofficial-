package dev.joblessreincarnation.worldgen.buena;

import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownsfolkSlotGameTests {
    @GameTest(template="empty",batch="buenaTownsfolkSlot")
    public static void oneFrozenSlotSerializesOnceIntoItsOwnProtochunk(GameTestHelper h) {
        var level=h.getLevel();
        var layout=BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        var plan=BuenaVillagePlan.assess(42,-73,-109,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(70,true),-64,320);
        var roster=JsonParser.parseString("""
                {"format":1,"settlement":"buena","slots":[{"slot":"test_reader","part":"house_03","feet":[3,1,5],
                "yaw":90,"role":"woman","variant":"b","home_radius":1}]}
                """).getAsJsonObject();
        roster.addProperty("layout_sha256",layout.hash);
        var frozen=plan.withTownsfolk(BuenaTownsfolk.resolve(roster,plan,layout,List.of()));
        var slot=frozen.townsfolk.getFirst();
        var owner=new ChunkPos(-1,-1);
        var chunk=new ProtoChunk(owner,UpgradeData.EMPTY,level,level.registryAccess().registryOrThrow(Registries.BIOME),null);
        var clip=new BoundingBox(-16,-64,-16,-1,319,-1);
        // The current world supplies registries and entity construction. Only this in-memory chunk receives writes,
        // exactly as WorldGenRegion.addFreshEntity delegates to the protochunk for the owning X/Z column.
        var staging=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),new Class<?>[]{WorldGenLevel.class},(o,m,args)->{
            if(m.getName().equals("addFreshEntity")){
                var actor=(Entity)args[0];
                h.assertTrue(new ChunkPos(actor.blockPosition()).equals(owner),"The native entity belongs to this chunk");
                chunk.addEntity(actor);return true;
            }
            if(m.getName().equals("getBlockState"))return chunk.getBlockState((BlockPos)args[0]);
            if(m.getName().equals("getFluidState"))return chunk.getFluidState((BlockPos)args[0]);
            if(m.getName().equals("getCurrentDifficultyAt"))return level.getCurrentDifficultyAt(h.absolutePos(BlockPos.ZERO));
            return m.invoke(level,args);
        });
        String receipt="townsfolk/"+slot.name();
        BuenaTownsfolk.place(staging,chunk,clip,frozen,layout,null);
        h.assertTrue(chunk.getEntities().isEmpty() && !BuenaChunkMarks.done(chunk,frozen.id,receipt),"No floor gives neither a person nor a successful receipt");
        chunk.setBlockState(slot.feet().below(),Blocks.SPRUCE_PLANKS.defaultBlockState(),false);
        BuenaTownsfolk.place(staging,chunk,clip,plan,layout,null);
        BuenaTownsfolk.place(staging,chunk,clip,frozen,layout,slot.feet());
        h.assertTrue(chunk.getEntities().isEmpty(),"An older reservation and an active examination exclusion both remain empty");
        BuenaTownsfolk.place(staging,chunk,clip,frozen,layout,null);
        BuenaTownsfolk.place(staging,chunk,clip,BuenaVillagePlan.load(frozen.save()),layout,null);
        h.assertTrue(chunk.getEntities().size()==1 && BuenaChunkMarks.done(chunk,frozen.id,receipt),"One admitted entity and one slot receipt through replay");
        CompoundTag tag=chunk.getEntities().getFirst();
        var actor=(TownsfolkEntity)EntityType.loadEntityRecursive(tag.copy(),level,e->e);
        h.assertTrue(actor!=null && actor.getUUID().equals(slot.identity(frozen.id)) && actor.blockPosition().equals(slot.feet())
                && actor.getYRot()==0 && actor.role()==slot.role() && actor.variant()==slot.variant()
                && actor.homeRadius()==1 && frozen.id.equals(actor.settlementInstance()) && actor.slot().equals(slot.name()),
                "Actual entity NBT restores identity, world feet, rotated yaw and appearance");
        h.assertTrue(actor.getTags().isEmpty() && layout.residents.size()==5,"No story resident tag or extra story role");
        h.succeed();
    }
    private TownsfolkSlotGameTests(){}
}
