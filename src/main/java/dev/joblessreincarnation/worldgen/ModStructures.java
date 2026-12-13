package dev.joblessreincarnation.worldgen;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import dev.joblessreincarnation.worldgen.buena.BuenaHomeRewards;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageStructure;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePiece;
import dev.joblessreincarnation.worldgen.buena.BuenaVegetation;
import dev.joblessreincarnation.worldgen.roa.RoaTerrainFeatures;
import dev.joblessreincarnation.worldgen.fittoa.FittoaFarmsteadStructure;
import dev.joblessreincarnation.worldgen.fittoa.FittoaFarmsteadPiece;
import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModStructures {
    private static final DeferredRegister<StructureType<?>> TYPES = DeferredRegister.create(Registries.STRUCTURE_TYPE, JoblessReincarnation.MOD_ID);
    private static final DeferredRegister<StructurePieceType> PIECES = DeferredRegister.create(Registries.STRUCTURE_PIECE, JoblessReincarnation.MOD_ID);
    private static final DeferredRegister<StructureProcessorType<?>> PROCESSORS = DeferredRegister.create(Registries.STRUCTURE_PROCESSOR, JoblessReincarnation.MOD_ID);
    public static final DeferredHolder<StructureProcessorType<?>, StructureProcessorType<BuenaHomeRewards>> HOME_REWARDS =
            PROCESSORS.register("buena_home_rewards", () -> () -> BuenaHomeRewards.CODEC);
    public static final DeferredHolder<StructureProcessorType<?>, StructureProcessorType<TemplateContainerLoot>> CONTAINER_LOOT =
            PROCESSORS.register("template_container_loot", () -> () -> TemplateContainerLoot.CODEC);
    private static final DeferredRegister<PlacementModifierType<?>> PLACEMENT = DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE,JoblessReincarnation.MOD_ID);
    private static final DeferredRegister<MapCodec<? extends BiomeModifier>> BIOME_MODIFIERS = DeferredRegister.create(NeoForgeRegistries.Keys.BIOME_MODIFIER_SERIALIZERS,JoblessReincarnation.MOD_ID);
    public static final DeferredHolder<PlacementModifierType<?>,PlacementModifierType<BuenaVegetation.Clearance>> BUENA_CLEARANCE =
            PLACEMENT.register("buena_clearance",()->()->BuenaVegetation.Clearance.CODEC);
    public static final DeferredHolder<MapCodec<? extends BiomeModifier>,MapCodec<BuenaVegetation>> BUENA_VEGETATION =
            BIOME_MODIFIERS.register("buena_vegetation",()->BuenaVegetation.CODEC);
    public static final DeferredHolder<PlacementModifierType<?>,PlacementModifierType<RoaTerrainFeatures.Clearance>> ROA_FEATURE_CLEARANCE =
            PLACEMENT.register("roa_feature_clearance",()->()->RoaTerrainFeatures.Clearance.CODEC);
    public static final DeferredHolder<MapCodec<? extends BiomeModifier>,MapCodec<RoaTerrainFeatures>> ROA_TERRAIN_FEATURES =
            BIOME_MODIFIERS.register("roa_terrain_features",()->RoaTerrainFeatures.CODEC);
    public static final DeferredHolder<StructureType<?>,StructureType<BuenaVillageStructure>> BUENA_VILLAGE =
            TYPES.register("buena_village",()->()->BuenaVillageStructure.CODEC);
    public static final DeferredHolder<StructurePieceType,StructurePieceType> BUENA_PIECE =
            PIECES.register("buena_village_piece",()->BuenaVillagePiece::restore);
    public static final DeferredHolder<StructureType<?>, StructureType<SylphietteMeetingStructure>> SYLPHIETTE_MEETING =
            TYPES.register("sylphiette_meeting", () -> () -> SylphietteMeetingStructure.CODEC);
    public static final DeferredHolder<StructureType<?>, StructureType<GreyratHomeStructure>> GREYRAT_HOME =
            TYPES.register("greyrat_home", () -> () -> GreyratHomeStructure.CODEC);
    public static final DeferredHolder<StructureType<?>,StructureType<FittoaFarmsteadStructure>> FITTOA_FARMSTEAD =
            TYPES.register("fittoa_farmstead",()->()->FittoaFarmsteadStructure.CODEC);
    public static final DeferredHolder<StructurePieceType,StructurePieceType> FITTOA_FARM_PIECE =
            PIECES.register("fittoa_farmstead",()->FittoaFarmsteadPiece::new);
    private ModStructures() { }
    public static void register(IEventBus bus) { dev.joblessreincarnation.worldgen.fittoa.FittoaWorldgen.register(bus); TYPES.register(bus); PIECES.register(bus); PROCESSORS.register(bus); PLACEMENT.register(bus); BIOME_MODIFIERS.register(bus); }
}
