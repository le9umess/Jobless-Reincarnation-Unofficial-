package dev.joblessreincarnation.roa;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;

/** One transient travel companion. The island and personal records outlive the spawned actor. */
public final class RuijerdActor extends PathfinderMob {
    private static final EntityDataAccessor<Byte> CAMP =
            SynchedEntityData.defineId(RuijerdActor.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Long> SINCE =
            SynchedEntityData.defineId(RuijerdActor.class, EntityDataSerializers.LONG);

    public RuijerdActor(EntityType<? extends RuijerdActor> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        xpReward = 0;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(CAMP, (byte) 0);
        data.define(SINCE, 0L);
    }

    public CampPose campPose() { return CampPose.from(entityData.get(CAMP)); }
    public long campPoseSince() { return entityData.get(SINCE); }
    public boolean campTraveller() { return true; }
    public boolean travelCloak() { return false; }

    void campPose(CampPose pose) {
        if (level().isClientSide || pose == campPose()) return;
        if (pose == CampPose.ASLEEP || pose == CampPose.WAKING) throw new IllegalArgumentException("Guard pose");
        if (pose.fixed()) {
            getNavigation().stop();
            // The next physics step uses the downward motion to detect real floor contact.
            // Clearing it can make an already seated actor appear airborne on alternating ticks.
            setDeltaMovement(0, Math.min(0, getDeltaMovement().y), 0);
        }
        entityData.set(SINCE, level().getGameTime());
        entityData.set(CAMP, (byte)pose.ordinal());
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (key.equals(CAMP)) refreshDimensions();
    }

    // Sitting widens the box but lowers the eyes. The default resize keeps the old body centre,
    // lifting both feet by 0.27 blocks and making the party cancel the pose on the next tick.
    // Keep the real floor contact, including its normal loss if the supporting block disappears.
    @Override public boolean fudgePositionAfterSizeChange(EntityDimensions previous) {
        if (campPose() == CampPose.SITTING) return false;
        return super.fudgePositionAfterSizeChange(previous);
    }

    @Override public EntityDimensions getDefaultDimensions(Pose pose) {
        if (campPose() == CampPose.SITTING) return EntityDimensions.scalable(.84F, 1.42F).withEyeHeight(1.15F);
        return super.getDefaultDimensions(pose);
    }

    @Override public void aiStep() {
        // Like RoaActor, a PathfinderMob needs its own clock for vanilla swing packets.
        updateSwingTime();
        super.aiStep();
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) { return false; }
    @Override public boolean isInvulnerableTo(DamageSource source) {
        return !(source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD))
                || super.isInvulnerableTo(source);
    }
    @Override protected void dropAllDeathLoot(net.minecraft.server.level.ServerLevel level, DamageSource source) {}
}
