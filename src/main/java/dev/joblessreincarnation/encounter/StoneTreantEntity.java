package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.terrain.StoneTreantHabitat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/** A stationary seed. One warning owns one victim and one contact, even across lost sight. */
public final class StoneTreantEntity extends Monster implements GeoEntity {
    public enum Motion {
        DORMANT, QUAKE, UNFOLD, STRIKE, RECOVER, HURT, DEATH;
        private static final Motion[] VALUES = values();
        static Motion read(long packed) {
            int id = (int)(packed & 7);
            return id < VALUES.length ? VALUES[id] : DORMANT;
        }
        boolean defensive() { return this == DORMANT || this == QUAKE; }
        boolean attacking() { return this == QUAKE || this == UNFOLD || this == STRIKE; }
    }

    static final int SHAKE_TICKS = 12, OPEN_TICKS = 8, ATTACK_TICKS = 8, CONTACT = 3;
    static final int REST_TICKS = 20, RECOIL_TICKS = 10;
    private static final double WAKE = 6;
    private static final String ROOT = "JrTreantRoot";
    private static final EntityDataAccessor<Long> PHASE =
            SynchedEntityData.defineId(StoneTreantEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Float> AIM =
            SynchedEntityData.defineId(StoneTreantEntity.class, EntityDataSerializers.FLOAT);
    private final AnimatableInstanceCache animations = GeckoLibUtil.createInstanceCache(this);
    private @Nullable BlockPos root;
    private @Nullable ServerPlayer committed;
    private long nextSearch;
    private long lastActiveTick = Long.MIN_VALUE;
    private int displacedTicks;
    private boolean spent = true;
    private boolean warned;
    @Nullable JourneyTreant journey; // Explicitly bound before joining, never restored from NBT.

    public StoneTreantEntity(EntityType<? extends StoneTreantEntity> type, Level level) {
        super(type, level);
        xpReward = 5;
        setCanPickUpLoot(false);
    }

    public static AttributeSupplier.Builder attributes() {
        return Monster.createMonsterAttributes().add(Attributes.MAX_HEALTH, 18).add(Attributes.ATTACK_DAMAGE, 5)
                .add(Attributes.FOLLOW_RANGE, 8).add(Attributes.MOVEMENT_SPEED, 0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1).add(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, 1);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(PHASE, 0L);
        builder.define(AIM, 0F);
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // The client renderer binds one world-clock controller, including for late trackers.
    }
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }

    @Override public boolean shouldBeSaved() { return journey == null && super.shouldBeSaved(); }

    @Override public boolean checkSpawnRules(LevelAccessor level, MobSpawnType reason) {
        if (journey != null) return reason == MobSpawnType.EVENT && level instanceof ServerLevel world
                && journey.clear(world, blockPosition(), this);
        return reason == MobSpawnType.NATURAL && level instanceof ServerLevel world
                && StoneTreantSpawns.admissible(world, blockPosition(), this);
    }
    @Override public int getMaxSpawnClusterSize() { return 1; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isPushedByFluid() { return false; }
    @Override public PushReaction getPistonPushReaction() { return PushReaction.IGNORE; }

    @Override public AABB getBoundingBoxForCulling() {
        // A raised branch can enter the frame well before its trunk.
        return visualPhase() == Motion.DORMANT ? super.getBoundingBoxForCulling()
                : AABB.ofSize(position().add(0, 1.4, 0), 6.6, 3.0, 6.6);
    }

    @Override public void onAddedToLevel() {
        super.onAddedToLevel();
        if (!level().isClientSide && root == null) root = blockPosition().immutable();
    }
    @Override public boolean startRiding(Entity mount, boolean force) { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canChangeDimensions(Level oldLevel, Level newLevel) { return false; }

    static boolean concealed(boolean client, Motion phase) { return client && phase == Motion.DORMANT; }

    /** Only hide Epic Fight's enemy hint. Picking, damage and server-side hostility remain vanilla. */
    @Override public boolean canBeSeenAsEnemy() {
        return !concealed(level().isClientSide, visualPhase()) && super.canBeSeenAsEnemy();
    }

    public Motion visualPhase() { return Motion.read(entityData.get(PHASE)); }
    public long motionStartTick() { return entityData.get(PHASE) >>> 3; }
    public float lockedYaw() { return entityData.get(AIM); }

    @Override public EntityDimensions getDefaultDimensions(Pose pose) {
        return visualPhase().defensive() || visualPhase() == Motion.DEATH ? super.getDefaultDimensions(pose)
                : EntityDimensions.scalable(1.80F, 2.65F).withEyeHeight(1.86F);
    }
    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> field) {
        super.onSyncedDataUpdated(field);
        if (PHASE.equals(field)) refreshDimensions();
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (root != null) tag.putLong(ROOT, root.asLong());
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        root = tag.contains(ROOT, Tag.TAG_LONG) ? BlockPos.of(tag.getLong(ROOT)) : null;
        // A save is not a queue of pending strikes. A restored seed must warn from the beginning.
        committed = null;
        spent = true;
        warned = false;
        displacedTicks = 0;
        lastActiveTick = Long.MIN_VALUE;
        if (getTarget() != null) setTarget(null);
        nextSearch = level().getGameTime() + 20;
        entityData.set(PHASE, 0L);
        entityData.set(AIM, getYRot());
    }

    private void phase(Motion stage, long now) {
        if (visualPhase() == Motion.DORMANT && (stage == Motion.HURT || stage == Motion.DEATH))
            entityData.set(AIM, getYRot());
        entityData.set(PHASE, (now << 3) | stage.ordinal());
        if (!stage.attacking()) {
            committed = null;
            spent = true;
            if (getTarget() != null) setTarget(null);
        }
        if (stage == Motion.DORMANT) nextSearch = now + 16;
    }

    private void face(float yaw) {
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
    }

    private boolean present(ServerPlayer target, double range) {
        return target.level() == level() && (journey == null ? StoneTreantSpawns.traveler(target) : journey.member(target))
                && !isAlliedTo(target) && !hasEffect(MobEffects.BLINDNESS)
                && distanceToSqr(target) <= range * range
                && NpcLoadedChunks.ready((ServerLevel)level(), getBoundingBox().minmax(target.getBoundingBox()))
                && hasLineOfSight(target);
    }

    private void start(ServerLevel world, ServerPlayer target, long now) {
        float yaw = (float)Math.toDegrees(Math.atan2(getX() - target.getX(), target.getZ() - getZ()));
        if (!swingSpace(world, position(), yaw)) return;
        setTarget(target);
        if (getTarget() != target) { setTarget(null); return; }
        committed = target;
        spent = false;
        warned = true;
        entityData.set(AIM, yaw);
        face(yaw);
        phase(Motion.QUAKE, now);
        playSound(StoneTreantSpawns.SHAKE.get(), .88F, 1F);
        var dust = new BlockParticleOption(ParticleTypes.BLOCK, world.getBlockState(blockPosition().below()));
        for (int n = 0; n < 10; n++) {
            double angle = n * (Math.PI / 5);
            world.sendParticles(dust, getX() + .72 * Math.cos(angle), getY() + .09, getZ() + .72 * Math.sin(angle),
                    2, .055, .065, .055, .035);
        }
    }

    /** R1 at T23. The tip spans about 0.42 on each side of the locked heading.
     * The wider arc swept while lifting is for obstruction only. */
    static boolean inFan(Vec3 feet, float yaw, AABB target) {
        if (target.maxY < feet.y + .04 || target.minY > feet.y + .92) return false;
        var forward = Vec3.directionFromRotation(0, yaw);
        var middle = target.getCenter().subtract(feet);
        double halfX = target.getXsize() / 2, halfZ = target.getZsize() / 2;
        double extent = Math.abs(forward.x) * halfX + Math.abs(forward.z) * halfZ;
        double along = middle.dot(forward);
        if (along <= 0 || along - extent > 3.04) return false;
        double side = Math.abs(middle.x * forward.z - middle.z * forward.x);
        double margin = Math.abs(forward.z) * halfX + Math.abs(forward.x) * halfZ;
        double width = .27 + .14 * Math.clamp(along - 2.0, 0, 1);
        return side - margin <= width && target.distanceToSqr(feet) <= 3.12 * 3.12;
    }

    /** Approximate the rising and falling branch by three short oriented boxes. Test actual
     * block collision shapes (not the victim) so a nearby wall can stop the outside of the tip.
     * The support at the foot plane must not block a level strike. */
    private record Sweep(double near, double far, double left, double right, double low, double high) {
        boolean overlaps(Vec3 feet, Vec3 ahead, AABB box) {
            if (box.maxY <= feet.y + low || box.minY >= feet.y + high) return false;
            double f = (near + far) * .5, r = (right - left) * .5;
            double dx = box.getCenter().x - feet.x - f * ahead.x + r * ahead.z;
            double dz = box.getCenter().z - feet.z - f * ahead.z - r * ahead.x;
            double w = box.getXsize() * .5, d = box.getZsize() * .5;
            double a = (far - near) * .5, b = (right + left) * .5;
            double x = Math.abs(ahead.x), z = Math.abs(ahead.z);
            return Math.abs(dx) < w + a * x + b * z && Math.abs(dz) < d + a * z + b * x
                    && Math.abs(dx * ahead.x + dz * ahead.z) < a + w * x + d * z
                    && Math.abs(dz * ahead.x - dx * ahead.z) < b + w * z + d * x;
        }
    }

    private static final Sweep[] BRANCH = {
            new Sweep(.9, 1.75, .28, .90, .58, 2.62),
            new Sweep(1.75, 2.50, .33, .82, .18, 2.56),
            new Sweep(2.50, 3.21, .43, .63, .001, 2.17)
    };

    private boolean swingSpace(ServerLevel world) {
        return swingSpace(world, position(), lockedYaw());
    }

    /** Candidate and locked headings both use the same block shapes, including slabs and fences. */
    public static boolean swingSpace(BlockGetter world, Vec3 feet, float yaw) {
        var ahead = Vec3.directionFromRotation(0, yaw);
        var path = new AABB(feet, feet.add(ahead.scale(3.21)).add(0, 2.62, 0)).inflate(.91, 0, .91);
        if (world instanceof ServerLevel live && !NpcLoadedChunks.ready(live, path)) return false;
        for (var at : BlockPos.betweenClosed(BlockPos.containing(path.minX, path.minY - 1, path.minZ),
                BlockPos.containing(path.maxX, path.maxY, path.maxZ))) {
            var state = world.getBlockState(at);
            if (state.isAir()) continue;
            var shape = state.getCollisionShape(world, at);
            if (shape.isEmpty()) continue;
            for (var local : shape.toAabbs()) {
                var box = local.move(at);
                if (box.maxY <= feet.y) continue;
                for (var part : BRANCH) if (part.overlaps(feet, ahead, box)) return false;
            }
        }
        return true;
    }

    boolean clearStrike(ServerLevel world, ServerPlayer victim) {
        if (victim.level() != world || level() != world) return false;
        var feet = position();
        var target = victim.getBoundingBox();
        if (!inFan(feet, lockedYaw(), target) || !swingSpace(world)) return false;
        var forward = Vec3.directionFromRotation(0, lockedYaw());
        var palm = feet.add(forward.scale(3)).add(0, .40, 0);
        var from = feet.add(0, 1.12, 0);
        var to = new Vec3(Math.clamp(palm.x, target.minX, target.maxX), Math.clamp(palm.y, target.minY, target.maxY),
                Math.clamp(palm.z, target.minZ, target.maxZ));
        return NpcLoadedChunks.ready(world, new AABB(from, to).inflate(.25))
                && world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this))
                        .getType() == HitResult.Type.MISS;
    }

    /** The physical site owns its terrain checks. The combat clock owns the warning and the hit. */
    interface Site {
        boolean clear(ServerLevel world, BlockPos feet, StoneTreantEntity actor);
        boolean stable(ServerLevel world, BlockPos feet);
    }
    private static final Site WASH = new Site() {
        @Override public boolean clear(ServerLevel world, BlockPos feet, StoneTreantEntity actor) {
            return StoneTreantHabitat.canUnfold(world, feet, actor);
        }
        @Override public boolean stable(ServerLevel world, BlockPos feet) {
            return StoneTreantHabitat.permits(world, feet);
        }
    };

    private Site site() { return journey == null ? WASH : journey; }

    @Override protected void customServerAiStep() {
        advance(level().getGameTime(), site());
    }

    void advance(long now, Site site) {
        if (!(level() instanceof ServerLevel world) || !isAlive()) return;
        if (root == null) root = blockPosition().immutable();
        var stage = visualPhase();
        if (stage == Motion.DEATH) return;
        long previous = lastActiveTick;
        if (previous == now) return;
        lastActiveTick = now;
        if (!rooted()) {
            if (stage != Motion.DORMANT) phase(Motion.DORMANT, now);
            handleDisplacement(world, now, site);
            return;
        }
        displacedTicks = 0;
        boolean missedTick = previous != Long.MIN_VALUE && (now < previous || now - previous > 1);
        if (stage != Motion.DORMANT && (missedTick || world.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL)) {
            // Tick suppression or reactivation must never skip a visible warning.
            phase(Motion.DORMANT, now);
            return;
        }
        if (stage == Motion.DORMANT) {
            if (now < nextSearch) return;
            nextSearch = now + 5;
            if (world.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
            var closest = closestTraveler(world);
            if (closest == null) {
                warned = false;
            } else if ((!warned || distanceToSqr(closest) <= 3.5 * 3.5)
                    && site.clear(world, root, this)) {
                start(world, closest, now);
            }
            return;
        }
        face(lockedYaw());
        long age = now - motionStartTick();
        if (age < 0 || age >= 60) { phase(Motion.DORMANT, now); return; }
        if (stage == Motion.RECOVER || stage == Motion.HURT) {
            if (age >= (stage == Motion.HURT ? RECOIL_TICKS : REST_TICKS)) phase(Motion.DORMANT, now);
            return;
        }
        if (!spent && (committed == null || committed != getTarget() || !present(committed, 8))) {
            phase(stage == Motion.QUAKE ? Motion.DORMANT : Motion.RECOVER, now);
            return;
        }
        if (stage == Motion.QUAKE && age >= SHAKE_TICKS) {
            if (!site.clear(world, root, this) || !swingSpace(world)) { phase(Motion.DORMANT, now); return; }
            phase(Motion.UNFOLD, now);
            playSound(StoneTreantSpawns.UNFOLD.get(), .94F, 1F);
        } else if (stage == Motion.UNFOLD && age >= OPEN_TICKS) {
            if (!site.stable(world, root) || !world.noCollision(this, getBoundingBox()) || !swingSpace(world)) {
                phase(Motion.DORMANT, now);
                return;
            }
            phase(Motion.STRIKE, now);
        } else if (stage == Motion.STRIKE) {
            if (!spent && age >= CONTACT) {
                spent = true;
                var target = committed;
                committed = null;
                // Missing a whole window through unload or inactive chunks cannot replay the hit later.
                if (age == CONTACT && target != null && site.stable(world, root)
                        && clearStrike(world, target)) super.doHurtTarget(target);
            }
            if (age >= ATTACK_TICKS) phase(Motion.RECOVER, now);
        }
    }

    private @Nullable ServerPlayer closestTraveler(ServerLevel world) {
        ServerPlayer closest = null;
        double distance = WAKE * WAKE;
        for (var player : world.players()) {
            double d = distanceToSqr(player);
            if (d <= distance && present(player, WAKE)) { distance = d; closest = player; }
        }
        return closest;
    }

    // A forced move ends the attack. Nudge only along a short, level, unobstructed path back to
    // the original root. Never search for a new home, load a chunk, tunnel, or award a second drop.
    private void handleDisplacement(ServerLevel world, long now, Site site) {
        if (++displacedTicks >= 100) {
            if (!isPersistenceRequired() && !requiresCustomPersistence()) {
                discard();
                return;
            }
            displacedTicks = 0;
        }
        if (root == null || displacedTicks < 10 || displacedTicks % 5 != 0 || !onGround() || isPassenger()
                || isInWaterOrBubble() || isInLava()) return;
        var home = root.getBottomCenter();
        if (Math.abs(home.y - getY()) > .01 || home.distanceToSqr(position()) > 4) return;
        var move = home.subtract(position());
        var path = getBoundingBox().expandTowards(move);
        if (!NpcLoadedChunks.ready(world, path) || !site.clear(world, root, this)
                || !world.noCollision(this, path)
                || !world.getEntities(this, path, e -> !e.isSpectator() && e.isAlive()
                        && (e.blocksBuilding || e instanceof net.minecraft.world.entity.LivingEntity)).isEmpty()) return;
        setDeltaMovement(Vec3.ZERO);
        setPos(home);
        nextSearch = now + 20;
        warned = false;
        displacedTicks = 0;
    }

    private boolean rooted() {
        return root != null && position().distanceToSqr(root.getBottomCenter()) < .01 && onGround()
                && !isInWaterOrBubble() && !isInLava() && !isPassenger();
    }

    @Override public void aiStep() {
        super.aiStep();
        if (visualPhase() != Motion.DORMANT) face(lockedYaw());
    }

    @Override public void setTarget(@Nullable net.minecraft.world.entity.LivingEntity target) {
        if (journey != null && target != null && (!(target instanceof ServerPlayer p) || !journey.member(p))) return;
        super.setTarget(target);
        if (committed != null && committed != getTarget()) committed = null;
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        float health = getHealth(), shields = getAbsorptionAmount();
        boolean accepted;
        if (journey == null) accepted = super.hurt(source, amount);
        else {
            if (!rooted() || !journey.begin(this, source, amount)) return false;
            try { accepted = super.hurt(source, amount); }
            finally { journey.end(this, health); }
        }
        if (accepted && level() instanceof ServerLevel world && isAlive()
                && (getHealth() < health || getAbsorptionAmount() < shields)) {
            long now = world.getGameTime();
            if (!rooted() || visualPhase().defensive() && !site().clear(world, root, this)) {
                phase(Motion.DORMANT, now);
            } else phase(Motion.HURT, now);
        }
        return accepted;
    }

    @Override public boolean removeWhenFarAway(double distance) {
        return distance > 96 * 96 && super.removeWhenFarAway(distance);
    }

    @Override protected void dropAllDeathLoot(ServerLevel world, DamageSource source) {
        if (journey == null) super.dropAllDeathLoot(world, source);
        else journey.hold(source);
    }

    boolean releaseJourneyLoot() {
        if (journey == null || !dead || !(level() instanceof ServerLevel world)) return false;
        var source = journey.take(this);
        if (source == null) return false;
        if (journey.dropsEnabled()) super.dropAllDeathLoot(world, source);
        return true;
    }

    @Override public void die(DamageSource source) {
        super.die(source);
        if (level() instanceof ServerLevel server && dead) {
            phase(Motion.DEATH, server.getGameTime());
            if (journey == null && getSpawnType() == MobSpawnType.NATURAL)
                WildSpawnRules.lost(server,WildSpawnRules.Species.TREANT,root == null ? blockPosition() : root);
        }
    }

    @Override protected SoundEvent getHurtSound(DamageSource source) { return StoneTreantSpawns.HURT.get(); }
    @Override protected SoundEvent getDeathSound() { return StoneTreantSpawns.DEATH.get(); }
}
