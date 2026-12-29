package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.encounter.WildSpawnRules;
import dev.joblessreincarnation.encounter.WildSpawns;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat;
import dev.joblessreincarnation.worldgen.demon.terrain.WildHabitat.Kind;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.WeakHashMap;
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

public final class AcidWolfSpawns {
    // Server thread only. A value must not keep a level, an actor or a chunk alive.
    private static final WeakHashMap<ServerLevel, Births> RECENT = new WeakHashMap<>();

    static final class Births {
        private static final int TICKS = 6_000, RADIUS = 256;
        private record Birth(BlockPos origin, long tick) {}
        private final UUID world;
        private final ArrayDeque<Birth> births = new ArrayDeque<>();

        Births(UUID world) { this.world = world; }

        boolean clear(UUID id, BlockPos feet, long now) {
            if (!world.equals(id)) return true;
            if (!births.isEmpty() && now < births.getLast().tick) births.clear();
            while (!births.isEmpty() && now - births.getFirst().tick >= TICKS) births.removeFirst();
            for (var birth : births)
                if (!WildSpawnRules.separated(feet, birth.origin, RADIUS)) return false;
            return true;
        }

        boolean remember(BlockPos position, long now) {
            if (!clear(world, position, now)) return false;
            births.addLast(new Birth(position.immutable(), now));
            return true;
        }
    }

    private AcidWolfSpawns() {}

    public static void register(IEventBus bus) {
        bus.addListener((EntityAttributeCreationEvent event) ->
                event.put(ModContent.ACID_WOLF.get(), AcidWolfEntity.attributes().build()));
        bus.addListener((RegisterSpawnPlacementsEvent event) -> event.register(ModContent.ACID_WOLF.get(),
                SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                AcidWolfSpawns::allowed, RegisterSpawnPlacementsEvent.Operation.REPLACE));
    }

    public static boolean allowed(EntityType<AcidWolfEntity> type, ServerLevelAccessor level,
                                  MobSpawnType reason, BlockPos feet, RandomSource random) {
        return type == ModContent.ACID_WOLF.get() && reason == MobSpawnType.NATURAL
                && level instanceof ServerLevel world && admissible(world,feet,null);
    }

    static boolean admissible(ServerLevel world, BlockPos feet, @Nullable AcidWolfEntity actor) {
        return birthClear(world, feet) && WildSpawns.admits(world, feet, actor, Kind.ACID_WOLF);
    }

    static boolean birthClear(ServerLevel level, BlockPos feet) {
        if (!level.getServer().isSameThread()) return false;
        var id = DemonWorlds.identity(level).orElse(null);
        if (id == null) return false;
        var history = RECENT.get(level);
        return history == null || history.clear(id, feet, level.getGameTime());
    }

    /** Final same-tick compare-and-record, after all other gates and before clearing pending. */
    static boolean confirm(ServerLevel level, AcidWolfEntity wolf) {
        if (!level.getServer().isSameThread()) return false;
        var id = DemonWorlds.identity(level).orElse(null);
        if (id == null || !wolf.pendingIn(level, id)) return false;
        var history = RECENT.get(level);
        if (history == null || !id.equals(history.world)) RECENT.put(level, history = new Births(id));
        return history.remember(wolf.origin(), level.getGameTime());
    }

    static boolean safe(ServerLevel world, BlockPos feet) {
        return WildHabitat.mayStay(world, feet, Kind.ACID_WOLF);
    }

    static boolean chasing(ServerLevel world, BlockPos feet) {
        return WildHabitat.chasing(world, feet);
    }
}
