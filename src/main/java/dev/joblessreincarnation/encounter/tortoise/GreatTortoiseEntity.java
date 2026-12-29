package dev.joblessreincarnation.encounter.tortoise;

import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import net.minecraft.core.BlockPos;
import dev.joblessreincarnation.encounter.WildSpawnRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/** A non-retaliating grazer. Only this parent owns health, damage attribution, movement and saves. */
public final class GreatTortoiseEntity extends PathfinderMob implements GeoEntity {
    public enum Motion { IDLE, WALK, RETRACT, CLOSED, PEEK, DEATH }
    private static final Motion[] MOTIONS = Motion.values();
    private static final EntityDataAccessor<Long> PHASE =
            SynchedEntityData.defineId(GreatTortoiseEntity.class, EntityDataSerializers.LONG);
    private static final String DATA = "JrGreatTortoise";
    private final AnimatableInstanceCache animations = GeckoLibUtil.createInstanceCache(this);
    private final TortoiseHead head;
    private final PartEntity<?>[] parts;
    private final TortoiseWalk walk = new TortoiseWalk();
    private TortoiseCycle cycle = new TortoiseCycle();
    private BlockPos home;
    private long contactTick = Long.MIN_VALUE;
    private final Int2BooleanOpenHashMap contacts = new Int2BooleanOpenHashMap(2);

    public GreatTortoiseEntity(EntityType<? extends GreatTortoiseEntity> type, Level level) {
        super(type, level);
        head = new TortoiseHead(this);
        parts = new PartEntity<?>[]{head};
        setId(ENTITY_COUNTER.getAndAdd(2) + 1);
        setCanPickUpLoot(false);
        refreshDimensions();
        head.follow();
    }

    public static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MAX_HEALTH, TortoiseCycle.maxHealth(false))
                .add(Attributes.SCALE, .6).add(Attributes.MOVEMENT_SPEED, .07)
                .add(Attributes.KNOCKBACK_RESISTANCE, TortoiseCycle.KNOCKBACK_RESISTANCE)
                .add(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, TortoiseCycle.KNOCKBACK_RESISTANCE);
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(PHASE, 0L);
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (key == PHASE && head != null) head.follow();
    }

    public Motion visualPhase() {
        int id = (int) (entityData.get(PHASE) & 7);
        return id < MOTIONS.length ? MOTIONS[id] : Motion.IDLE;
    }

    public long motionStartTick() { return entityData.get(PHASE) >>> 3; }
    public boolean isAdultSize() { return getAttributeBaseValue(Attributes.SCALE) > .8; }

    public boolean headExposed() {
        return switch (visualPhase()) {
            case IDLE, WALK -> true;
            case PEEK -> TortoiseCycle.peekExposed(level().getGameTime() - motionStartTick());
            default -> false;
        };
    }

    private void publish(long now) {
        Motion next = !isAlive() ? Motion.DEATH : switch (cycle.motion()) {
            case RETRACT -> Motion.RETRACT;
            case CLOSED -> Motion.CLOSED;
            case PEEK -> Motion.PEEK;
            case ROAM, LEAVE -> walk.moving() ? Motion.WALK : Motion.IDLE;
        };
        long start = switch (next) {
            case RETRACT, CLOSED, PEEK -> cycle.start();
            default -> next == visualPhase() ? motionStartTick() : now;
        };
        entityData.set(PHASE, (start << 3) | next.ordinal());
    }

    @Override public boolean isMultipartEntity() { return true; }
    @Override public PartEntity<?>[] getParts() { return parts; }
    @Override public void setId(int id) {
        super.setId(id);
        if (head != null) head.setId(id + 1);
    }
    @Override public void setPos(double x, double y, double z) {
        super.setPos(x, y, z);
        if (head != null) head.follow();
    }
    @Override public void setYRot(float yaw) {
        super.setYRot(yaw);
        if (head != null) {
            yBodyRot = getYRot();
            head.follow();
        }
    }
    @Override public AABB getBoundingBoxForCulling() {
        return super.getBoundingBoxForCulling().inflate(1.75 * getScale(), .15, 1.75 * getScale());
    }

    @Override protected net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> getDefaultLootTable() {
        if (!isAdultSize()) return super.getDefaultLootTable();
        return net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE,
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                        dev.joblessreincarnation.JoblessReincarnation.MOD_ID,"entities/great_tortoise_adult"));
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
    @Override public int getMaxSpawnClusterSize() { return 1; }

    public static boolean prefersAdult(ServerLevel level, BlockPos feet) {
        long x = feet.asLong() ^ level.getSeed();
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return Math.floorMod(x ^ (x >>> 31), 5) == 0;
    }

    void size(boolean adult) {
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(TortoiseCycle.maxHealth(adult));
        getAttribute(Attributes.SCALE).setBaseValue(adult ? 1.0 : .6);
        refreshDimensions();
        head.follow();
    }

    @Override public boolean checkSpawnRules(LevelAccessor world, MobSpawnType reason) {
        if (reason != MobSpawnType.NATURAL) return reason == MobSpawnType.COMMAND;
        if (!(world instanceof ServerLevel server)) return false;
        BlockPos at = blockPosition();
        return (prefersAdult(server, at) && GreatTortoiseSpawns.admissible(server, at, this, true))
                || GreatTortoiseSpawns.admissible(server, at, this, false);
    }

    @SuppressWarnings("deprecation")
    @Override public @Nullable SpawnGroupData finalizeSpawn(ServerLevelAccessor world, DifficultyInstance difficulty,
            MobSpawnType reason, @Nullable SpawnGroupData previous) {
        var result = super.finalizeSpawn(world, difficulty, reason, previous);
        home = blockPosition().immutable();
        boolean adult = false;
        if (reason == MobSpawnType.NATURAL) {
            if (!(world instanceof ServerLevel server)) {
                setSpawnCancelled(true);
                return result;
            }
            adult = prefersAdult(server, home) && GreatTortoiseSpawns.admissible(server, home, this, true);
            if (!adult && !GreatTortoiseSpawns.admissible(server, home, this, false)) {
                setSpawnCancelled(true);
                return result;
            }
        }
        size(adult);
        setHealth(getMaxHealth());
        return result;
    }

    @Override public void tick() {
        if (!level().isClientSide && isAlive()) {
            if (home == null) home = blockPosition().immutable();
            long now = level().getGameTime();
            cycle.tick(now);
            publish(now);
        }
        super.tick();
        yBodyRot = getYRot();
        head.follow();
        head.mirrorCooldown();
    }

    @Override protected void customServerAiStep() {
        if (!(level() instanceof ServerLevel server) || !isAlive() || home == null) return;
        long now = server.getGameTime();
        if (tickCount % 20 == 0) dev.joblessreincarnation.diary.WildNotes.observe(this,null);
        if (cycle.motion() == TortoiseCycle.Motion.ROAM || cycle.motion() == TortoiseCycle.Motion.LEAVE) {
            boolean leaving = cycle.motion() == TortoiseCycle.Motion.LEAVE;
            // The first eight ticks after opening are for standing up, not taking a step.
            if ((!leaving || now - cycle.start() >= 8) && !walk.step(server, this, home, leaving) && leaving)
                cycle.finishLeave(now);
        }
        publish(now);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        return damage(source, amount, false);
    }

    boolean hitHead(TortoiseHead part, DamageSource source, float amount) {
        return part == head && damage(source, amount, true);
    }

    private boolean damage(DamageSource source, float raw, boolean onHead) {
        if (!(level() instanceof ServerLevel server) || !isAlive()) return false;
        long now = server.getGameTime();
        cycle.tick(now);
        publish(now);
        Entity direct = source.getDirectEntity();
        // Only suppress a cross-part repeat from the same direct source. Do not conflate two
        // players or two arrows belonging to the same shooter, even when contacts interleave.
        if (contactTick != now) {
            contacts.clear();
            contactTick = now;
        }
        if (direct != null && contacts.containsKey(direct.getId()) && contacts.get(direct.getId()) != onHead)
            return false;
        boolean area = source.is(DamageTypeTags.IS_LIGHTNING) || source.is(DamageTypeTags.IS_EXPLOSION);
        Vec3 origin = source.getSourcePosition();
        float amount = cycle.damage(raw, onHead, area, yBodyRot,
                origin == null ? Double.NaN : origin.x - getX(), origin == null ? Double.NaN : origin.z - getZ());
        if (amount <= 0) return false;
        int saved = invulnerableTime;
        boolean lent = onHead && head.lowered();
        float hp = getHealth(), absorption = getAbsorptionAmount();
        boolean accepted;
        try {
            if (lent) invulnerableTime = head.invulnerableTime;
            accepted = super.hurt(source, amount);
        } finally {
            if (lent) invulnerableTime = saved;
            head.mirrorCooldown();
        }
        if (accepted && (getHealth() < hp || getAbsorptionAmount() < absorption)) {
            if (direct != null) contacts.put(direct.getId(), onHead);
            if (isAlive()) {
                cycle.hurt(now);
                walk.stop(origin);
                publish(now);
            }
        }
        return accepted;
    }

    public BlockPos origin() { return home == null ? blockPosition() : home; }

    @Override public boolean removeWhenFarAway(double distance) {
        return distance > 96 * 96 && super.removeWhenFarAway(distance);
    }

    @Override public void die(DamageSource source) {
        super.die(source);
        if (dead && level() instanceof ServerLevel server && getSpawnType() == MobSpawnType.NATURAL)
            WildSpawnRules.lost(server, WildSpawnRules.Species.TORTOISE,origin());
        if (dead && !level().isClientSide) publish(level().getGameTime());
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        var value = new CompoundTag();
        value.putBoolean("adult", isAdultSize());
        value.putLong("home", (home == null ? blockPosition() : home).asLong());
        if (cycle.motion() != TortoiseCycle.Motion.ROAM) {
            value.putLong("defence", cycle.defenceStart());
            value.putLong("hurt", cycle.lastDamageTick());
        }
        tag.put(DATA, value);
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        var value = tag.getCompound(DATA);
        home = value.contains("home", Tag.TAG_LONG) ? BlockPos.of(value.getLong("home")) : blockPosition().immutable();
        size(value.getBoolean("adult"));
        setHealth(Math.min(getHealth(), getMaxHealth()));
        long now = level().getGameTime();
        cycle = value.contains("defence", Tag.TAG_LONG) && value.contains("hurt", Tag.TAG_LONG)
                ? TortoiseCycle.restore(now, value.getLong("defence"), value.getLong("hurt")) : new TortoiseCycle();
        walk.stop(null);
        contacts.clear();
        contactTick = Long.MIN_VALUE;
        publish(now);
        head.mirrorCooldown();
        head.follow();
    }
}
