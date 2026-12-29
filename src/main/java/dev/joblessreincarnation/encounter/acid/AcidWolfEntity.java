package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Phase;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import dev.joblessreincarnation.encounter.WildSpawnRules;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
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

/** Solitary hunter. Natural admission binds the original home and world, never a player or attack. */
public final class AcidWolfEntity extends Monster implements GeoEntity {
    public enum Motion { IDLE, WALK, RUN, BITE, PAW, THROAT, SPIT, HURT, DEATH }
    private static final Motion[] MOTIONS = Motion.values();
    static final EntityDataAccessor<CompoundTag> ACID_VISUAL =
            SynchedEntityData.defineId(AcidWolfEntity.class, EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<Long> PHASE =
            SynchedEntityData.defineId(AcidWolfEntity.class, EntityDataSerializers.LONG);
    private static final String KEY = "JrAcidHome";
    private static final int SIGHT = 18, RANGE = 32, PURSUIT = 40, MEMORY = 200;
    private static final double WALK = 2.0 / 20, RUN = 5.0 / 20;
    private static final int BITE_END = 20, SPIT_END = 10, HURT_END = 8;
    private final AnimatableInstanceCache animations = GeckoLibUtil.createInstanceCache(this);

    interface Site {
        boolean safe(ServerLevel level, BlockPos feet);
        boolean chasing(ServerLevel level, BlockPos feet);
        boolean admissible(ServerLevel level, BlockPos feet, AcidWolfEntity actor);

        // Isolated combat sites have no wild population. Only the natural site commits a birth.
        default boolean confirm(ServerLevel level, BlockPos feet, AcidWolfEntity actor) {
            return admissible(level, feet, actor);
        }
    }

    static class NaturalSite implements Site {
        public boolean safe(ServerLevel w, BlockPos p) { return AcidWolfSpawns.safe(w, p); }
        public boolean chasing(ServerLevel w, BlockPos p) { return AcidWolfSpawns.chasing(w, p); }
        public boolean admissible(ServerLevel w, BlockPos p, AcidWolfEntity a) { return AcidWolfSpawns.admissible(w, p, a); }
        @Override public final boolean confirm(ServerLevel w, BlockPos p, AcidWolfEntity a) {
            return admissible(w, p, a) && AcidWolfSpawns.confirm(w, a);
        }
    }
    private static final Site WILD = new NaturalSite();

    private final Site site;
    private BlockPos home;
    private UUID worldId;
    private boolean newborn;
    private AcidWolfCombat combat = new AcidWolfCombat();
    private final AcidSpray spray = new AcidSpray(this);
    private long last = -1, nextSearch, flinchUntil;
    private float bearing;
    private UUID offender;
    private int offenderId;
    private long offendedAt;
    private boolean returning;
    private long wanderAt = -1;
    private Vec3 stroll;

    private Vec3 idleGoal(long now) {
        var origin = home.getBottomCenter();
        if (wanderAt < 0 || now + 180 < wanderAt) {
            wanderAt = now + 140 + getRandom().nextInt(41);
            stroll = origin;
        } else if (now >= wanderAt) {
            var angle = getRandom().nextDouble() * 2 * Math.PI;
            var radius = 1.5 + getRandom().nextDouble()*3.5;
            stroll = origin.add(radius*Math.sin(angle),0,radius*Math.cos(angle));
            wanderAt = now + 140 + getRandom().nextInt(41);
        }
        return stroll;
    }

    public AcidWolfEntity(EntityType<? extends AcidWolfEntity> type, Level level) {
        this(type, level, WILD);
    }

    AcidWolfEntity(EntityType<? extends AcidWolfEntity> type, Level level, Site site) {
        super(type, level);
        this.site = site;
        xpReward = 5;
        setCanPickUpLoot(false);
    }

    public static AttributeSupplier.Builder attributes() {
        return Monster.createMonsterAttributes().add(Attributes.MAX_HEALTH, AcidWolfCombat.HEALTH)
                .add(Attributes.ATTACK_DAMAGE, AcidWolfCombat.BITE_DAMAGE).add(Attributes.FOLLOW_RANGE, SIGHT)
                .add(Attributes.MOVEMENT_SPEED, RUN).add(Attributes.STEP_HEIGHT, 1);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(PHASE, 0L);
        AcidVisuals.define(builder);
    }

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }
    public Motion visualPhase() {
        int key = (int) (entityData.get(PHASE) & 15);
        return key < MOTIONS.length ? MOTIONS[key] : Motion.IDLE;
    }
    public long motionStartTick() { return entityData.get(PHASE) >>> 4; }
    private void motion(Motion next, long now) {
        if (visualPhase() != next) entityData.set(PHASE, (now << 4) | next.ordinal());
    }

    @Override public float getPickRadius() { return .30F * getScale(); }
    @Override public AABB getBoundingBoxForCulling() { return super.getBoundingBoxForCulling().inflate(1.4, .65, 1.4); }
    @Override public int getMaxSpawnClusterSize() { return 1; }
    @Override public boolean startRiding(Entity mount, boolean force) { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canChangeDimensions(Level oldLevel, Level newLevel) { return false; }
    @Override public boolean checkSpawnRules(LevelAccessor level, MobSpawnType type) {
        return type == MobSpawnType.NATURAL && level instanceof ServerLevel w && site.admissible(w, blockPosition(), this);
    }

    @SuppressWarnings("deprecation") // NeoForge calls this override via EventHooks.finalizeMobSpawn.
    @Override public @Nullable SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
                                                            MobSpawnType reason, @Nullable SpawnGroupData previous) {
        var result = super.finalizeSpawn(level, difficulty, reason, previous);
        newborn = reason == MobSpawnType.NATURAL;
        home = newborn || reason == MobSpawnType.COMMAND ? blockPosition().immutable() : null;
        worldId = newborn && level instanceof ServerLevel w ? DemonWorlds.identity(w).orElse(null) : null;
        return result;
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home == null) return;
        var row = new CompoundTag();
        row.putLong("home", home.asLong());
        // A save between admission and the first entity tick still requires the live pad check.
        if (newborn) row.putBoolean("pending",true);
        if (worldId != null) row.putUUID("world", worldId);
        tag.put(KEY, row);
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        var row = tag.getCompound(KEY);
        newborn = row.getBoolean("pending");
        home = row.contains("home", Tag.TAG_LONG) ? BlockPos.of(row.getLong("home")) : null;
        worldId = row.hasUUID("world") ? row.getUUID("world") : null;
        reset();
        last = -1;
        nextSearch = level().getGameTime() + 20;
    }

    private void reset() {
        combat = new AcidWolfCombat();
        spray.clear();
        flinchUntil = 0;
        offender = null;
        wanderAt = -1;
        returning = false;
        if (getTarget() != null) setTarget(null);
        entityData.set(PHASE, 0L);
    }

    private boolean wild(ServerLevel w) {
        return !newborn && getSpawnType() == MobSpawnType.NATURAL && worldId != null && home != null
                && DemonWorlds.identity(w).filter(worldId::equals).isPresent();
    }

    boolean pendingIn(ServerLevel level, UUID id) {
        return newborn && level() == level && worldId != null && worldId.equals(id) && home != null
                && isAlive() && isAddedToLevel() && level.getEntity(getUUID()) == this
                && getSpawnType() == MobSpawnType.NATURAL && !isSpawnCancelled() && blockPosition().equals(home);
    }

    @Override public void tick() {
        if (level() instanceof ServerLevel w && isAlive()) {
            if (w.getDifficulty() == Difficulty.PEACEFUL) { discard(); return; }
            if (getSpawnType() != MobSpawnType.COMMAND && (getSpawnType() != MobSpawnType.NATURAL
                    || worldId == null || home == null || !w.isInWorldBounds(home)
                    || DemonWorlds.identity(w).filter(worldId::equals).isEmpty())) { discard(); return; }
            if (newborn) {
                if (!pendingIn(w, worldId) || !site.confirm(w, home, this)) { discard(); return; }
                newborn = false;
            }
            if (isNoAi() && last >= 0) { reset(); last = -1; }
        }
        super.tick();
    }

    @Override protected void customServerAiStep() {
        advance(level().getGameTime());
        if (tickCount % 20 == 0) dev.joblessreincarnation.diary.WildNotes.observe(this,
                getTarget() instanceof ServerPlayer p ? p.getUUID() : offender);
    }

    int poolCount() { return combat.pools().size(); }

    private boolean live(ServerLevel w) {
        return isAlive() && !isNoAi() && !isPassenger() && !isVehicle()
                && w.getDifficulty() != Difficulty.PEACEFUL && w.getEntity(getUUID()) == this
                && (wild(w) || getSpawnType() == MobSpawnType.COMMAND && DemonWorlds.identity(w).isPresent());
    }

    /** Conservative swept columns. Never call a collision or sight query to obtain a cold neighbour. */
    boolean permitted(ServerLevel w, AABB box) {
        return within(w, box, offender != null);
    }

    private boolean route(ServerLevel w, AABB box) {
        return within(w, box, returning || offender != null);
    }

    private boolean within(ServerLevel w, AABB box, boolean extended) {
        if (home == null || !Double.isFinite(box.minX + box.maxX + box.minY + box.maxY + box.minZ + box.maxZ)
                || box.getXsize() > 8 || box.getZsize() > 8 || !NpcLoadedChunks.ready(w, box)) return false;
        for (int x = Mth.floor(box.minX + 1e-6); x <= Mth.floor(box.maxX - 1e-6); x++) {
            for (int z = Mth.floor(box.minZ + 1e-6); z <= Mth.floor(box.maxZ - 1e-6); z++) {
                var p = new BlockPos(x, Mth.floor(box.minY), z);
                if (!inRange(home, p, extended) || !w.isInWorldBounds(p) || !w.getWorldBorder().isWithinBounds(p)
                        || !w.isPositionEntityTicking(p) || !(extended ? site.chasing(w, p) : site.safe(w, p))) return false;
            }
        }
        return true;
    }

    static boolean inRange(BlockPos centre, BlockPos column, boolean extended) {
        int radius = extended ? PURSUIT : RANGE;
        double dx = (double)column.getX() - centre.getX(), dz = (double)column.getZ() - centre.getZ();
        return dx * dx + dz * dz <= radius * radius;
    }

    @Override public void move(MoverType type, Vec3 delta) {
        if (level() instanceof ServerLevel w) {
            if (!NpcLoadedChunks.ready(w, getBoundingBox())) {
                setDeltaMovement(Vec3.ZERO);
                return;
            }
            if (delta.horizontalDistanceSqr() > 0 && (delta.horizontalDistanceSqr() > 16
                    || returning && !towardHome(delta)
                    || !route(w, getBoundingBox().expandTowards(delta.x, 0, delta.z)))) {
                var velocity = getDeltaMovement();
                if (!returning || !towardHome(velocity)) setDeltaMovement(0, velocity.y, 0);
                // A refused horizontal push must not make a standing wolf lose its footing.
                if (delta.y == 0) return;
                delta = new Vec3(0, delta.y, 0);
            }
        }
        super.move(type, delta);
    }

    private boolean towardHome(Vec3 delta) {
        var d = position().subtract(home.getBottomCenter());
        return d.add(delta).horizontalDistanceSqr() < d.horizontalDistanceSqr();
    }

    private boolean allowedPlayer(ServerLevel w, ServerPlayer player) {
        return player.level() == w && w.getEntity(player.getUUID()) == player && StoneTreantSpawns.traveler(player)
                && !isAlliedTo(player) && canAttack(player);
    }

    boolean eligible(ServerLevel w, ServerPlayer player) {
        return !returning && allowedPlayer(w, player) && permitted(w, player.getBoundingBox());
    }

    private void expire(ServerLevel w, long now) {
        if (offender != null && (now < offendedAt || now - offendedAt >= MEMORY
                || !(w.getEntity(offenderId) instanceof ServerPlayer p)
                || !offender.equals(p.getUUID()) || !allowedPlayer(w, p)
                || !within(w, p.getBoundingBox(), true))) offender = null;
    }

    private boolean sees(ServerLevel w, ServerPlayer player) {
        int sight = offender != null && offender.equals(player.getUUID()) ? PURSUIT : SIGHT;
        return distanceToSqr(player) <= sight * sight && !hasEffect(MobEffects.BLINDNESS) && eligible(w, player)
                && NpcLoadedChunks.ready(w, getBoundingBox().minmax(player.getBoundingBox())) && hasLineOfSight(player);
    }

    private ServerPlayer acquire(ServerLevel w, long now) {
        if (combat.target() != null) {
            return getTarget() instanceof ServerPlayer p && p.getUUID().equals(combat.target()) && sees(w, p) ? p : null;
        }
        if (offender != null)
            return w.getEntity(offenderId) instanceof ServerPlayer p && sees(w, p) ? p : null;
        if (getTarget() instanceof ServerPlayer p && sees(w, p)) return p;
        if (now < nextSearch) return null;
        nextSearch = now + 5;
        ServerPlayer best = null;
        for (var p : w.players()) {
            if (!sees(w, p)) continue;
            if (best == null || distanceToSqr(p) < distanceToSqr(best)
                    || distanceToSqr(p) == distanceToSqr(best) && p.getUUID().compareTo(best.getUUID()) < 0) best = p;
        }
        return best;
    }

    private void face(float yaw) {
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
    }

    private boolean biteContact(ServerLevel w, ServerPlayer p) {
        return jaws(position(), bearing, getScale(), p.getBoundingBox())
                && spray.clearLine(w, position().add(0, .93 * getScale(), 0), p.getBoundingBox().getCenter());
    }

    static boolean jaws(Vec3 at, float yaw, float scale, AABB target) {
        var dir = Vec3.directionFromRotation(0, yaw);
        var start = at.add(0, .93 * scale, 0);
        var box = target.inflate(.24 * scale, .33 * scale, .24 * scale);
        return box.contains(start) || box.clip(start, start.add(dir.scale(1.64 * scale))).isPresent();
    }

    private void hold() { if (onGround()) setDeltaMovement(0, getDeltaMovement().y, 0); }

    private void approach(ServerLevel w, Vec3 goal, boolean run, long now) {
        var ahead = goal.subtract(position()).multiply(1, 0, 1);
        if (onGround() && ahead.horizontalDistanceSqr() > .20) {
            var speed = (run ? RUN : WALK) * Math.clamp(getAttributeValue(Attributes.MOVEMENT_SPEED) / RUN, 0, 1);
            var step = ahead.normalize().scale(speed);
            for (int side : STEPS) {
                var d = step.yRot((float)(side * Math.PI / 4));
                var next = getBoundingBox().move(d);
                if ((returning && !towardHome(d)) || !route(w, next)
                        || (!w.noCollision(this, next) && !w.noCollision(this, next.move(0, 1, 0))))
                    continue;
                var at = BlockPos.containing(position().add(d.normalize().scale(1.1)));
                if (!groundAhead(w, at)) continue;
                face((float)Math.toDegrees(Math.atan2(-d.x, d.z)));
                setDeltaMovement(d.x, getDeltaMovement().y, d.z);
                motion(run ? Motion.RUN : Motion.WALK, now);
                return;
            }
        }
        hold();
        motion(Motion.IDLE, now);
    }

    private static final int[] STEPS = {0, 1, -1, 2, -2};
    private boolean groundAhead(ServerLevel w, BlockPos at) {
        if (!route(w, new AABB(at))) return false;
        for (int i = 0; i <= 2; i++) {
            var p = at.below(i);
            var state = w.getBlockState(p);
            if (!state.getFluidState().isEmpty()) return false;
            if (state.isFaceSturdy(w, p, net.minecraft.core.Direction.UP)) return true;
        }
        return false;
    }

    /** One server step. The GameTest fixture advances only this clock and real collision queries. */
    void advance(long now) {
        if (!(level() instanceof ServerLevel w) || now <= last || !isAlive()) return;
        boolean gap = last >= 0 && now - last > 1;
        last = now;
        if (gap || !live(w)) {
            reset();
            hold();
            nextSearch = now + 5;
            return;
        }
        expire(w, now);
        // Losing the road exception must not strand a hunter on the road. Only inward motion is
        // available in this mode; no targeting, attacks, projectiles or residual damage survive it.
        if (!permitted(w, getBoundingBox())) {
            boolean canReturn = offender == null && within(w, getBoundingBox(), true);
            if (!returning || !canReturn) reset();
            returning = canReturn;
            if (canReturn) approach(w, home.getBottomCenter(), false, now);
            else hold();
            return;
        }
        returning = false;
        boolean resting = combat.phase() == Phase.REST && now - combat.since() < AcidWolfCombat.REST_TICKS;
        boolean mobile = !isInWaterOrBubble() && !isInLava() && getAttributeValue(Attributes.MOVEMENT_SPEED) > .001;
        ServerPlayer p = resting || !mobile || now < flinchUntil ? null : acquire(w, now);
        if (getTarget() != p) setTarget(p);
        if (getTarget() != p) p = null;
        AcidWolfCombat.Target observation = null;
        if (p != null) {
            if (combat.phase() != Phase.BITE)
                bearing = (float)Math.toDegrees(Math.atan2(getX() - p.getX(), p.getZ() - getZ()));
            face(bearing);
            var ground = combat.phase() == Phase.THROAT && now - combat.since() == AcidWolfCombat.THROAT_TICKS
                    ? spray.floor(w, p.position().add(0, .20, 0)) : null;
            observation = new AcidWolfCombat.Target(p.getUUID(), distanceToSqr(p), true, biteContact(w, p), ground);
        }
        spray.flood(w, combat);
        var effects = combat.tick(now, observation, point -> spray.surface(w, point));
        if (effects.bite() != null && p != null && effects.bite().equals(p.getUUID()) && getTarget() == p
                && sees(w, p) && biteContact(w, p)) super.doHurtTarget(p);
        if (!isAlive()) return;
        if (effects.spit() != null && p != null) {
            motion(Motion.SPIT, now);
            spray.launch(w, combat, effects.spit(), p, bearing);
        }
        spray.tick(w, combat, effects.pulses(), now);
        if (!isAlive()) return;
        if (combat.phase() == Phase.IDLE && mobile && now >= flinchUntil) {
            if (p != null) wanderAt = -1;
            approach(w, p == null ? idleGoal(now) : p.position(), p != null, now);
            return;
        }
        hold();
        if (combat.phase() != Phase.REST) {
            motion(switch (combat.phase()) {
                case BITE -> Motion.BITE;
                case PAW -> Motion.PAW;
                case THROAT -> Motion.THROAT;
                default -> now < flinchUntil ? Motion.HURT : Motion.IDLE;
            }, now);
        } else if (now < flinchUntil) motion(Motion.HURT, now);
        else if (visualPhase() == Motion.BITE && combat.since() - motionStartTick() == AcidWolfCombat.BITE_TICKS
                && now - motionStartTick() < BITE_END) face(bearing);
        else if (visualPhase() == Motion.SPIT && now - motionStartTick() < SPIT_END) face(bearing);
        else motion(Motion.IDLE, now);
    }

    /** Called at the server-confirmed water-bolt impact only, never for its flight path. */
    public void wash(Vec3 point, double splash) {
        if (level() instanceof ServerLevel w && w.getServer().isSameThread() && isAlive() && point != null)
            spray.wash(w, combat, point, splash);
    }

    @Override public void aiStep() {
        super.aiStep();
        if (!level().isClientSide) switch (visualPhase()) {
            case BITE, PAW, THROAT, SPIT -> face(bearing);
            default -> {}
        }
    }

    @Override public boolean doHurtTarget(Entity victim) { return false; }

    @Override public boolean hurt(DamageSource source, float amount) {
        float hp = getHealth(), before = hp + getAbsorptionAmount();
        boolean accepted = super.hurt(source, amount);
        if (accepted && level() instanceof ServerLevel w && isAlive() && getHealth() + getAbsorptionAmount() < before) {
            long now = Math.max(last, w.getGameTime());
            if (getHealth() < hp && source.getEntity() instanceof ServerPlayer attacker
                    && live(w) && allowedPlayer(w, attacker) && within(w, attacker.getBoundingBox(), true)) {
                offender = attacker.getUUID();
                offenderId = attacker.getId();
                offendedAt = now;
            }
            if (combat.hurt(now) || combat.phase() != Phase.PAW && combat.phase() != Phase.BITE) {
                flinchUntil = now + HURT_END;
                motion(Motion.HURT, now);
            }
        }
        return accepted;
    }

    @Override protected boolean shouldDropLoot() {
        return level() instanceof ServerLevel w && wild(w) && super.shouldDropLoot();
    }
    @Override public boolean shouldDropExperience() { return shouldDropLoot() && super.shouldDropExperience(); }
    public BlockPos origin() { return home == null ? blockPosition() : home; }

    @Override public boolean removeWhenFarAway(double distance) {
        return distance > 96 * 96 && super.removeWhenFarAway(distance);
    }

    @Override public void die(DamageSource source) {
        super.die(source);
        if (dead && level() instanceof ServerLevel server && wild(server))
            WildSpawnRules.lost(server, WildSpawnRules.Species.ACID,origin());
        if (dead && !level().isClientSide) {
            reset();
            motion(Motion.DEATH, level().getGameTime());
        }
    }
    @Override public void onRemovedFromLevel() {
        if (!level().isClientSide && last >= 0) {
            reset();
            last = -1;
        }
        super.onRemovedFromLevel();
    }
    @Override public void remove(RemovalReason reason) {
        if (!level().isClientSide) { reset(); last = -1; }
        super.remove(reason);
    }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.WOLF_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.WOLF_DEATH; }
}
