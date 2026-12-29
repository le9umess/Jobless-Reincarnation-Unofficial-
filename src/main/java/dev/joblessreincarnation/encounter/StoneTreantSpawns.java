package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.FirstFire;
import dev.joblessreincarnation.roa.TurningPointScene;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.terrain.StoneTreantHabitat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class StoneTreantSpawns {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final ResourceKey<Biome> CANYON = ResourceKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(MOD, "demon_rift_canyon"));
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, MOD);
    static final DeferredHolder<SoundEvent, SoundEvent> SHAKE = sound("shake");
    static final DeferredHolder<SoundEvent, SoundEvent> UNFOLD = sound("unfold");
    static final DeferredHolder<SoundEvent, SoundEvent> HURT = sound("hurt");
    static final DeferredHolder<SoundEvent, SoundEvent> DEATH = sound("death");

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register("stone_treant." + name, location -> SoundEvent.createVariableRangeEvent(location));
    }

    public static void register(IEventBus bus) {
        SOUNDS.register(bus);
        bus.addListener((EntityAttributeCreationEvent event) ->
                event.put(ModContent.STONE_TREANT.get(), StoneTreantEntity.attributes().build()));
        bus.addListener((RegisterSpawnPlacementsEvent event) -> event.register(ModContent.STONE_TREANT.get(),
                SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                StoneTreantSpawns::allowed, RegisterSpawnPlacementsEvent.Operation.REPLACE));
    }

    private StoneTreantSpawns() {}

    public static boolean enabled(ServerLevel world) {
        return world.dimension() == Level.OVERWORLD && world.getServer().isSameThread()
                && world.getDifficulty() != Difficulty.PEACEFUL && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && DemonWorlds.identity(world).isPresent();
    }

    @SubscribeEvent public static void prepare(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel world && world.getGameTime() % 20 == 0
                && world.dimension() == Level.OVERWORLD) {
            // Peaceful exploration islands still admit the passive tortoise.
            StoneTreantHabitat.prepareNearby(world);
        }
    }

    @SubscribeEvent public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel world && world.dimension() == Level.OVERWORLD)
            StoneTreantHabitat.release(world);
    }

    /** Vanilla owns attempts, caps, time and the spawner. Never add a second per-player spawn loop. */
    public static boolean allowed(EntityType<StoneTreantEntity> type, ServerLevelAccessor level, MobSpawnType reason,
                                  BlockPos feet, RandomSource random) {
        return type == ModContent.STONE_TREANT.get() && reason == MobSpawnType.NATURAL
                && level instanceof ServerLevel world && admissible(world, feet, null);
    }

    static boolean admissible(ServerLevel world, BlockPos feet, @Nullable StoneTreantEntity actor) {
        if (!enabled(world) || world.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4) == null
                || !world.isPositionEntityTicking(feet) || !world.getWorldBorder().isWithinBounds(feet)
                || !world.getBlockState(feet.below()).is(dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("gravel_wash_stone")))
            return false;
        var centre = feet.getBottomCenter();
        if (!nearTravelers(world, centre) || !roomForOne(world, centre, actor)) return false;
        // Biome lookup can read the neighboring quart. Require a hot margin first.
        if (!dev.joblessreincarnation.npc.NpcLoadedChunks.ready(world, new AABB(feet).inflate(4))
                || !world.getBiome(feet).is(CANYON)) return false;
        return StoneTreantHabitat.canUnfold(world, feet, actor)
                && WildSpawnRules.hidden(world,WildSpawnRules.Species.TREANT,feet);
    }

    static boolean roomForOne(ServerLevel world, Vec3 centre, @Nullable StoneTreantEntity actor) {
        int enemies = 0;
        for (var mob : world.getEntitiesOfClass(Mob.class, AABB.ofSize(centre, 128, 128, 128).inflate(1.0E-5),
                m -> m != actor && m.isAlive() && m.getType().getCategory() == MobCategory.MONSTER)) {
            if (mob.distanceToSqr(centre) > 64 * 64) continue;
            if (mob instanceof StoneTreantEntity || ++enemies >= 8) return false;
        }
        return true;
    }

    private static boolean nearTravelers(ServerLevel world, Vec3 centre) {
        boolean present = false;
        for (var player : world.players()) {
            if (player.isSpectator() || !player.isAlive() || player.isFakePlayer()) continue;
            double d = player.distanceToSqr(centre);
            if (d <= 24 * 24) return false;
            if (d <= 96 * 96 && traveler(player)) present = true;
        }
        return present;
    }

    public static boolean traveler(ServerPlayer player) {
        return !player.isCreative() && !player.isSpectator() && !player.isFakePlayer()
                && player.isAlive() && !player.isRemoved() && player.connection != null
                && !player.hasDisconnected() && player.connection.player == player && player.connection.isAcceptingMessages()
                && player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && player.getCamera() == player && !player.isSleeping() && !player.isChangingDimension()
                && !player.getAbilities().invulnerable && !player.wonGame
                && !FirstFire.engaged(player) && !TurningPointScene.occupied(player)
                && !NpcDialogues.reading(player) && !VoyageService.hasTrip(player);
    }
}
