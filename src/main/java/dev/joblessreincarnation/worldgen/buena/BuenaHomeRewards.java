package dev.joblessreincarnation.worldgen.buena;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.ModStructures;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.jetbrains.annotations.Nullable;

/** Adds unopened loot to the two authored empty chests during their original clipped placement. */
public final class BuenaHomeRewards extends StructureProcessor {
    private static final BuenaHomeRewards INSTANCE = new BuenaHomeRewards();
    public static final MapCodec<BuenaHomeRewards> CODEC = MapCodec.unit(INSTANCE);
    private static final BlockPos BIRTHDAY = new BlockPos(13, 5, 14);
    private static final BlockPos HOUSEHOLD = new BlockPos(19, 1, 10);

    private BuenaHomeRewards() {}

    static void configure(StructurePlaceSettings settings, BuenaVillagePlan reservation, String part, ResourceLocation template) {
        if (reservation.rewards == BuenaVillagePlan.Rewards.HOME_ONLY && "greyrat_home".equals(part) && reservation.layoutVersion.homeTemplate.equals(template)) {
            settings.addProcessor(INSTANCE);
        }
    }

    @Override
    public StructureBlockInfo process(LevelReader level, BlockPos origin, BlockPos pivot, StructureBlockInfo original,
            StructureBlockInfo placed, StructurePlaceSettings settings, @Nullable StructureTemplate template) {
        if (!original.state().is(Blocks.CHEST) || original.nbt() != null || placed.nbt() != null
                || original.state().getValue(ChestBlock.TYPE) != ChestType.SINGLE) return placed;
        Direction facing = original.state().getValue(ChestBlock.FACING);
        String table;
        if (BIRTHDAY.equals(original.pos()) && facing == Direction.WEST) table = "birthday";
        else if (HOUSEHOLD.equals(original.pos()) && facing == Direction.SOUTH) table = "household";
        else return placed;

        CompoundTag data = new CompoundTag();
        data.putString("LootTable", JoblessReincarnation.MOD_ID + ":chests/greyrat_home/" + table);
        return new StructureBlockInfo(placed.pos(), placed.state(), data);
    }

    @Override
    protected StructureProcessorType<?> getType() {
        return ModStructures.HOME_REWARDS.get();
    }
}
