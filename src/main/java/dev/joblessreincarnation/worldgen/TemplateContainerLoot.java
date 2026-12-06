package dev.joblessreincarnation.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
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

/** Opt-in during original template placement. Native generation owns transforms, chunk clipping and first-access loot. */
public final class TemplateContainerLoot extends StructureProcessor {
    /** Match the authored single chest in template coordinates, before any placement rotation. */
    public record ChestOverride(BlockPos pos, Direction facing, ResourceLocation table) {
        private static final com.mojang.serialization.Codec<ChestOverride> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("pos").forGetter(ChestOverride::pos),
                Direction.CODEC.fieldOf("facing").forGetter(ChestOverride::facing),
                ResourceLocation.CODEC.fieldOf("table").forGetter(ChestOverride::table)).apply(i, ChestOverride::new));
    }

    public static final MapCodec<TemplateContainerLoot> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            ResourceLocation.CODEC.fieldOf("chest_table").forGetter(p -> p.chestTable),
            ResourceLocation.CODEC.fieldOf("barrel_table").forGetter(p -> p.barrelTable),
            ChestOverride.CODEC.listOf().optionalFieldOf("single_chests", List.of()).forGetter(p -> p.overrides)
    ).apply(i, TemplateContainerLoot::new));

    private final ResourceLocation chestTable, barrelTable;
    private final List<ChestOverride> overrides;

    public TemplateContainerLoot(ResourceLocation chestTable, ResourceLocation barrelTable, List<ChestOverride> overrides) {
        this.chestTable = chestTable;
        this.barrelTable = barrelTable;
        this.overrides = List.copyOf(overrides);
    }

    @Override
    public StructureBlockInfo process(LevelReader level, BlockPos origin, BlockPos pivot, StructureBlockInfo original,
            StructureBlockInfo placed, StructurePlaceSettings settings, @Nullable StructureTemplate template) {
        var state = original.state();
        if (placed.state().getBlock() != state.getBlock()) return placed;
        ResourceLocation table;
        if (state.is(Blocks.BARREL)) {
            table = barrelTable;
        } else if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)) {
            table = chestTable;
            if (state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
                for (var entry : overrides) {
                    if (entry.pos().equals(original.pos()) && entry.facing() == state.getValue(ChestBlock.FACING)) {
                        table = entry.table();
                        break;
                    }
                }
            }
        } else return placed;

        if (!emptyInventory(original.nbt()) || !emptyInventory(placed.nbt())) return placed;
        CompoundTag data = placed.nbt() == null ? new CompoundTag() : placed.nbt().copy();
        data.putString("LootTable", table.toString());
        return new StructureBlockInfo(placed.pos(), placed.state(), data);
    }

    private static boolean emptyInventory(@Nullable CompoundTag tag) {
        if (tag == null) return true;
        if (tag.contains("LootTable")) return false;
        if (tag.contains("Items") && !(tag.get("Items") instanceof ListTag items && items.isEmpty())) return false;
        if (!tag.contains("components")) return true;
        if (!(tag.get("components") instanceof CompoundTag components)) return false;
        return !components.contains("minecraft:container_loot") && (!components.contains("minecraft:container")
                || components.get("minecraft:container") instanceof ListTag items && items.isEmpty());
    }

    @Override
    protected StructureProcessorType<?> getType() {
        return ModStructures.CONTAINER_LOOT.get();
    }
}
