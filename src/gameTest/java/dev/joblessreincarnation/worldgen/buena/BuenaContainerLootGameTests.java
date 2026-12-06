package dev.joblessreincarnation.worldgen.buena;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuenaContainerLootGameTests {
    private static final String PREFIX = "jobless_reincarnation:chests/";
    private static final String TIERS = PREFIX + "buena_village/";
    private static final String HOUSE = PREFIX + "greyrat_home/";

    private static BuenaVillagePlan fresh(BuenaVillageLayout layout) {
        return BuenaVillagePlan.assess(42,-73,-109,BlockPos.ZERO,layout,
                (x,z)->new BuenaVillagePlan.Column(70,true),-64,320).withNewContainerRewards();
    }

    @GameTest(template="empty")
    public static void newPlanCoversAllAuthoredVillageContainersWhileFormatFourKeepsItsDecision(GameTestHelper h) {
        var level = h.getLevel();
        var layout = BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        var reservation = fresh(layout);
        var newTag = reservation.save();
        h.assertValueEqual(newTag.getInt("format"), 5, "Fresh reservation profile");
        var oldTag = newTag.copy();
        oldTag.putInt("format",4);
        var old = BuenaVillagePlan.load(oldTag);
        var current = BuenaVillagePlan.load(newTag);
        h.assertTrue(!current.sameReservation(old) && old.withNewContainerRewards().save().equals(oldTag)
                && current.withSpawn(BlockPos.ZERO).rewards == BuenaVillagePlan.Rewards.ALL_CONTAINERS,
                "An old reservation stays format 4 and new ones retain their profile through spawn changes");

        // A partly built ledger cannot accept format 5 in place of the earlier format 4, even at the same UUID.
        var ledgerTag = new CompoundTag(); ledgerTag.putInt("format",1); ledgerTag.putBoolean("eligible",true);
        var ledger = BuenaVillageData.load(ledgerTag, level.registryAccess());
        ledger.reserve(old,1,0);
        ledger.chunkFinished(old.id,old.anchor());
        var restored = BuenaVillageData.load(ledger.save(new CompoundTag(),level.registryAccess()),level.registryAccess());
        try {
            restored.reserve(current,1,0);
            throw new AssertionError("Changed the construction decision for a partial village");
        } catch (IllegalStateException expected) { }
        h.assertTrue(restored.plan().sameReservation(old) && restored.generatedChunks()==1, "Same legacy plan after reload");

        Map<String,Integer> counts = new HashMap<>();
        int embedded = 0, barrels = 0, books = 0;
        for (var part : layout.parts) {
            var template = level.getStructureManager().get(part.template()).orElseThrow();
            List<StructureBlockInfo> raw = new ArrayList<>();
            for (Block block : List.of(Blocks.CHEST,Blocks.TRAPPED_CHEST,Blocks.BARREL,Blocks.CHISELED_BOOKSHELF))
                raw.addAll(template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),block));
            var settings = new StructurePlaceSettings().setRotation(part.rotation());
            var legacy = new StructurePlaceSettings().setRotation(part.rotation());
            BuenaVillageRewards.configure(settings,current,part.key(),part.template());
            BuenaVillageRewards.configure(legacy,restored.plan(),part.key(),part.template());
            var origin = new BlockPos(current.originX+part.x()+part.offset().getX(),70,current.originZ+part.z()+part.offset().getZ());
            var placed = StructureTemplate.processBlockInfos(level,origin,origin,settings,raw,template);
            var previous = StructureTemplate.processBlockInfos(level,origin,origin,legacy,raw,template);
            for (int i=0;i<raw.size();i++) {
                var cell = raw.get(i);
                String name = part.key()+" "+cell.pos();
                if (cell.state().is(Blocks.CHISELED_BOOKSHELF)) {
                    h.assertTrue(Objects.equals(cell.nbt(),placed.get(i).nbt()),"Preserve shelf "+name);
                    books += cell.nbt().getList("Items",10).size();
                    continue;
                }
                String expected = expected(part.key(),cell);
                var data = placed.get(i).nbt();
                h.assertTrue(data!=null && expected.equals(data.getString("LootTable")), "Wrong fresh table at "+name+": "+data);
                counts.merge(expected,1,Integer::sum);
                if (cell.state().is(Blocks.BARREL)) barrels++;
                if (cell.nbt()!=null && cell.nbt().contains("LootTable")) {
                    embedded++;
                    h.assertValueEqual(data,cell.nbt(),"Preserve embedded table, seed and metadata at "+name);
                }
                if (expected.startsWith(HOUSE)) {
                    h.assertValueEqual(previous.get(i).nbt().getString("LootTable"),expected,"Keep format-4 special at "+name);
                } else {
                    h.assertTrue(Objects.equals(cell.nbt(),previous.get(i).nbt()),"Format-4 pending piece keeps original inventory at "+name);
                }
            }
        }
        h.assertValueEqual(counts,Map.of(TIERS+"t1",68,TIERS+"t2",16,TIERS+"t3",3,HOUSE+"household",1,HOUSE+"birthday",1),"Every authored physical container");
        h.assertTrue(embedded==12 && barrels==50 && books==6,"Twelve embedded boxes, fifty barrels and six original books");
        h.succeed();
    }

    private static String expected(String part, StructureBlockInfo info) {
        if (info.state().is(Blocks.BARREL)) return TIERS+"t1";
        if (part.equals("greyrat_home")) {
            BlockPos pos=info.pos();
            if (pos.equals(new BlockPos(19,1,10))) return HOUSE+"household";
            if (pos.equals(new BlockPos(13,5,14))) return HOUSE+"birthday";
            if (pos.getZ()==15 || pos.getZ()==4) return TIERS+"t2";
            return TIERS+"t1";
        }
        if (List.of("house_02","house_04","house_08","house_12","watermill").contains(part)) return TIERS+"t2";
        return TIERS+(part.equals("watchtower") || part.equals("rawls_cabin") ? "t3" : "t1");
    }

    @GameTest(template="empty")
    public static void emptyItemsMergeButExistingInventoryAndTablesWin(GameTestHelper h) {
        var level=h.getLevel();
        var layout=BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        var settings=new StructurePlaceSettings();
        BuenaVillageRewards.configure(settings,fresh(layout),"watermill",layout.byKey.get("watermill").template());
        var processor=settings.getProcessors().getFirst();
        var at=BlockPos.ZERO;
        var data=new CompoundTag();
        data.putString("CustomName","\"Silo\"");
        data.put("Items",new ListTag());
        var barrel=new StructureBlockInfo(at,Blocks.BARREL.defaultBlockState(),data);
        var filled=processor.process(level,at,at,barrel,barrel,settings,null);
        var clone=data.copy();
        clone.putString("LootTable",TIERS+"t1");
        h.assertTrue(clone.equals(filled.nbt()) && !data.contains("LootTable"),"Empty Items receives T1 without losing metadata or changing the original");
        var nonempty=new ListTag(); nonempty.add(Items.DIAMOND.getDefaultInstance().save(level.registryAccess()));
        for (String kind:List.of("stock","explicit","bad_items","component_inventory","component_loot")) {
            var block=data.copy();
            switch(kind) {
                case "stock" -> block.put("Items",nonempty);
                case "explicit" -> block.putString("LootTable","minecraft:chests/abandoned_mineshaft");
                case "bad_items" -> block.putString("Items","unknown");
                default -> {
                    var components=new CompoundTag();
                    components.put(kind.equals("component_inventory")?"minecraft:container":"minecraft:container_loot",nonempty);
                    block.put("components",components);
                }
            }
            var stock=new StructureBlockInfo(at,barrel.state(),block);
            h.assertTrue(processor.process(level,at,at,stock,stock,settings,null)==stock
                    && processor.process(level,at,at,barrel,stock,settings,null)==stock
                    && processor.process(level,at,at,stock,barrel,settings,null)==barrel,"Protect raw and processed "+kind);
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void bothHalvesOfNormalAndTrappedChestsRollExactlyOnce(GameTestHelper h) {
        var level=h.getLevel();
        var layout=BuenaVillageLayout.forNewWorld(level.getServer().getResourceManager(),level.getStructureManager());
        var settings=new StructurePlaceSettings();
        BuenaVillageRewards.configure(settings,fresh(layout),"watchtower",layout.byKey.get("watchtower").template());
        var first=h.absolutePos(new BlockPos(1,2,1)); var second=first.east();
        var firstOld=level.getBlockState(first); var secondOld=level.getBlockState(second);
        try {
            for (var chest:List.of(Blocks.CHEST,Blocks.TRAPPED_CHEST)) {
                var state=chest.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
                level.setBlock(first,state.setValue(ChestBlock.TYPE,ChestType.LEFT),2);
                level.setBlock(second,state.setValue(ChestBlock.TYPE,ChestType.RIGHT),2);
                var template=new StructureTemplate();
                template.fillFromWorld(level,first,new net.minecraft.core.Vec3i(2,1,1),false,null);
                level.setBlock(first,Blocks.AIR.defaultBlockState(),2);
                level.setBlock(second,Blocks.AIR.defaultBlockState(),2);
                // Place the halves in separate clips. An adjacent chunk can arrive on a later pass.
                for (var target:List.of(second,first)) {
                    settings.setBoundingBox(new BoundingBox(target)).setKnownShape(true);
                    h.assertTrue(template.placeInWorld(level,first,first,settings,RandomSource.create(421),2),"Place one native half");
                }
                var left=(ChestBlockEntity)level.getBlockEntity(first);
                var right=(ChestBlockEntity)level.getBlockEntity(second);
                h.assertTrue(left.getLootTable()!=null && right.getLootTable()!=null
                        && left.getLootTable().location().toString().equals(TIERS+"t3") && left.getLootTable().equals(right.getLootTable()),"Both halves carry T3");
                var combined=ChestBlock.getContainer((ChestBlock)chest,level.getBlockState(first),level,first,true);
                h.assertTrue(combined instanceof CompoundContainer && combined.getContainerSize()==54,"Native combined menu has 54 slots");
                combined.getItem(0);combined.getItem(27);
                h.assertTrue(!left.isEmpty() && !right.isEmpty() && left.getLootTable()==null && right.getLootTable()==null,"Opening each half resolves its one native roll");
                combined.clearContent();
                combined.setItem(35,Items.DIAMOND.getDefaultInstance());
                h.assertTrue(combined.getItem(35).is(Items.DIAMOND) && combined.countItem(Items.DIAMOND)==1
                        && left.getLootTable()==null && right.getLootTable()==null,"Both receipts consumed, player stock retained");
                for (int slot=0;slot<combined.getContainerSize();slot++)
                    if (slot!=35) h.assertTrue(combined.getItem(slot).isEmpty(),"Removed rewards stay removed in slot "+slot);
                level.setBlock(first,Blocks.AIR.defaultBlockState(),2);level.setBlock(second,Blocks.AIR.defaultBlockState(),2);
            }
        } finally { level.setBlock(first,firstOld,2);level.setBlock(second,secondOld,2); }
        h.succeed();
    }

    private BuenaContainerLootGameTests() {}
}
