package dev.joblessreincarnation.npc;

import java.util.EnumSet;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.animal.horse.Variant;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;

/** Paul's persistent horse. The visual lead has no item, knot entity or vanilla leash physics. */
public final class CaravaggioEntity extends Horse {
    private static final EntityDataAccessor<Integer> LEADER =
            SynchedEntityData.defineId(CaravaggioEntity.class, EntityDataSerializers.INT);
    @Nullable private BlockPos pasture;

    public CaravaggioEntity(EntityType<? extends Horse> type, Level level) {
        super(type, level);
        setTamed(true);
        setVariant(Variant.DARK_BROWN);
        equipSaddle(Items.SADDLE.getDefaultInstance(), null);
        setCustomName(Component.translatable("entity.jobless_reincarnation.caravaggio"));
        setCustomNameVisible(true);
        setPersistenceRequired();
        setInvulnerable(true);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LEADER, -1);
    }

    public int leaderId() { return entityData.get(LEADER); }
    void leader(@Nullable RoxyTutorEntity teacher) { entityData.set(LEADER, teacher == null ? -1 : teacher.getId()); }
    void pasture(BlockPos pos) { pasture = pos.immutable(); }
    boolean withinGrazingRange(BlockPos mark) { return blockPosition().distSqr(mark) <= 25; }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new ReturnToPastureGoal());
        goalSelector.addGoal(2, new GrazeGoal());
        goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 6));
        goalSelector.addGoal(4, new RandomLookAroundGoal(this));
    }

    private final class ReturnToPastureGoal extends Goal {
        private final ExcursionWalker walk = new ExcursionWalker();
        private int retry;
        ReturnToPastureGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            return tickCount >= retry && pasture != null && !isPassenger() && !withinGrazingRange(pasture)
                    && !ExcursionTravel.ownsHorseRoute(CaravaggioEntity.this);
        }
        @Override public boolean canContinueToUse() {
            return tickCount >= retry && pasture != null && !isPassenger() && blockPosition().distSqr(pasture) > 9
                    && !ExcursionTravel.ownsHorseRoute(CaravaggioEntity.this);
        }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        @Override public void start() { walk.reset(); }
        @Override public void tick() {
            if (walk.move(CaravaggioEntity.this,pasture,null) == ExcursionTravel.Motion.BLOCKED) retry=tickCount+80;
        }
        @Override public void stop() { ExcursionFeet.stop(CaravaggioEntity.this); }
    }

    private final class GrazeGoal extends Goal {
        private int retry;
        private Path next;
        GrazeGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (pasture == null || tickCount < retry || ExcursionTravel.ownsHorseRoute(CaravaggioEntity.this)) return false;
            retry = tickCount + 50 + random.nextInt(80);
            BlockPos pos = blockPosition().distSqr(pasture) > 12 ? pasture
                    : pasture.offset(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
            if (!ExcursionFeet.safe(CaravaggioEntity.this, pos) || !level().getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) return false;
            next = getNavigation().createPath(Set.of(pos), 0);
            return ExcursionFeet.safePath(CaravaggioEntity.this, next);
        }
        @Override public void start() { getNavigation().moveTo(next, 0.55); }
        @Override public boolean canContinueToUse() {
            return !ExcursionTravel.ownsHorseRoute(CaravaggioEntity.this) && !getNavigation().isDone();
        }
    }

    @Override public void tick() {
        if (level() instanceof ServerLevel && getNavigation().isInProgress()
                && !ExcursionFeet.loadedPath(this, getNavigation().getPath())) getNavigation().stop();
        super.tick();
    }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) { return false; }
    @Override public boolean canEatGrass() { return super.canEatGrass() && !ExcursionTravel.controlsHorse(this); }
    @Override public void setEating(boolean eating) { super.setEating(eating && !ExcursionTravel.controlsHorse(this)); }
    @Override public void setLeashedTo(Entity holder, boolean broadcast) {}
    @Override protected boolean canAddPassenger(Entity passenger) { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public @Nullable Entity changeDimension(DimensionTransition transition) {
        return transition.newLevel() == level() ? super.changeDimension(transition) : null;
    }
    @Override public void setCustomName(@Nullable Component ignored) {
        super.setCustomName(Component.translatable("entity.jobless_reincarnation.caravaggio"));
    }
    @Override public void onAddedToLevel() {
        super.onAddedToLevel();
        ExcursionTravel.horseAdded(this);
    }
    /** Called only after the recovery owner has validated both loaded endpoints and the absence
     * of observers. A horse unexpectedly moved by another mod keeps its original object and UUID. */
    boolean returnSameHorse(ServerLevel destination, Vec3 point) {
        if (!(level() instanceof ServerLevel original) || original.getEntity(getUUID()) != this || !isAlive()) return false;
        ExcursionFeet.stop(this);
        if (original == destination) {
            moveTo(point);
            setDeltaMovement(Vec3.ZERO);
            setOnGround(true);
            return true;
        }
        if (destination.getEntity(getUUID()) != null
                || !net.neoforged.neoforge.common.CommonHooks.onTravelToDimension(this,destination.dimension())) return false;
        Vec3 before = position();
        removeAfterChangingDimensions();
        revive();
        setLevel(destination);
        navigation = createNavigation(destination);
        moveTo(point);
        setDeltaMovement(Vec3.ZERO);
        setOnGround(true);
        if (destination.addFreshEntity(this)) return true;
        revive();
        setLevel(original);
        navigation = createNavigation(original);
        moveTo(before);
        if (!original.addFreshEntity(this)) dev.joblessreincarnation.JoblessReincarnation.LOGGER.error(
                "An external join veto prevented restoration of the existing Caravaggio {}", getUUID());
        return false;
    }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @Override public boolean canFallInLove() { return false; }
    @Override public boolean canMate(Animal other) { return false; }
    @Override public boolean isFood(ItemStack stack) { return false; }
    @Override public boolean isSaddleable() { return false; }
    @Override public void openCustomInventoryScreen(Player player) {}
    @Override public InteractionResult mobInteract(Player player, InteractionHand hand) { return InteractionResult.sidedSuccess(level().isClientSide); }
    @Override public boolean isInvulnerableTo(DamageSource source) { return !source.is(DamageTypes.GENERIC_KILL) || super.isInvulnerableTo(source); }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (pasture != null) tag.putLong("JR_Pasture", pasture.asLong());
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("JR_Pasture")) pasture = BlockPos.of(tag.getLong("JR_Pasture"));
        setTamed(true);
        setVariant(Variant.DARK_BROWN);
        setInvulnerable(true);
        setPersistenceRequired();
        if (!isSaddled()) equipSaddle(Items.SADDLE.getDefaultInstance(), null);
        leader(null);
    }
}
