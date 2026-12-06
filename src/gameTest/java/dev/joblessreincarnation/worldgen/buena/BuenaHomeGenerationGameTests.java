package dev.joblessreincarnation.worldgen.buena;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuenaHomeGenerationGameTests {
    private static BuenaVillagePlan assessed(BuenaVillageLayout layout) {
        return BuenaVillagePlan.assess(42,-73,-109,BlockPos.ZERO,layout,(x,z)->new BuenaVillagePlan.Column(70,true),-64,320);
    }

    private static BuenaVillagePlan originalReleaseReservation(BuenaVillagePlan plan) {
        var tag = plan.save();
        tag.putInt("format", 4);
        if (!tag.contains("townsfolk")) tag.put("townsfolk", new net.minecraft.nbt.ListTag());
        return BuenaVillagePlan.load(tag);
    }

    @GameTest(template="empty")
    public static void onlyNewReservationsCanPlaceTheTwoHomeTables(GameTestHelper h) {
        var level = h.getLevel();
        var resources = level.getServer().getResourceManager();
        var manager = level.getStructureManager();
        var layout = BuenaVillageLayout.forNewWorld(resources, manager);
        var old = assessed(layout);
        var roster = BuenaTownsfolk.reserve(resources,old,layout,List.of());
        var fresh = originalReleaseReservation(roster).withSpawn(new BlockPos(1,70,2));
        h.assertTrue(!roster.townsfolk.isEmpty() && fresh.townsfolk.equals(roster.townsfolk), "Original frozen roster");
        var legacy = assessed(BuenaVillageLayout.load(resources,manager));
        h.assertTrue(legacy.withNewContainerRewards().rewards == BuenaVillagePlan.Rewards.NONE, "Legacy layout cannot opt in");
        for (var reservation : List.of(legacy,old,roster,originalReleaseReservation(old),fresh)) {
            var plan = BuenaVillagePlan.load(reservation.save());
            h.assertTrue(plan.sameReservation(reservation) && plan.save().equals(reservation.save()), "Reservation profile and roster survive a restart");
            var ledgerTag = new CompoundTag();
            ledgerTag.putInt("format",1);
            ledgerTag.putBoolean("eligible",true);
            var ledger = BuenaVillageData.load(ledgerTag, level.registryAccess());
            ledger.reserve(plan,1,0);
            ledger.chunkFinished(plan.id,plan.anchor());
            var restored = BuenaVillageData.load(ledger.save(new CompoundTag(),level.registryAccess()),level.registryAccess());
            h.assertTrue(restored.generatedChunks()==1 && restored.plan().sameReservation(plan), "Partial village keeps its exact reservation");
            if (plan.layoutVersion == BuenaVillageLayout.Version.V02 && plan.rewards == BuenaVillagePlan.Rewards.NONE) {
                try {
                    restored.reserve(plan.withNewContainerRewards(),1,0);
                    throw new AssertionError("Existing V02 reservation was upgraded in place");
                } catch (IllegalStateException expected) { /* A reserved village cannot change its content. */ }
            }
            var template = manager.get(plan.layoutVersion.homeTemplate).orElseThrow();
            var raw = new ArrayList<>(template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),Blocks.CHEST));
            raw.addAll(template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),Blocks.CHISELED_BOOKSHELF));
            h.assertValueEqual(raw.size(),11,"Nine chest and two shelf records");
            for (var rotation : Rotation.values()) {
                var settings = new StructurePlaceSettings().setRotation(rotation);
                BuenaVillageRewards.configure(settings,plan,"greyrat_home",plan.layoutVersion.homeTemplate);
                var origin = new BlockPos(-20,70,-31);
                var processed = StructureTemplate.processBlockInfos(level,origin,origin,settings,raw,template);
                for (int i=0;i<raw.size();i++) {
                    var local = raw.get(i);
                    var placed = processed.get(i);
                    String table = tableAt(local.pos());
                    h.assertValueEqual(placed.pos(), StructureTemplate.calculateRelativePosition(settings,local.pos()).offset(origin), "Correct rotated world coordinates");
                    if (plan.rewards == BuenaVillagePlan.Rewards.HOME_ONLY && table!=null) {
                        h.assertTrue(local.nbt()==null && placed.nbt()!=null && placed.nbt().getString("LootTable").equals("jobless_reincarnation:chests/greyrat_home/"+table), "Only a new placement receives table "+table);
                    } else h.assertTrue(Objects.equals(placed.nbt(),local.nbt()), "Preserve original shelf or chest at "+local.pos());
                }
            }
        }

        var damaged = fresh.save();
        damaged.remove("townsfolk");
        var invalidLedger = new CompoundTag();
        invalidLedger.putInt("format",1);
        invalidLedger.putBoolean("eligible",true);
        invalidLedger.put("plan",damaged);
        var inert = BuenaVillageData.load(invalidLedger,level.registryAccess());
        h.assertTrue(!inert.compatible() && inert.plan()==null && invalidLedger.equals(inert.save(new CompoundTag(),level.registryAccess())),
                "A truncated format-4 roster stays inert and is preserved verbatim");

        var template = manager.get(layout.version.homeTemplate).orElseThrow();
        var target = h.absolutePos(new BlockPos(2,2,2));
        var oldState = level.getBlockState(target);
        try {
            for (var local : template.filterBlocks(BlockPos.ZERO,new StructurePlaceSettings(),Blocks.CHEST)) {
                String table = tableAt(local.pos());
                if (table==null) continue;
                var rotation = Rotation.CLOCKWISE_90;
                var settings = new StructurePlaceSettings().setRotation(rotation).setKnownShape(true).setIgnoreEntities(true).setBoundingBox(new BoundingBox(target));
                var origin = target.subtract(StructureTemplate.calculateRelativePosition(settings,local.pos()));
                BuenaVillageRewards.configure(settings,fresh,"greyrat_home",layout.version.homeTemplate);
                level.setBlock(target,Blocks.AIR.defaultBlockState(),2);
                h.assertTrue(template.placeInWorld(level,origin,origin,settings,RandomSource.create(42),2), "Native clipped template placement");
                var chest = (ChestBlockEntity)level.getBlockEntity(target);
                h.assertTrue(chest!=null && chest.getLootTable()!=null && chest.getLootTable().location().getPath().equals("chests/greyrat_home/"+table)
                        && chest.getBlockState().getValue(ChestBlock.FACING)==rotation.rotate(local.state().getValue(ChestBlock.FACING)), "Native chest payload and rotated facing for "+table);
            }
        } finally { level.setBlock(target,oldState,2); }
        h.succeed();
    }

    private static String tableAt(BlockPos pos) {
        if (pos.equals(new BlockPos(13,5,14))) return "birthday";
        if (pos.equals(new BlockPos(19,1,10))) return "household";
        return null;
    }

    private BuenaHomeGenerationGameTests() {}
}
