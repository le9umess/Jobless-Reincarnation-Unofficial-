package dev.joblessreincarnation.worldgen.buena;

import dev.joblessreincarnation.worldgen.TemplateContainerLoot;
import dev.joblessreincarnation.worldgen.TemplateContainerLoot.ChestOverride;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

final class BuenaVillageRewards {
    private static final ResourceLocation T1 = BuenaVillageLayout.id("chests/buena_village/t1");
    private static final ResourceLocation T2 = BuenaVillageLayout.id("chests/buena_village/t2");
    private static final ResourceLocation T3 = BuenaVillageLayout.id("chests/buena_village/t3");
    private static final TemplateContainerLoot COTTAGE = new TemplateContainerLoot(T1, T1, List.of());
    private static final TemplateContainerLoot WORKSHOP = new TemplateContainerLoot(T2, T1, List.of());
    private static final TemplateContainerLoot OUTSKIRTS = new TemplateContainerLoot(T3, T1, List.of());
    private static final TemplateContainerLoot HOME = new TemplateContainerLoot(T1, T1, List.of(
            new ChestOverride(new BlockPos(19, 1, 10), Direction.SOUTH, BuenaVillageLayout.id("chests/greyrat_home/household")),
            new ChestOverride(new BlockPos(13, 5, 14), Direction.WEST, BuenaVillageLayout.id("chests/greyrat_home/birthday")),
            new ChestOverride(new BlockPos(12, 1, 15), Direction.NORTH, T2),
            new ChestOverride(new BlockPos(13, 1, 15), Direction.NORTH, T2),
            new ChestOverride(new BlockPos(19, 5, 4), Direction.SOUTH, T2),
            new ChestOverride(new BlockPos(20, 5, 4), Direction.SOUTH, T2)));

    static void configure(StructurePlaceSettings settings, BuenaVillagePlan plan, String part, ResourceLocation template) {
        if (plan.rewards == BuenaVillagePlan.Rewards.HOME_ONLY) {
            BuenaHomeRewards.configure(settings,plan,part,template);
        } else if (plan.rewards == BuenaVillagePlan.Rewards.ALL_CONTAINERS) {
            var processor = switch (part) {
                case "greyrat_home" -> plan.layoutVersion.homeTemplate.equals(template) ? HOME : COTTAGE;
                case "watermill", "house_02", "house_04", "house_08", "house_12" -> WORKSHOP;
                case "rawls_cabin", "watchtower" -> OUTSKIRTS;
                default -> COTTAGE;
            };
            settings.addProcessor(processor);
        }
    }

    private BuenaVillageRewards() {}
}
