package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** The escort is scoped to a single coach. The two permanent actors belong to the estate. */
public final class RoaActor extends PathfinderMob {
    private static final EntityDataAccessor<Boolean> DEMO =
            SynchedEntityData.defineId(RoaActor.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> OLDER =
            SynchedEntityData.defineId(RoaActor.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> LETTER =
            SynchedEntityData.defineId(RoaActor.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Byte> CAMP =
            SynchedEntityData.defineId(RoaActor.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Long> CAMP_SINCE =
            SynchedEntityData.defineId(RoaActor.class, EntityDataSerializers.LONG);
    private @Nullable UUID journey;
    private boolean facingHearth;

    void faceHearth(boolean active) {
        facingHearth = active && campTraveller();
    }

    // The envelope stays in the hand for the whole invitation, including slow readers.
    private float previousOffer, currentOffer;
    public float offerBlend(float partialTick) { return net.minecraft.util.Mth.lerp(partialTick, previousOffer, currentOffer); }
    void offerLetter(boolean held) { if (entityData.get(LETTER) != held) entityData.set(LETTER, held); }
    private int unmounted;

    public RoaActor(EntityType<? extends RoaActor> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        xpReward = 0;
        lookControl = new LookControl(this) {
            @Override public void tick() {
                // At the village hearth the party faces the fire. Discard an idle gaze
                // even on the entity tick before the director next updates its heading.
                if (facingHearth) {
                    lookAtCooldown = 0;
                    RoaActor.this.setXRot(0);
                    return;
                }
                super.tick();
            }
        };
        if (getNavigation() instanceof GroundPathNavigation ground) {
            ground.setCanPassDoors(true);
            ground.setCanOpenDoors(false);
        }
    }

    @Override protected GroundPathNavigation createNavigation(Level level) {
        return RoaRampartNavigation.create(this, level);
    }

    public static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 20)
                .add(Attributes.MOVEMENT_SPEED, .28).add(Attributes.FOLLOW_RANGE, 32);
    }
    @Override protected void registerGoals() {
        goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 6));
    }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DEMO, false);
        builder.define(LETTER, false);
        builder.define(OLDER, false);
        // -1 preserves the estate and coach actor's ordinary appearance.
        builder.define(CAMP, (byte)-1);
        builder.define(CAMP_SINCE, 0L);
    }
    public boolean isEris() { return getType() == ModContent.ROA_ERIS.get(); }
    public boolean olderEris() { return isEris() && entityData.get(OLDER); }
    void grow() { if (isEris() && !olderEris()) entityData.set(OLDER, true); }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (OLDER.equals(key) || CAMP.equals(key)) refreshDimensions();
    }

    @Override public net.minecraft.world.entity.EntityDimensions getDefaultDimensions(net.minecraft.world.entity.Pose pose) {
        if (olderEris() && campPose() == CampPose.ASLEEP)
            return net.minecraft.world.entity.EntityDimensions.scalable(1.38F, .7F).withEyeHeight(.45F);
        if (olderEris()) return net.minecraft.world.entity.EntityDimensions.scalable(.59F, 1.70F).withEyeHeight(1.30F);
        return super.getDefaultDimensions(pose);
    }

    public boolean campTraveller() { return olderEris() && entityData.get(CAMP) >= 0; }
    public CampPose campPose() { return CampPose.from(entityData.get(CAMP)); }
    public long campPoseSince() { return entityData.get(CAMP_SINCE); }
    public boolean travelCloak() {
        return campTraveller() && campPose() != CampPose.ASLEEP && campPose() != CampPose.WAKING;
    }

    void campPose(CampPose pose) {
        if (level().isClientSide || !olderEris() || inCoach() || campTraveller() && pose == campPose()) return;
        if (pose == CampPose.SITTING || pose == CampPose.RISING) throw new IllegalArgumentException("Companion pose");
        if (pose.fixed()) {
            getNavigation().stop();
            setDeltaMovement(0, 0, 0);
        }
        entityData.set(CAMP_SINCE, level().getGameTime());
        entityData.set(CAMP, (byte)pose.ordinal());
    }

    public boolean inCoach() { return journey != null || isPassenger(); }
    void escort(UUID id) { journey = id; }
    boolean accompanying(UUID id) { return id.equals(journey); }
    // The lesson owns the prop until release. Swing progress is a separate, transient animation.
    public boolean demonstrating() { return entityData.get(DEMO); }
    public void setDemonstrating(boolean active) { entityData.set(DEMO, active); }

    @Override public int getCurrentSwingDuration() {
        return demonstrating() ? 14 : super.getCurrentSwingDuration();
    }

    @Override public void aiStep() {
        // PathfinderMob does not advance the swing clock on its own.
        updateSwingTime();
        super.aiStep();
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            previousOffer = currentOffer;
            currentOffer = Math.clamp(currentOffer + (entityData.get(LETTER) ? .15F : -.12F), 0F, 1F);
            return;
        }
        if (journey != null) {
            // Restoring the root vehicle can add its passengers one tick before mounting them.
            if (isPassenger()) unmounted = 0;
            else if (++unmounted > 80) discard();
        }
    }
    // Estate actors are reconstructed from personal milestones when someone visits. Do not leave a
    // second copy in an unloaded chunk. The RootVehicle serializes its own passenger tree separately.
    // Only the travelling companion shares the village gate's approach distance.
    @Override public boolean shouldRenderAtSqrDistance(double distance) {
        double range = 72.0 * Entity.getViewScale();
        return super.shouldRenderAtSqrDistance(distance) || distance < range * range && campTraveller();
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) {
        return force && vehicle instanceof dev.joblessreincarnation.roa.coach.RoaCoachEntity && super.startRiding(vehicle, true);
    }
    @Override public boolean isInvulnerableTo(DamageSource source) {
        return !(source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD))
                || super.isInvulnerableTo(source);
    }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (journey != null) tag.putUUID("JR_EscortTrip", journey);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        journey = tag.hasUUID("JR_EscortTrip") ? tag.getUUID("JR_EscortTrip") : null;
    }
}
