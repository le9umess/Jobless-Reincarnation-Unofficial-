package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** The village director owns movement, facing, dialogue and lifetime. Props are visual only. */
public final class MigurdActor extends PathfinderMob {
    public enum Person { ROWIN, ROKUS, ROKARI, GIRL }

    private static final EntityDataAccessor<Byte> POSE =
            SynchedEntityData.defineId(MigurdActor.class, EntityDataSerializers.BYTE);
    private static final int CALLING = 1, OFFERING = 2, WALKING = 4, NODDING = 8;

    public MigurdActor(EntityType<? extends MigurdActor> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setInvulnerable(true);
        setCanPickUpLoot(false);
        xpReward = 0;
        // Keep Mob's path follower and move control. No roam/look-at goal may compete with the director.
        if (getNavigation() instanceof GroundPathNavigation ground) {
            ground.setCanPassDoors(true);
            ground.setCanOpenDoors(false);
        }
        lookControl = new LookControl(this) {
            @Override public void tick() {
                // A normal look tick resets XRot and then consumes any pending target. The
                // girl's nod instead uses the director's continuous pitch, including its end.
                if (nodding() || calling()) {
                    lookAtCooldown = 0;
                    return;
                }
                super.tick();
            }
        };
    }

    public static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MOVEMENT_SPEED, .28)
                .add(Attributes.FOLLOW_RANGE, 32).add(Attributes.KNOCKBACK_RESISTANCE, 1);
    }

    public Person person() {
        var type = getType();
        if (type == ModContent.ROWIN_MIGURDIA.get()) return Person.ROWIN;
        if (type == ModContent.ROKUS_MIGURDIA.get()) return Person.ROKUS;
        if (type == ModContent.ROKARI_MIGURDIA.get()) return Person.ROKARI;
        if (type == ModContent.MIGURD_VILLAGER_GIRL.get()) return Person.GIRL;
        throw new IllegalStateException("Unregistered Migurd actor");
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(POSE, (byte) 0);
    }

    private boolean flag(int bit) { return (entityData.get(POSE) & bit) != 0; }

    private void set(int bit, boolean value) {
        if (!(level() instanceof ServerLevel level) || !level.getServer().isSameThread() || isRemoved()) return;
        int flags = entityData.get(POSE);
        entityData.set(POSE, (byte) (value ? flags | bit : flags & ~bit));
    }

    public boolean calling() { return person() == Person.ROWIN && flag(CALLING); }
    public boolean offering() { return person() == Person.ROWIN && flag(OFFERING); }
    public boolean walking() { return flag(WALKING); }
    public boolean nodding() { return person() == Person.GIRL && flag(NODDING); }

    public void calling(boolean value) { if (person() == Person.ROWIN) set(CALLING, value); }
    public void offering(boolean value) { if (person() == Person.ROWIN) set(OFFERING, value); }
    public void walking(boolean value) { set(WALKING, value); }
    public void nodding(boolean value) {
        if (person() != Person.GIRL || value == nodding()) return;
        set(NODDING, value);
        if (!value && !nodding()) setXRot(0);
    }

    // The sentry and his wife stand inside the gate. Their normal dimensions would cull
    // them before the 64-block approach marker at eight chunks. Respect the player's scaling.
    @Override public boolean shouldRenderAtSqrDistance(double distance) {
        if (super.shouldRenderAtSqrDistance(distance)) return true;
        double range = 72.0 * Entity.getViewScale();
        return distance < range * range && (person() == Person.ROWIN || person() == Person.ROKARI);
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean canAttack(LivingEntity target) { return false; }
    @Override public boolean canBeAffected(MobEffectInstance effect) { return false; }
    @Override public boolean canHoldItem(ItemStack stack) { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isPushedByFluid() { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) { return false; }
    @Override public void setRemainingFireTicks(int ticks) { super.setRemainingFireTicks(Math.min(0, ticks)); }
    @Override public boolean isInvulnerableTo(DamageSource source) {
        return !(source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD))
                || super.isInvulnerableTo(source);
    }

    // Keep material footsteps, with speech and silent gestures controlled by the scene.
    @Override protected @Nullable SoundEvent getHurtSound(DamageSource source) { return null; }
    @Override protected @Nullable SoundEvent getDeathSound() { return null; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
