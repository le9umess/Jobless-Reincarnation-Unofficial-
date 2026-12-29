package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.AttackSpellRules;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.magic.IcicleFieldEntity;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import org.jetbrains.annotations.Nullable;

/** Opt-in site for exactly one SCOUT encounter. No registry, global party map or save state. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class JourneyTreant implements StoneTreantEntity.Site {
    public enum Wood { NONE, DRY, WET }

    private @Nullable Delivery delivery;
    private final ServerLevel level;
    private final BlockPos root;
    private final Predicate<ServerPlayer> participant;
    private @Nullable RoaActor striker;
    private long strikeTick;
    private boolean struck;
    private int hits;
    private record Splash(StoneTreantEntity tree, DamageSource source, Vec3 from) {}
    private @Nullable Splash splash;
    private @Nullable DamageSource taking;
    private @Nullable DamageSource lethal;
    private boolean dropsEnabled;

    JourneyTreant(ServerLevel level, BlockPos root, List<BlockState> floor, Predicate<ServerPlayer> participant) {
        this.level = level;
        this.root = root.immutable();
        if (floor.size() != 9) throw new IllegalArgumentException("Missing quarry floor");
        this.participant = Objects.requireNonNull(participant);
    }

    /** The director owns the live lease and the personal SCOUT checks. The predicate is
     * intentionally evaluated at each interaction, including when nobody has chosen yet. */
    public static @Nullable StoneTreantEntity spawn(ServerLevel level, BlockPos feet, Predicate<ServerPlayer> participant) {
        if (!level.getServer().isSameThread() || level != level.getServer().overworld()
                || level.getDifficulty() == Difficulty.PEACEFUL || !hot(level, feet)
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var route = JourneyRoute.resolve(level);
        if (route == null || !feet.equals(route.quarry())) return null;
        var state = level.getChunkSource().randomState();
        var atlas = DemonWorlds.active(state);
        var surface = fixed.islands(state);
        if (atlas == null || surface == null || surface.atlas() != atlas) return null;
        var expected = naturalFloor(surface, feet, level);
        if (expected.isEmpty()) return null;
        var site = new JourneyTreant(level, feet, expected, participant);
        if (!site.free(null)) return null;
        var mob = ModContent.STONE_TREANT.get().create(level);
        if (mob == null) return null;
        boolean joined = false;
        try {
            mob.journey = site;
            mob.moveTo(feet.getBottomCenter());
            mob.setOnGround(true);
            if (!site.approach(route.scout(), mob)
                    || !EventHooks.checkSpawnPosition(mob, level, MobSpawnType.EVENT)) return null;
            EventHooks.finalizeMobSpawn(mob, level, level.getCurrentDifficultyAt(feet), MobSpawnType.EVENT, null);
            if (!site.prepared(mob) || !level.addFreshEntity(mob) || level.getEntity(mob.getUUID()) != mob
                    || !site.prepared(mob) || !site.approach(route.scout(), mob)) return null;
            joined = true;
            return mob;
        } finally {
            if (!joined) mob.discard();
        }
    }

    // Reuse the unblended NOISE column. Do not warm sites, place features or sample live terrain
    // as the reference. The proposed pad must be valid; its live material may have changed.
    static List<BlockState> naturalFloor(IslandSurface surface, BlockPos feet, LevelHeightAccessor span) {
        DemonAtlas atlas = surface.atlas();
        var terrain = new IslandTerrain(atlas, atlas.main());
        var result = new ArrayList<BlockState>(9);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int x = feet.getX() + dx, z = feet.getZ() + dz;
            var column = terrain.sample(x, z);
            if (column.blend() != 1 || column.sea() || column.salt() || column.trail()
                    || column.washEdge() < 4 || column.ground() + 1 != feet.getY()) return List.of();
            result.add(surface.column(x, z, column, span, null).getBlock(column.ground()));
        }
        return List.copyOf(result);
    }

    private boolean prepared(StoneTreantEntity mob) {
        return mob.journey == this && mob.isAlive() && !mob.isRemoved() && !mob.isPassenger() && !mob.isVehicle()
                && mob.level() == level && mob.position().equals(root.getBottomCenter())
                && mob.getSpawnType() == MobSpawnType.EVENT && !mob.isSpawnCancelled()
                && !mob.shouldBeSaved() && free(mob);
    }

    private static AABB pad(BlockPos feet) {
        return AABB.ofSize(feet.getBottomCenter().add(0, 1.5, 0), 3, 3, 3);
    }

    private static boolean hot(ServerLevel world, BlockPos feet) {
        if (!world.getServer().isSameThread() || !world.isInWorldBounds(feet.below())
                || !world.isInWorldBounds(feet.above(2))) return false;
        var border = world.getWorldBorder();
        var box = pad(feet);
        if (box.minX < border.getMinX() || box.minZ < border.getMinZ()
                || box.maxX > border.getMaxX() || box.maxZ > border.getMaxZ()
                || !NpcLoadedChunks.ready(world, box)) return false;
        for (int x = -1; x <= 1; x += 2) for (int z = -1; z <= 1; z += 2) {
            var corner = feet.offset(x, 0, z);
            if (world.getChunkSource().getChunkNow(corner.getX() >> 4, corner.getZ() >> 4) == null
                    || !world.isPositionEntityTicking(corner) || !world.areEntitiesLoaded(ChunkPos.asLong(corner))) return false;
        }
        return true;
    }

    @Override public boolean stable(ServerLevel world, BlockPos feet) {
        return level == world && root.equals(feet) && world.getDifficulty() != Difficulty.PEACEFUL
                && hot(world, feet) && columns(world, feet);
    }

    private static boolean columns(ServerLevel world, BlockPos root) {
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var base = root.offset(dx, -1, dz);
            var chunk = world.getChunkSource().getChunkNow(base.getX() >> 4, base.getZ() >> 4);
            if (chunk == null) return false;
            var ground = chunk.getBlockState(base);
            if (!ground.getFluidState().isEmpty() || ground.hasBlockEntity()
                    || !ground.isCollisionShapeFullBlock(chunk, base)) return false;
            for (int y = 1; y <= 3; y++) {
                var cell = chunk.getBlockState(base.above(y));
                if (!cell.isAir() || !cell.getFluidState().isEmpty()) return false;
            }
        }
        return true;
    }

    private static boolean occupied(ServerLevel level, BlockPos feet, @Nullable StoneTreantEntity self) {
        // Loose wood or XP from the previous kill must not start a fallback for the next member.
        return !level.getEntities(self, pad(feet), e -> !e.isRemoved() && !e.isSpectator()
                && (e instanceof LivingEntity || e.blocksBuilding || e.canBeCollidedWith())).isEmpty();
    }

    private boolean free(@Nullable StoneTreantEntity self) {
        return stable(level, root) && !occupied(level, root, self);
    }

    /** Only a physical obstruction on a loaded pad counts towards the demonstration.
     * A missing route, cold cells, spawn veto or retry delay alone is not evidence. A
     * living tree may be approached from any side; players beside it do not block it. */
    public static boolean obstructed(ServerLevel level, JourneyRoute route, @Nullable StoneTreantEntity live) {
        return obstructed(level, route, live, false);
    }

    /** Recheck the original sight line for a stone placed before the party arrived.
     * Do not count the tree itself or a player standing beside it as an obstruction. */
    public static boolean obstructed(ServerLevel level, JourneyRoute route, @Nullable StoneTreantEntity live,
                                     boolean checkApproach) {
        var feet = route.quarry();
        if (!hot(level, feet)) return false;
        if (!columns(level, feet)) return true;
        if (live != null && !checkApproach) return false;
        var from = route.scout().getBottomCenter().add(0, 1.5, 0);
        var to = feet.getBottomCenter().add(0, .55, 0);
        if (from.distanceToSqr(to) > 16 * 16 || !NpcLoadedChunks.ready(level, new AABB(from, to).inflate(.25))) return false;
        return (live == null && occupied(level, feet, null)) || level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty())).getType() != HitResult.Type.MISS;
    }

    @Override public boolean clear(ServerLevel world, BlockPos feet, StoneTreantEntity actor) {
        if (actor.journey != this || !stable(world, feet)) return false;
        var body = AABB.ofSize(root.getBottomCenter().add(0, 1.5, 0), 2, 3, 2);
        return world.noCollision(actor, body) && world.getEntities(actor, body, e -> e.isAlive()
                && !e.isSpectator() && (e instanceof LivingEntity || e.blocksBuilding || e.canBeCollidedWith())).isEmpty();
    }

    private boolean approach(BlockPos scout, StoneTreantEntity mob) {
        return sight(scout.getBottomCenter().add(0, 1.5, 0), mob);
    }

    private boolean sight(Vec3 from, StoneTreantEntity mob) {
        return sight(from, mob, mob);
    }

    private boolean sight(Vec3 from, StoneTreantEntity mob, Entity context) {
        var to = mob.getBoundingBox().getCenter();
        return from.distanceToSqr(to) <= 128 * 128 && NpcLoadedChunks.ready(level, new AABB(from, to).inflate(.25))
                && level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context))
                        .getType() == HitResult.Type.MISS;
    }

    boolean member(ServerPlayer p) {
        return p.level() == level && StoneTreantSpawns.traveler(p)
                && level.getEntity(p.getUUID()) == p && participant.test(p);
    }

    /** Arm the precise actor for one immediate mobAttack. No names, skins, teams or copied UUIDs. */
    public static void allowStrike(StoneTreantEntity mob, RoaActor eris) {
        var site = mob.journey;
        if (site == null || !site.level.getServer().isSameThread() || site.struck || !mob.isAlive()
                || !eris.isEris() || eris.level() != site.level || !eris.isAlive() || eris.inCoach()
                || site.level.getEntity(eris.getUUID()) != eris) return;
        site.striker = eris;
        site.strikeTick = site.level.getGameTime();
    }

    /** Only this scripted swing needs an additional entity occlusion test. A player can
     * still step between the partners after wind-up, before the actual contact frame. */
    private boolean openStrike(RoaActor eris, StoneTreantEntity tree) {
        var from=eris.getEyePosition();
        var target=tree.getBoundingBox();
        var to=target.getCenter();
        if (!sight(from,tree)) return false;
        var edge=target.clip(from,to).orElse(to);
        var span=new AABB(from,edge).inflate(.12);
        for (var obstacle : level.getEntities(eris,span,entity -> entity!=tree && entity.isAlive()
                && !entity.isSpectator() && (entity instanceof LivingEntity || entity.blocksBuilding))) {
            var body=obstacle.getBoundingBox().inflate(.08);
            if (body.contains(from) || body.contains(edge) || body.clip(from,edge).isPresent()) return false;
        }
        return true;
    }

    /** The spell sweep calls this with the exact centre already used by AttackSpellImpact.
     * During that call position() is still the start of the projectile's tick. Never use
     * the caster's eyes as a substitute for either a direct shot or a blocked pulse. */
    public static boolean hurtSplash(StoneTreantEntity tree, DamageSource source, float amount, Vec3 from) {
        var site = tree.journey;
        var direct = source.getDirectEntity();
        if (site == null || !(direct instanceof WaterBolt || direct instanceof FireBallProjectile))
            return tree.hurt(source, amount);
        if (!site.level.getServer().isSameThread() || tree.level() != site.level || direct.level() != site.level
                || site.splash != null || site.taking != null || from == null || !direct.isAddedToLevel()) return false;
        float radius;
        if (direct instanceof WaterBolt water && source.is(DamageTypes.THROWN))
            radius = AttackSpellRules.splashRadius(SpellCatalog.WATER_BOLT, water.formStage());
        else if (direct instanceof FireBallProjectile fire && source.is(DamageTypes.FIREBALL))
            radius = AttackSpellRules.splashRadius(SpellCatalog.FIRE_BALL, fire.formStage());
        else return false;
        if (!(radius > 0 && tree.getBoundingBox().distanceToSqr(from) <= (double)radius * radius)) return false;
        site.splash = new Splash(tree, source, from);
        try {
            return tree.hurt(source, amount);
        } finally {
            site.splash = null;
        }
    }

    private boolean accepts(StoneTreantEntity mob, DamageSource source) {
        if (splash != null && (splash.tree() != mob || splash.source() != source)) return false;
        var direct = source.getDirectEntity();
        var owner = source.getEntity();
        if (owner instanceof ServerPlayer p) {
            if (!member(p) || mob.isAlliedTo(p) || direct == null || direct.level() != level) return false;
            if (direct == p) return sight(p.getEyePosition(), mob);
            if (direct instanceof Projectile projectile)
                return !projectile.isRemoved() && projectile.getOwner() == p
                        && (splash == null ? sight(projectile.position(), mob) : sight(splash.from(), mob, projectile));
            return direct instanceof IcicleFieldEntity ice && ice.owner() == p && !ice.isRemoved()
                    && ice.activeAt(level.getGameTime()) && sight(ice.position().add(0, .6, 0), mob);
        }
        var eris = striker;
        if (struck || eris == null || owner != eris || direct != eris || !source.is(DamageTypes.MOB_ATTACK)
                || level.getGameTime() != strikeTick || !eris.isAlive() || eris.inCoach() || eris.level() != level
                || level.getEntity(eris.getUUID()) != eris || mob.distanceToSqr(eris) > 4 * 4
                || !openStrike(eris, mob) || level.players().stream().noneMatch(this::member)) return false;
        struck = true;
        striker = null;
        return true;
    }

    boolean begin(StoneTreantEntity mob, DamageSource source, float amount) {
        if (!level.getServer().isSameThread() || mob.level() != level || taking != null || !Float.isFinite(amount) || amount <= 0 || !mob.isAlive() || !mob.isAddedToLevel()
                || level.getEntity(mob.getUUID()) != mob || !stable(level, root) || !accepts(mob, source)) return false;
        taking = source;
        return true;
    }

    void end(StoneTreantEntity mob, float before) {
        if (mob.getHealth() < before) hits++;
        taking = null;
    }

    public static int hits(StoneTreantEntity mob) {
        return mob.journey == null ? 0 : mob.journey.hits;
    }

    // The director can still fail to commit CAMP or lose the entire party between death and Post.
    // Hold the original source, not pre-rolled stacks. Only the committed branch calls releaseLoot.
    void hold(DamageSource source) {
        if (source == taking) {
            lethal = source;
            dropsEnabled = level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT);
        }
    }

    @Nullable DamageSource take(StoneTreantEntity mob) {
        if (lethal == null || taking != null || hits == 0 || !mob.isDeadOrDying() || mob.isRemoved()
                || !level.getServer().isSameThread() || level.getEntity(mob.getUUID()) != mob) return null;
        var original = lethal;
        lethal = null;
        return original;
    }

    boolean dropsEnabled() { return dropsEnabled && level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT); }

    /** After CAMP is committed. Leave the corpse in the world to finish its normal death animation. */
    public static boolean releaseLoot(StoneTreantEntity mob) {
        return releaseLoot(mob, ignored -> {});
    }

    /** Observe only this synchronous settlement. Never reroll, insert or collect a stack. */
    public static boolean releaseLoot(StoneTreantEntity mob, Consumer<Wood> onRelease) {
        var site = mob.journey;
        if (site == null || !site.level.getServer().isSameThread() || site.lethal == null || site.delivery != null)
            return false;
        var delivery = new Delivery(mob, site.lethal);
        site.delivery = delivery;
        Wood wood;
        try {
            if (!mob.releaseJourneyLoot()) return false;
            wood = delivery.result(site.level);
        } finally {
            site.delivery = null;
        }
        onRelease.accept(wood);
        return true;
    }

    // The event precedes addFreshEntity. A nonempty list is not proof of an actual drop.
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    private static void observe(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof StoneTreantEntity tree) || tree.journey == null) return;
        var site = tree.journey;
        var delivery = site.delivery;
        if (delivery == null || delivery.tree != tree || delivery.source != event.getSource()
                || !site.level.getServer().isSameThread()) return;
        delivery.event = event;
        delivery.candidates = event.getDrops().stream().filter(item -> item.level() == site.level
                && !item.isAddedToLevel() && !item.isRemoved()).toList();
    }

    private static final class Delivery {
        final StoneTreantEntity tree;
        final DamageSource source;
        @Nullable LivingDropsEvent event;
        List<ItemEntity> candidates = List.of();

        Delivery(StoneTreantEntity tree, DamageSource source) {
            this.tree = tree;
            this.source = source;
        }

        Wood result(ServerLevel level) {
            if (event == null || event.isCanceled()) return Wood.NONE;
            boolean wet = false;
            for (var item : candidates) {
                if (!item.isAddedToLevel() || !item.isAlive() || item.level() != level
                        || level.getEntity(item.getUUID()) != item || item.getItem().isEmpty()
                        || event.getDrops().stream().noneMatch(drop -> drop == item)) continue;
                // If a pack supplies both kinds, the dry stack is already usable.
                if (item.getItem().is(DemonSupplies.get("treant_dry_wood"))) return Wood.DRY;
                if (item.getItem().is(DemonSupplies.get("treant_wet_wood"))) wet = true;
            }
            return wet ? Wood.WET : Wood.NONE;
        }
    }
}
