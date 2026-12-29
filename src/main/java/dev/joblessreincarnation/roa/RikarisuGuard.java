package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** One temporary sentry. The gate director owns both admission and removal. */
public final class RikarisuGuard extends PathfinderMob {
    private static final EntityDataAccessor<Float> FACING =
            SynchedEntityData.defineId(RikarisuGuard.class, EntityDataSerializers.FLOAT);

    public RikarisuGuard(EntityType<? extends RikarisuGuard> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        setNoAi(true);
        xpReward = 0;
    }

    public static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MOVEMENT_SPEED, 0).add(Attributes.KNOCKBACK_RESISTANCE, 1);
    }

    public boolean snake() { return getType() == ModContent.RIKARISU_GUARD_SNAKE.get(); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(FACING, 0F);
    }

    /** Use the validated fractional foot point, not the centre of the block containing it. */
    public void stand(Vec3 feet, BlockPos pass) {
        if (!(level() instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        var direction = pass.getBottomCenter().subtract(feet);
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        moveTo(feet);
        setDeltaMovement(Vec3.ZERO);
        resetFallDistance();
        setOnGround(true);
        entityData.set(FACING, yaw);
        facePass();
    }

    private void facePass() {
        float yaw = entityData.get(FACING);
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
        yRotO = yHeadRotO = yBodyRotO = yaw;
        setXRot(0);
        xRotO = 0;
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (FACING.equals(key)) facePass();
    }

    @Override public void tick() {
        super.tick();
        facePass();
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
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
