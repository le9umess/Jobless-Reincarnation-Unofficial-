package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.CarabidHabitat;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/** A passive, ground-bound resident of one shallow fossil shelf. */
public final class SpiralCarabidEntity extends PathfinderMob implements GeoEntity {
    public enum Motion { IDLE, SCURRY, MOLT, HURT, DEATH }
    private static final Motion[] MOTIONS = Motion.values();
    private static final EntityDataAccessor<Long> PHASE =
            SynchedEntityData.defineId(SpiralCarabidEntity.class, EntityDataSerializers.LONG);
    private static final String DATA = "JrCarabid";
    private static final double SPEED = .75 / 20;
    private final AnimatableInstanceCache animations = GeckoLibUtil.createInstanceCache(this);
    private final CarabidCycle cycle = new CarabidCycle(CarabidCycle.INTERVAL);
    private final Map<UUID, Vec3> footsteps = new HashMap<>();
    private final Natural natural = new Natural();
    private BlockPos home;
    private UUID world, identity;
    private int slot;
    private Vec3 destination;
    private Vec3 threat;
    private int lastLight = -1;

    public SpiralCarabidEntity(EntityType<? extends SpiralCarabidEntity> type, Level level) {
        super(type, level);
        xpReward = 0;
        setCanPickUpLoot(false);
    }

    public static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MAX_HEALTH, 4).add(Attributes.MOVEMENT_SPEED, .075)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1).add(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, 1);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(PHASE, 0L);
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }
    public Motion visualPhase() {
        int id = (int)(entityData.get(PHASE) & 7);
        return id < MOTIONS.length ? MOTIONS[id] : Motion.IDLE;
    }
    public long motionStartTick() { return entityData.get(PHASE) >>> 3; }

    private void publish() {
        entityData.set(PHASE, (cycle.start() << 3) | cycle.motion().ordinal());
        if (cycle.motion() != Motion.SCURRY) destination = null;
    }

    void bind(UUID world, BlockPos home, int slot) {
        this.world = world;
        this.home = home.immutable();
        this.slot = slot;
        identity = SpiralCarabidSpawns.id(world, home, slot);
        setPersistenceRequired();
        // Stagger the first two handovers inside the 2–5 minute interval.
        cycle.restore(2400 + slot * 1800 + random.nextInt(1800) - CarabidCycle.SHED);
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home == null) return;
        var data = new CompoundTag();
        data.putUUID("world", world);
        data.putLong("home", home.asLong());
        data.putInt("slot", slot);
        data.putInt("remaining", cycle.remaining());
        tag.put(DATA, data);
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        var data = tag.getCompound(DATA);
        home = null;
        world = identity = null;
        if (data.hasUUID("world") && data.contains("home", Tag.TAG_LONG) && data.contains("slot", Tag.TAG_INT)
                && (data.getInt("slot") == 0 || data.getInt("slot") == 1)) {
            home = BlockPos.of(data.getLong("home"));
            world = data.getUUID("world");
            slot = data.getInt("slot");
            identity = SpiralCarabidSpawns.id(world, home, slot);
        }
        cycle.restore(data.contains("remaining", Tag.TAG_INT) ? data.getInt("remaining") : 0);
        if (getHealth() <= 0) cycle.die(level().getGameTime());
        lastLight = -1;
        threat = null;
        footsteps.clear();
        publish();
    }

    private boolean resident(ServerLevel level) {
        return home != null && CarabidHabitat.admitted(level) != null
                && DemonWorlds.identity(level).filter(world::equals).isPresent()
                && getUUID().equals(identity);
    }

    @Override public boolean checkSpawnRules(LevelAccessor level, MobSpawnType reason) {
        return reason == MobSpawnType.NATURAL && level instanceof ServerLevel server && resident(server);
    }

    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean startRiding(Entity mount, boolean force) { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canChangeDimensions(Level oldLevel, Level newLevel) { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isPushedByFluid(net.neoforged.neoforge.fluids.FluidType type) { return false; }
    @Override public PushReaction getPistonPushReaction() { return PushReaction.IGNORE; }
    @Override public boolean canAttackType(EntityType<?> type) { return false; }
    @Override public boolean doHurtTarget(Entity target) { return false; }
    @Override public void setTarget(@Nullable LivingEntity target) { super.setTarget(null); }
    @Override protected boolean shouldDropLoot() { return false; }
    @Override public boolean shouldDropExperience() { return false; }

    @Override public boolean hurt(DamageSource source, float amount) {
        float hp = getHealth(), shield = getAbsorptionAmount();
        boolean accepted = super.hurt(source, amount);
        if (accepted && isAlive() && !level().isClientSide && (getHealth() < hp || getAbsorptionAmount() < shield)) {
            cycle.hurt(level().getGameTime());
            publish();
        }
        return accepted;
    }

    @Override public void die(DamageSource source) {
        super.die(source);
        if (dead && level() instanceof ServerLevel server) {
            if (home != null && resident(server)) SpiralCarabidSpawns.died(server,home);
            cycle.die(level().getGameTime());
            publish();
        }
    }

    static boolean hurried(boolean crouching, boolean sprinting, double speedSquared) {
        return !crouching && speedSquared > (sprinting ? .0025 : .0225);
    }

    static boolean bright(int old, int current) {
        return current >= 10 || old >= 0 && current >= 6 && current - old >= 4;
    }

    private boolean alarm(ServerLevel level) {
        int light = level.getBrightness(LightLayer.BLOCK, blockPosition());
        boolean startled = bright(lastLight, light);
        lastLight = light;
        threat = null;
        double nearest = 16;
        for (var player : level.players()) {
            UUID id = player.getUUID();
            double distance = distanceToSqr(player);
            if (!player.isAlive() || player.isFakePlayer() || player.isSpectator() || distance > 16) {
                footsteps.remove(id);
                continue;
            }
            var last = footsteps.put(id, player.position());
            if (last != null && distance <= nearest && hurried(player.isShiftKeyDown(), player.isSprinting(),
                    last.subtract(player.position()).horizontalDistanceSqr())) {
                threat = player.position();
                nearest = distance;
            }
        }
        if (!footsteps.isEmpty() && tickCount % 40 == 0)
            footsteps.keySet().removeIf(id -> level.getPlayerByUUID(id) == null);
        return startled || threat != null;
    }

    @Override protected void customServerAiStep() {
        if (!(level() instanceof ServerLevel level)) return;
        boolean active = isAlive() && resident(level) && onGround() && !isPassenger() && !isInWaterOrBubble()
                && SpiralCarabidSpawns.hot(level, blockPosition(), 0) && nearHome(position());
        advance(level.getGameTime(), active, active && alarm(level), natural);
        if (active && tickCount % 20 == 0) dev.joblessreincarnation.diary.WildNotes.observe(this,null);
    }

    void advance(long now, boolean active, boolean alarm, CarabidCycle.Site site) {
        cycle.tick(now, active, alarm, site);
        publish();
    }

    private boolean nearHome(Vec3 at) {
        return home != null && Math.abs(at.y - home.getY()) < .02
                && home.getBottomCenter().distanceToSqr(at) <= 7 * 7;
    }

    static boolean clear(ServerLevel level, Vec3 feet, @Nullable Entity except) {
        return clear(level, feet, except, .41, 1.0);
    }

    private static boolean clear(ServerLevel level, Vec3 at, @Nullable Entity except, double half, double height) {
        AABB body = new AABB(at.x-half, at.y, at.z-half, at.x+half, at.y+height, at.z+half);
        if (!NpcLoadedChunks.ready(level, body)) return false;
        var pos = new BlockPos.MutableBlockPos();
        for (int x = (int)Math.floor(body.minX); x <= (int)Math.floor(body.maxX); x++) {
            for (int z = (int)Math.floor(body.minZ); z <= (int)Math.floor(body.maxZ); z++) {
                pos.set(x, (int)Math.floor(at.y) - 1, z);
                var floor = level.getBlockState(pos);
                if (!floor.is(DemonBlocks.get("ochre_shale")) && !floor.is(DemonBlocks.get("gravel_wash_stone"))
                        && !floor.is(DemonBlocks.get("chalkstone")) && !floor.is(DemonBlocks.get("sunbaked_earth"))) return false;
                if (!floor.getFluidState().isEmpty() || !floor.isFaceSturdy(level, pos, Direction.UP)
                        || !level.getBlockState(pos.move(Direction.UP)).isAir()) return false;
            }
        }
        return level.noCollision(except, body) && !level.containsAnyLiquid(body)
                && level.getEntities(except, body, e -> !e.isSpectator() && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }

    private final class Natural implements CarabidCycle.Site {
        private ServerLevel level() { return (ServerLevel) SpiralCarabidEntity.this.level(); }

        @Override public boolean leave() {
            var level = level();
            Vec3 from = position();
            double score = -Double.MAX_VALUE;
            int startLight = level.getBrightness(LightLayer.BLOCK, blockPosition());
            destination = null;
            for (var way : Direction.Plane.HORIZONTAL) {
                for (int n = 1; n <= 3; n++) {
                    var next = from.relative(way, n);
                    var at = BlockPos.containing(next);
                    if (!nearHome(next) || !SpiralCarabidSpawns.hot(level, at, 1)
                            || !CarabidHabitat.safeReturnGap(level, at)
                            || !clear(level, next, SpiralCarabidEntity.this)) break;
                    int light = level.getBrightness(LightLayer.BLOCK, at);
                    if (light > startLight || level.getBrightness(LightLayer.SKY, at) == 15) break;
                    if (n == 1) continue;
                    double away = threat == null ? 0 : next.distanceToSqr(threat) - from.distanceToSqr(threat);
                    if (threat != null && away <= 0) continue;
                    if (startLight >= 10 && light >= startLight) continue;
                    double merit = away + n - light * 6;
                    if (merit > score) {
                        score = merit;
                        destination = next;
                    }
                }
            }
            if (destination == null) return false;
            float yaw = (float)Math.toDegrees(Math.atan2(from.x - destination.x, destination.z - from.z));
            setYRot(yaw);
            setYHeadRot(yaw);
            setYBodyRot(yaw);
            return true;
        }

        @Override public boolean step() {
            if (destination == null) return false;
            var delta = destination.subtract(position());
            double d = delta.horizontalDistance();
            if (d < 1E-4) return false;
            var next = position().add(delta.scale(Math.min(1, SPEED/d)));
            var level = level();
            var at = BlockPos.containing(next);
            if (!nearHome(next) || !SpiralCarabidSpawns.hot(level, at, 1)
                    || !CarabidHabitat.safeReturnGap(level, at) || !clear(level, next, SpiralCarabidEntity.this)
                    || level.getBrightness(LightLayer.SKY, at) == 15
                    || level.getBrightness(LightLayer.BLOCK, at) > level.getBrightness(LightLayer.BLOCK, blockPosition()))
                return false;
            var before = position();
            move(MoverType.SELF, next.subtract(before));
            return before.distanceToSqr(position()) > 1E-8 && d > SPEED;
        }

        @Override public boolean canShed() {
            return isAlive() && nearHome(position()) && resident(level())
                    && level().getBrightness(LightLayer.SKY, blockPosition()) < 15
                    && CarabidHabitat.safeReturnGap(level(), blockPosition())
                    && clear(level(), position(), SpiralCarabidEntity.this)
                    && shellSpace(level(), rear(), SpiralCarabidEntity.this);
        }

        @Override public boolean shed() {
            var landing = rear();
            return home != null && SpiralCarabidSpawns.intact(level(),home)
                    && CarabidHabitat.safeReturnGap(level(),BlockPos.containing(landing))
                    && deposit(level(),landing,SpiralCarabidEntity.this);
        }
    }

    Vec3 rear() {
        return position().add(Vec3.directionFromRotation(0, getYRot()).scale(-.44));
    }

    static boolean shellSpace(ServerLevel level, Vec3 landing, @Nullable Entity actor) {
        var at = BlockPos.containing(landing);
        return SpiralCarabidSpawns.hot(level, at, 6) && clear(level, landing, actor, .125, .25)
                && level.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(landing, 12.01, 12.01, 12.01),
                        e -> e.isAlive() && e.getItem().is(DemonSupplies.get("beetle_molt"))
                                && e.distanceToSqr(landing) <= 36).isEmpty();
    }

    static boolean deposit(ServerLevel level, Vec3 landing, @Nullable Entity actor) {
        // A second resident can also reach T24 this tick; the first item is already in the level index.
        if (!shellSpace(level, landing, actor)) return false;
        var shell = new ItemEntity(level, landing.x, landing.y, landing.z,
                new ItemStack(DemonSupplies.get("beetle_molt")), 0, 0, 0);
        shell.setDefaultPickUpDelay();
        shell.setUnlimitedLifetime();
        return level.addFreshEntity(shell) && shell.isAlive();
    }
}
