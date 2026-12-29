package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.encounter.WildSpawns;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import org.jetbrains.annotations.Nullable;

public final class GreatTortoiseSpawns {
    private GreatTortoiseSpawns() {}

    public static void register(IEventBus bus) {
        bus.addListener((EntityAttributeCreationEvent event) ->
                event.put(ModContent.GREAT_TORTOISE.get(), GreatTortoiseEntity.attributes().build()));
        bus.addListener((RegisterSpawnPlacementsEvent event) -> event.register(ModContent.GREAT_TORTOISE.get(),
                SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                GreatTortoiseSpawns::allowed, RegisterSpawnPlacementsEvent.Operation.REPLACE));
    }

    public static boolean allowed(EntityType<GreatTortoiseEntity> type, ServerLevelAccessor level,
                                  MobSpawnType reason, BlockPos feet, RandomSource random) {
        return type == ModContent.GREAT_TORTOISE.get() && reason == MobSpawnType.NATURAL
                && level instanceof ServerLevel world && (
                GreatTortoiseEntity.prefersAdult(world, feet) && admissible(world,feet,null,true)
                        || admissible(world, feet, null, false));
    }

    static boolean admissible(ServerLevel world, BlockPos feet, @Nullable GreatTortoiseEntity actor, boolean adult) {
        return WildSpawns.admits(world, feet, actor, adult ? Kind.ADULT : Kind.TORTOISE);
    }

    static boolean safe(ServerLevel world, BlockPos feet, boolean adult) {
        return WildHabitat.mayStay(world, feet, adult ? Kind.ADULT : Kind.TORTOISE);
    }
}
