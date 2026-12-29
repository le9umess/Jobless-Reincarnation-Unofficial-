package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.WildSpawnRules;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.CoyoteHabitat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import org.jetbrains.annotations.Nullable;

/** Vanilla selects one natural seed. Only a complete, live quartet ever gets a roster. */
public final class CoyoteSpawns {
    private static final int SIZE = 4;
    // Vanilla counts the seed after joining. The other three are outside its callback. Expire
    // this correction with the exact native snapshot, not a day time or a global dimension ID.
    private static final Map<NaturalSpawner.SpawnState, Integer> EXTRAS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<PaxCoyoteEntity> JOINING = new ThreadLocal<>();

    private CoyoteSpawns() {}

    public static void register(IEventBus bus) {
        bus.addListener((EntityAttributeCreationEvent event) ->
                event.put(ModContent.PAX_COYOTE.get(), PaxCoyoteEntity.attributes().build()));
        bus.addListener((RegisterSpawnPlacementsEvent event) -> event.register(ModContent.PAX_COYOTE.get(),
                SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                CoyoteSpawns::allowed, RegisterSpawnPlacementsEvent.Operation.REPLACE));
    }

    public static boolean allowed(EntityType<PaxCoyoteEntity> type, ServerLevelAccessor level, MobSpawnType reason,
                                  BlockPos feet, RandomSource random) {
        return type == ModContent.PAX_COYOTE.get() && reason == MobSpawnType.NATURAL
                && level instanceof ServerLevel world && admissible(world, feet, null);
    }

    static boolean admissible(ServerLevel world, BlockPos feet, @Nullable PaxCoyoteEntity seed) {
        if (JOINING.get() != null) {
            // A companion's own position event may delegate back here. Never start a nested group.
            return seed != null && seed == JOINING.get() && seed.companion && seed.level() == world
                    && seed.position().equals(feet.getBottomCenter()) && bodyClear(world, feet, seed, false);
        }
        return (seed == null || !seed.companion) && !positions(world, feet, seed, false).isEmpty();
    }

    static boolean roomForPack(ServerLevel world, Vec3 centre, @Nullable PaxCoyoteEntity seed) {
        return room(world, centre, seed == null ? List.of() : List.of(seed));
    }

    private static boolean room(ServerLevel world, Vec3 centre, List<PaxCoyoteEntity> own) {
        int others = 0;
        for (var mob : world.getEntitiesOfClass(Mob.class, AABB.ofSize(centre, 130, 130, 130),
                m -> m.isAlive() && m.getType().getCategory() == MobCategory.MONSTER)) {
            if (mob.distanceToSqr(centre) > 64 * 64 || own.contains(mob)) continue;
            if (mob instanceof PaxCoyoteEntity || ++others > 8 - SIZE) return false;
        }
        return true;
    }

    static boolean capacity(int chunks, int counted, int extras, boolean seedCounted) {
        long max = (long) MobCategory.MONSTER.getMaxInstancesPerChunk() * chunks / (17 * 17);
        return chunks > 0 && counted >= 0 && extras >= 0
                && (long) counted + extras + SIZE - (seedCounted ? 1 : 0) <= max;
    }

    private static boolean capacity(@Nullable NaturalSpawner.SpawnState state, boolean seedCounted) {
        return state != null && capacity(state.getSpawnableChunkCount(),
                state.getMobCategoryCounts().getInt(MobCategory.MONSTER), EXTRAS.getOrDefault(state, 0), seedCounted);
    }

    private static boolean travelers(ServerLevel world, Vec3 at) {
        boolean nearby = false;
        for (var player : world.players()) {
            if (!player.isAlive() || player.isRemoved() || player.isFakePlayer() || player.isSpectator()) continue;
            double d = player.distanceToSqr(at);
            if (d <= 24 * 24) return false;
            if (d <= 96 * 96 && world.getEntity(player.getUUID()) == player && StoneTreantSpawns.traveler(player))
                nearby = true;
        }
        return nearby;
    }

    private static boolean hot(ServerLevel world, BlockPos pos) {
        return world.isInWorldBounds(pos) && world.getWorldBorder().isWithinBounds(pos)
                && world.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null
                && world.isPositionEntityTicking(pos) && world.areEntitiesLoaded(ChunkPos.asLong(pos));
    }

    /** Include the future alpha size even before the size attribute has refreshed its real AABB. */
    static boolean bodyClear(ServerLevel world, BlockPos feet, @Nullable PaxCoyoteEntity actor, boolean alpha) {
        var size = ModContent.PAX_COYOTE.get().getDimensions();
        var box = (alpha ? size.scale(1.10F) : size).makeBoundingBox(feet.getBottomCenter());
        if (actor != null) {
            if (actor.level() != world || !actor.isAlive() || !actor.position().equals(feet.getBottomCenter())
                    || actor.isVehicle() || actor.isPassenger()) return false;
            box = box.minmax(actor.getBoundingBox()).minmax(actor.getDimensions(actor.getPose()).makeBoundingBox(actor.position()));
        }
        return hot(world, feet) && NpcLoadedChunks.ready(world, box) && !world.containsAnyLiquid(box)
                && world.noCollision(actor, box) && world.getEntities(actor, box, e -> e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.blocksBuilding || e.canBeCollidedWith())).isEmpty();
    }

    private static List<BlockPos> positions(ServerLevel world, BlockPos feet, @Nullable PaxCoyoteEntity seed,
                                            boolean seedCounted) {
        if (!world.getServer().isSameThread() || world.dimension() != Level.OVERWORLD
                || !StoneTreantSpawns.enabled(world) || !hot(world, feet)
                || !capacity(world.getChunkSource().getLastSpawnState(), seedCounted)
                || !travelers(world, feet.getBottomCenter()) || !roomForPack(world, feet.getBottomCenter(), seed))
            return List.of();
        var pads = CoyoteHabitat.formation(world, feet, seed);
        if (pads.size() != SIZE || !bodyClear(world, feet, seed, true)) return List.of();
        for (int i = 1; i < SIZE; i++) {
            var at = pads.get(i).getBottomCenter();
            if (!travelers(world, at) || !roomForPack(world, at, seed)) return List.of();
        }
        var id = DemonWorlds.identity(world).orElse(null);
        var groups = CoyoteGroups.of(world);
        return groups != null && groups.clearOf(id,feet)
                && pads.stream().allMatch(p -> WildSpawnRules.hidden(world,WildSpawnRules.Species.PACK,p))
                ? pads : List.of();
    }

    private static boolean natural(PaxCoyoteEntity mob) {
        return mob.natural && mob.getSpawnType() == MobSpawnType.NATURAL && !mob.isSpawnCancelled() && mob.isAlive();
    }

    static boolean form(ServerLevel world, PaxCoyoteEntity seed) {
        if (JOINING.get() != null || !world.getServer().isSameThread() || seed.level() != world || seed.companion
                || !natural(seed) || world.getEntity(seed.getUUID()) != seed || seed.tickCount > 1) return false;
        // If called from an insertion callback at tick zero the vanilla callback may still be pending.
        boolean counted = seed.tickCount > 0;
        var pads = positions(world, seed.blockPosition(), seed, counted);
        if (pads.isEmpty()) return false;
        var state = world.getChunkSource().getLastSpawnState();
        var id = DemonWorlds.identity(world).orElse(null);
        var groups = CoyoteGroups.of(world);
        if (state == null || id == null || groups == null) return false;
        var ground = padStates(world, pads);
        if (ground.isEmpty()) return false;
        boolean joined = transact(world, seed, pads, groups, id, members -> {
            if (!StoneTreantSpawns.enabled(world) || world.getChunkSource().getLastSpawnState() != state
                    || !capacity(state, counted) || !DemonWorlds.identity(world).filter(id::equals).isPresent()
                    || !ground.equals(padStates(world, pads)) || !CoyoteHabitat.safePack(world, pads)) return false;
            for (var pos : pads) {
                var at = pos.getBottomCenter();
                if (!travelers(world, at) || !room(world, at, members)
                        || !groups.clearOf(id, seed.blockPosition())
                        || !WildSpawnRules.hidden(world,WildSpawnRules.Species.PACK,pos)) return false;
            }
            return true;
        });
        if (joined) EXTRAS.merge(state, SIZE - 1, Integer::sum);
        return joined;
    }

    // Joining is synchronous, but other mods may edit the pad inside their event callbacks.
    // Compare only the four already approved 3x3 pads in the same loaded chunk.
    private static List<BlockState> padStates(ServerLevel world, List<BlockPos> pads) {
        var owner = new ChunkPos(pads.getFirst());
        var chunk = world.getChunkSource().getChunkNow(owner.x, owner.z);
        if (chunk == null) return List.of();
        var states = new ArrayList<BlockState>(SIZE * 27);
        for (var feet : pads) {
            for (var p : BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, 1, 1))) {
                if (p.getX() >> 4 != owner.x || p.getZ() >> 4 != owner.z) return List.of();
                states.add(chunk.getBlockState(p));
            }
        }
        return states;
    }

    /** The caller owns the original seed. Only this transaction owns the three new entities. */
    static boolean transact(ServerLevel world, PaxCoyoteEntity seed, List<BlockPos> pads, CoyoteGroups groups,
                            UUID id, Predicate<List<PaxCoyoteEntity>> finalGate) {
        if (!world.getServer().isSameThread() || JOINING.get() != null || pads.size() != SIZE || !natural(seed)
                || seed.level() != world || seed.companion || world.getEntity(seed.getUUID()) != seed
                || !bodyClear(world, pads.getFirst(), seed, true)) return false;
        var members = new ArrayList<PaxCoyoteEntity>(SIZE);
        members.add(seed);
        UUID key = seed.getUUID();
        boolean registered = false, committed = false;
        JOINING.set(seed);
        try {
            for (int i = 1; i < SIZE; i++) {
                var at = pads.get(i);
                if (!bodyClear(world, at, null, false)
                        || !SpawnPlacements.isSpawnPositionOk(ModContent.PAX_COYOTE.get(), world, at)) return false;
                var wolf = ModContent.PAX_COYOTE.get().create(world);
                if (wolf == null) return false;
                members.add(wolf);
                wolf.companion = true;
                wolf.moveTo(at.getBottomCenter(), seed.getYRot(), 0);
                JOINING.set(wolf);
                if (!EventHooks.checkSpawnPosition(wolf, world, MobSpawnType.NATURAL)
                        || !bodyClear(world, at, wolf, false)) return false;
                JOINING.set(seed);
                EventHooks.finalizeMobSpawn(wolf, world, world.getCurrentDifficultyAt(at), MobSpawnType.NATURAL, null);
                if (!natural(wolf) || !wolf.companion || !bodyClear(world, at, wolf, false)
                        || !world.addFreshEntity(wolf) || world.getEntity(wolf.getUUID()) != wolf) return false;
            }
            for (int i = 0; i < SIZE; i++) {
                var mob = members.get(i);
                var at = pads.get(i);
                if (!natural(mob) || world.getEntity(mob.getUUID()) != mob || mob.companion != (i != 0)
                        || !bodyClear(world, at, mob, i == 0)
                        || !SpawnPlacements.isSpawnPositionOk(mob.getType(), world, at)) return false;
            }
            if (!key.equals(seed.getUUID()) || !finalGate.test(List.copyOf(members))) return false;
            registered = groups.register(id, pads.getFirst(), members.stream().map(Entity::getUUID).toList());
            if (!registered) return false;
            for (int i = 0; i < SIZE; i++) members.get(i).bind(key, i);
            committed = true;
            return true;
        } finally {
            try {
                if (!committed) {
                    if (registered) groups.retire(id, key);
                    for (int i = 1; i < members.size(); i++) members.get(i).discard();
                }
            } finally { JOINING.remove(); }
        }
    }
}
