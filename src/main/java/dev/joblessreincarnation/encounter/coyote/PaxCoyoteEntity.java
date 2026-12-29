package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/** Wild packs have a persisted roster. Den guards exist only during their original live bout. */
public final class PaxCoyoteEntity extends Monster implements GeoEntity {
    public enum Motion { IDLE, WALK, RUN, WARN_HIGH, HIGH, WARN_LOW, LOW, HOWL, HURT, DEATH }
    private static final Motion[] MOTIONS = Motion.values();
    private static final EntityDataAccessor<Long> PHASE =
            SynchedEntityData.defineId(PaxCoyoteEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Float> AIM =
            SynchedEntityData.defineId(PaxCoyoteEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> ALPHA =
            SynchedEntityData.defineId(PaxCoyoteEntity.class, EntityDataSerializers.BOOLEAN);
    private static final String KEY = "JrPaxPack";
    private final AnimatableInstanceCache animations = GeckoLibUtil.createInstanceCache(this);
    boolean companion, natural;
    private @Nullable UUID pack;
    private int slot = -1;
    private @Nullable BlockPos originalPad;
    private boolean warnedStorage;
    private boolean founder;
    private long flinchUntil, wanderUntil;
    private Vec3 wander;
    boolean retreating;

    Vec3 idleGoal(Vec3 pad, long now) {
        if (wander == null || now >= wanderUntil || wanderUntil - now > 180) {
            double angle = getRandom().nextDouble()*Math.PI*2;
            double range = 1.5 + getRandom().nextDouble()*3.5;
            wander = pad.add(range*Math.sin(angle),0,range*Math.cos(angle));
            wanderUntil = now + 140 + getRandom().nextInt(41);
        }
        return wander;
    }
    private @Nullable CoyoteGroups.Group active;
    private @Nullable DenBout watch;

    @Nullable DenBout watch() { return watch; }

    void sizeGuard(boolean lead) {
        getAttribute(Attributes.SCALE).setBaseValue(lead ? 1.10 : 1);
        refreshDimensions();
        alpha(lead);
    }

    void guard(DenBout bout, CoyoteGroups.Group group, int rank) {
        if (pack != null || watch != null || !group.alive(rank,getUUID()))
            throw new IllegalStateException("Guard is already bound or missing from roster");
        watch = bout;
        active = group;
        slot = rank;
        originalPad = blockPosition().immutable();
        pack = group.members().getFirst();
        setPersistenceRequired();
        setCanPickUpLoot(false);
        xpReward=0;
    }

    @Override public boolean shouldBeSaved() { return watch == null && super.shouldBeSaved(); }
    @Override public boolean saveAsPassenger(CompoundTag tag) { return watch == null && super.saveAsPassenger(tag); }

    public PaxCoyoteEntity(EntityType<? extends PaxCoyoteEntity> type, Level level) {
        super(type,level);
        xpReward = 5;
        setCanPickUpLoot(false);
    }

    public static AttributeSupplier.Builder attributes() {
        return Monster.createMonsterAttributes().add(Attributes.MAX_HEALTH,16).add(Attributes.ATTACK_DAMAGE,4)
                .add(Attributes.FOLLOW_RANGE,18).add(Attributes.MOVEMENT_SPEED,.205).add(Attributes.STEP_HEIGHT,1);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(PHASE,0L);
        builder.define(AIM,0F);
        builder.define(ALPHA,false);
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }
    public boolean isAlpha() { return entityData.get(ALPHA); }
    public float lockedYaw() { return entityData.get(AIM); }
    public long motionStartTick() { return entityData.get(PHASE) >>> 4; }
    public Motion visualPhase() {
        int key = (int)(entityData.get(PHASE) & 15);
        return key < MOTIONS.length ? MOTIONS[key] : Motion.IDLE;
    }
    void alpha(boolean value) { entityData.set(ALPHA,value); }
    void motion(Motion m) {
        if (visualPhase() != m) entityData.set(PHASE,(level().getGameTime() << 4) | m.ordinal());
    }
    void aim(float yaw) {
        entityData.set(AIM,yaw);
        face(yaw);
    }
    void face(float yaw) { setYRot(yaw); setYHeadRot(yaw); setYBodyRot(yaw); }
    boolean hurtPose(long now) { return now < flinchUntil; }

    @Override public AABB getBoundingBoxForCulling() { return super.getBoundingBoxForCulling().inflate(1.55,.58,1.55); }
    @Override public float getPickRadius() { return .30F * getScale(); }
    @Override public int getMaxSpawnClusterSize() { return 1; }
    @Override public boolean startRiding(Entity mount, boolean force) { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canChangeDimensions(Level oldLevel, Level newLevel) { return false; }
    @Override public boolean checkSpawnRules(LevelAccessor level, MobSpawnType type) {
        return type == MobSpawnType.NATURAL && level instanceof ServerLevel server
                && CoyoteSpawns.admissible(server,blockPosition(),this);
    }

    @Override public @Nullable SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
                                                             MobSpawnType reason, @Nullable SpawnGroupData previous) {
        var result = super.finalizeSpawn(level,difficulty,reason,previous);
        natural = reason == MobSpawnType.NATURAL && pack == null;
        if (natural && !companion) {
            founder = true;
            getAttribute(Attributes.SCALE).setBaseValue(1.10);
            refreshDimensions();
        }
        return result;
    }

    void bind(UUID pack, int slot) {
        if (this.pack != null || slot < 0 || slot >= 4 || (slot == 0) != getUUID().equals(pack))
            throw new IllegalArgumentException("Invalid member binding");
        this.pack = pack;
        this.slot = slot;
        originalPad = blockPosition().immutable();
        alpha(slot == 0);
    }

    Vec3 den(BlockPos home) {
        // The formation may extend either east or west and either north or south.
        if (originalPad != null && (watch != null || originalPad.distSqr(home) <= 19 && originalPad.getY() == home.getY()))
            return originalPad.getBottomCenter();
        return home.getBottomCenter();
    }

    boolean matches(CoyoteGroups.Group group, int rank) {
        return slot == rank && group.members().getFirst().equals(pack) && group.alive(rank,getUUID());
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (pack != null && watch == null) {
            var self = new CompoundTag();
            self.putUUID("key",pack);
            self.putInt("rank",slot);
            if (originalPad != null) self.putLong("pad", originalPad.asLong());
            tag.put(KEY,self);
        }
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        active = null;
        natural = false; companion = false; founder = false;
        slot = -1; pack = null; originalPad = null; warnedStorage = false;
        flinchUntil = 0;
        var row = tag.getCompound(KEY);
        if (row.hasUUID("key") && row.contains("rank",Tag.TAG_INT)) {
            int rank = row.getInt("rank");
            UUID group = row.getUUID("key");
            if (rank >= 0 && rank < 4 && (rank == 0) == getUUID().equals(group)) {
                pack = group; slot = rank; founder = rank == 0;
                if (row.contains("pad",Tag.TAG_LONG)) originalPad = BlockPos.of(row.getLong("pad"));
            }
        }
        alpha(founder);
        entityData.set(PHASE,0L);
        entityData.set(AIM,getYRot());
        if (getTarget() != null) setTarget(null);
    }

    private @Nullable CoyoteGroups.Group lookup(ServerLevel world) {
        if (pack == null) return null;
        if (watch != null)
            return watch.live(this) && world.getEntity(getUUID()) == this ? watch.group() : null;
        var storage = CoyoteGroups.of(world);
        var id = DemonWorlds.identity(world).orElse(null);
        var group = storage == null ? null : storage.find(id,pack);
        return group != null && matches(group,slot) && world.getEntity(getUUID()) == this ? group : null;
    }

    @Override public void tick() {
        if (level() instanceof ServerLevel world && isAlive()) {
            if (pack == null && getSpawnType() != MobSpawnType.COMMAND) {
                // A cancelled finalize event can still be followed by an add. An unbound actor
                // has no authority to hunt, be promoted or roll a material or experience.
                if (companion || !natural || !CoyoteSpawns.form(world,this)) { discard(); return; }
                natural = false;
            }
            if (pack != null) {
                active = lookup(world);
                if (world.getDifficulty() == Difficulty.PEACEFUL) { discard(); return; }
                if (active == null) {
                    if (watch != null) { discard(); return; }
                    var data = CoyoteGroups.of(world);
                    var id = DemonWorlds.identity(world).orElse(null);
                    if (data != null && data.authoritative(id)) { discard(); return; }
                    if (!warnedStorage) {
                        dev.joblessreincarnation.JoblessReincarnation.LOGGER.warn(
                                "Suspended coyote {} while pack {} has no readable roster",getUUID(),pack);
                        warnedStorage = true;
                    }
                    setTarget(null);
                    motion(Motion.IDLE);
                } else alpha(active.brain().leader() == slot);
            }
        }
        super.tick();
    }

    @Override protected void customServerAiStep() {
        if (active != null && level() instanceof ServerLevel world) {
            active.hunt().advance(world,active,world.getGameTime());
            if (tickCount % 20 == 0)
                dev.joblessreincarnation.diary.WildNotes.observe(this,active.hunt().pursuing());
        }
    }

    @Override public void aiStep() {
        super.aiStep();
        switch (visualPhase()) {
            case WARN_HIGH, HIGH, WARN_LOW, LOW -> face(lockedYaw());
            default -> {}
        }
    }

    /** Validate the whole swept footprint, including the first step over a protected or cold edge. */
    @Override public void move(MoverType type, Vec3 delta) {
        if (active != null && level() instanceof ServerLevel world && delta.horizontalDistanceSqr() > 1E-8) {
            // While walking the engine still requests a small downward move into the floor.
            // The horizontal policy must inspect feet, not the support block beneath the animal.
            var area = getBoundingBox().expandTowards(delta.x,0,delta.z);
            if (delta.horizontalDistanceSqr() > 16 || !NpcLoadedChunks.ready(world,area)
                    || retreating && delta.dot(den(active.home()).subtract(position()).multiply(1,0,1)) <= 0
                    || !active.hunt().permitted(world,active.home(),area,retreating)) {
                var v = getDeltaMovement();
                if (!retreating || v.dot(den(active.home()).subtract(position()).multiply(1,0,1)) <= 0)
                    setDeltaMovement(0,v.y,0);
                if (delta.y == 0) return;
                delta = new Vec3(0,delta.y,0);
            }
        }
        super.move(type,delta);
    }

    @Override public boolean doHurtTarget(Entity target) { return false; }
    boolean bite(ServerPlayer victim) {
        if (active == null || !isAlive() || !(level() instanceof ServerLevel world)
                || lookup(world) != active || !active.hunt().safe(world,blockPosition())
                || !active.hunt().canBite(world,this,victim)) return false;
        return super.doHurtTarget(victim);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (watch != null && !watch.mayHurt(this,source)) {
            DenBattles.denied(source.getEntity(),this);
            return false;
        }
        float hp = getHealth(), before = hp + getAbsorptionAmount();
        var current = active;
        boolean accepted = super.hurt(source,amount);
        if (current != null && accepted && getHealth() < hp && source.getEntity() instanceof ServerPlayer attacker
                && level() instanceof ServerLevel level)
            current.hunt().struck(level,attacker,level.getGameTime());
        if (watch != null && accepted && isAlive() && getHealth()+getAbsorptionAmount() < before)
            watch.credit(this,source.getEntity());
        if (accepted && isAlive() && getHealth()+getAbsorptionAmount() < before && level() instanceof ServerLevel world) {
            flinchUntil = world.getGameTime()+8;
            motion(Motion.HURT);
            if (active != null) active.hunt().interrupt(active,this);
        }
        return accepted;
    }

    @Override protected boolean shouldDropLoot() {
        return watch == null && level() instanceof ServerLevel w && lookup(w) != null && super.shouldDropLoot();
    }
    @Override public boolean shouldDropExperience() { return shouldDropLoot() && super.shouldDropExperience(); }

    @Override public void die(DamageSource damage) {
        super.die(damage);
        if (dead && pack != null && level() instanceof ServerLevel world) {
            motion(Motion.DEATH);
            if (watch != null) {
                watch.died(this,damage);
                active = null;
                return;
            }
            var roster = lookup(world);
            var all = CoyoteGroups.of(world);
            if (roster != null && all != null && all.death(DemonWorlds.identity(world).orElse(null),pack,getUUID())) {
                if (roster.brain().leader() < 0) dev.joblessreincarnation.encounter.WildSpawnRules.lost(world,
                        dev.joblessreincarnation.encounter.WildSpawnRules.Species.PACK,roster.home());
                roster.hunt().changed(world,roster);
            }
            active = null;
        }
    }

    /** A vanilla despawn retires the pack. Unloaded chunks never consume a slot or cause succession. */
    @Override public boolean removeWhenFarAway(double distance) {
        return watch == null && (pack == null || distance > 128 * 128);
    }
    @Override public void remove(RemovalReason reason) {
        if (watch == null && pack != null && reason.shouldDestroy() && !dead && level() instanceof ServerLevel world) {
            var roster = lookup(world);
            if (roster != null) {
                var data = CoyoteGroups.of(world);
                if (data != null) data.retire(DemonWorlds.identity(world).orElse(null),pack);
            }
        }
        active = null;
        super.remove(reason);
    }

    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.WOLF_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.WOLF_DEATH; }
}
