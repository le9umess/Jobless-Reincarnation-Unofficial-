package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.RoaRampartNavigation;
import java.util.EnumSet;
import java.util.Locale;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * An ordinary passer-by in a settlement: one entity type, four roles with two looks each. Not a story character and
 * not a villager, so it never trades, breeds or turns into a zombie villager, and the Buena resident ledger (which
 * accepts only the story classes) never records it. Roa shopkeepers and travellers can offer a private conversation.
 *
 * <p>It is meant to be written into structure templates. The structure places it once, the chunk saves it, and it
 * never despawns, so reloading never adds another. Its {@value #DATA} compound carries the settlement, role, look and
 * slot, which later refills and migrations can key on. The contract for template authors is in
 * {@code docs/designs/townsfolk-entity-interface.md}.
 *
 * <p>It keeps to a small circle around its home (its first supported standing place), strolls rarely and slowly,
 * and never chooses a stroll that touches farmland, crops or a {@link TownsfolkBounds} exclusion zone (Buena's south
 * gate lane and the remembered exam field).
 */
public final class TownsfolkEntity extends PathfinderMob {
    public static final String ID = "townsfolk";
    /** The compound in the entity NBT that template authors write; see the interface document. */
    public static final String DATA = "JR_Townsfolk";
    public static final int FORMAT = 1;
    public static final int MAX_HOME_RADIUS = 8;
    /** A child's size against the 0.6 x 1.8 adult box: about 1.17 blocks tall. */
    public static final float CHILD_SCALE = 0.65F;
    /** Waits between strolls: 4 to 10 seconds of standing. */
    static final int STROLL_PAUSE = 80, STROLL_PAUSE_SPREAD = 120;
    static final double STROLL_SPEED = 0.5;
    static final int RETURN_RETRY_TICKS = 40;
    /** Outside the circle and not back within this many ticks: walk failed, so it is put back home. */
    public static final int STUCK_TELEPORT_TICKS = 400;
    /** Copies of one slot placed at one spot are looked for within this box around a newly loaded passer-by. */
    static final double DUPLICATE_RANGE = 24.0;
    /** How far above or below home still counts as at home. */
    public static final double HOME_HEIGHT = 3.0;
    /** Tallest thing that still counts as floor: a carpet. */
    private static final double FLOOR_COVER = 1.0 / 16.0;

    public enum Role {
        CHILD("child", 4, 4),
        MAN("man", 5, 5),
        WOMAN("woman", 4, 4),
        /** Look a is the travelling merchant, look b the Roa town guard, who mostly holds a post. */
        GUARD_TRAVELER("guard_traveler", 4, 2);

        private final String id;
        private final int radiusA, radiusB;

        Role(String id, int radiusA, int radiusB) {
            this.id = id;
            this.radiusA = radiusA;
            this.radiusB = radiusB;
        }

        public String id() { return id; }
        public int defaultRadius(Variant variant) { return variant == Variant.A ? radiusA : radiusB; }

        @Nullable public static Role byId(String id) {
            for (Role role : values()) if (role.id.equals(id)) return role;
            return null;
        }
    }

    public enum Variant {
        A("a"), B("b");

        private final String id;

        Variant(String id) { this.id = id; }

        public String id() { return id; }

        @Nullable public static Variant byId(String id) {
            for (Variant variant : values()) if (variant.id.equals(id)) return variant;
            return null;
        }
    }

    /** Role and look packed as role * 2 + look: the only thing clients need. */
    private static final EntityDataAccessor<Boolean> ROA = SynchedEntityData.defineId(TownsfolkEntity.class, EntityDataSerializers.BOOLEAN);
    public boolean roaResident() { return entityData.get(ROA); }

    private static final EntityDataAccessor<Byte> LOOK = SynchedEntityData.defineId(TownsfolkEntity.class, EntityDataSerializers.BYTE);

    private String settlement = "";
    @Nullable private UUID settlementInstance;
    private String slot = "";
    /** Where it first entered a level, with the UUID it had then. A copied tag (template, /summon) gets new ones. */
    @Nullable private BlockPos origin;
    @Nullable private UUID originOwner;
    @Nullable private BlockPos home;
    /** -1 means the role's default. */
    private int homeRadius = -1;
    private long nextStroll;
    private int strayTicks;
    private boolean duplicatesChecked;
    private boolean warnedExcludedHome;

    public TownsfolkEntity(EntityType<? extends TownsfolkEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        xpReward = 0;
        if (getNavigation() instanceof GroundPathNavigation ground) {
            // Like the residents: never opens a door itself, but passes one that a player left open.
            ground.setCanOpenDoors(false);
            ground.setCanPassDoors(true);
        }
    }

    @Override protected GroundPathNavigation createNavigation(Level level) {
        return RoaRampartNavigation.create(this, level);
    }

    public static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.2)
                .add(Attributes.FOLLOW_RANGE, 16.0);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(ROA, false);
        builder.define(LOOK, pack(Role.MAN, Variant.A));
    }

    private static byte pack(Role role, Variant variant) { return (byte)(role.ordinal() * 2 + variant.ordinal()); }

    public Role role() {
        int index = entityData.get(LOOK) >> 1;
        return index >= 0 && index < Role.values().length ? Role.values()[index] : Role.MAN;
    }

    public Variant variant() { return (entityData.get(LOOK) & 1) == 0 ? Variant.A : Variant.B; }

    /** Server side; also used by the development command. Changing the role changes the collision box. */
    public void setLook(Role role, Variant variant) {
        entityData.set(LOOK, pack(role, variant));
        refreshDimensions();
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (LOOK.equals(key)) refreshDimensions();
    }

    /** Children are a scaled-down figure; this also scales the collision box, eye height and shadow. */
    @Override public float getAgeScale() { return role() == Role.CHILD ? CHILD_SCALE : 1.0F; }

    public String settlement() { return settlement; }
    public String slot() { return slot; }
    public @Nullable UUID settlementInstance() { return settlementInstance; }
    @Nullable public BlockPos origin() { return origin; }
    /** Server state only. */
    @Nullable public BlockPos home() { return home; }
    public int homeRadius() { return homeRadius >= 0 ? homeRadius : role().defaultRadius(variant()); }

    /** For the development command and tests: an identity like a template slot would give. */
    public void setPlacement(String settlement, String slot, int radius) {
        setPlacement(settlement,null,slot,radius);
    }

    public void setPlacement(String settlement, @Nullable UUID instance, String slot, int radius) {
        this.settlementInstance = instance;
        this.settlement = settlement == null ? "" : settlement;
        entityData.set(ROA, "roa".equals(this.settlement));
        this.slot = slot == null ? "" : slot;
        this.homeRadius = radius < 0 ? -1 : Math.min(radius, MAX_HOME_RADIUS);
    }

    @Override protected Component getTypeName() {
        String key = role() == Role.GUARD_TRAVELER ? (variant() == Variant.A ? "traveler" : "guard") : role().id();
        return Component.translatable("entity." + JoblessReincarnation.MOD_ID + "." + ID + "." + key);
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new ReturnHomeGoal());
        goalSelector.addGoal(2, new StrollGoal());
        goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 6.0F));
        goalSelector.addGoal(4, new RandomLookAroundGoal(this));
    }

    @Override public void onAddedToLevel() {
        super.onAddedToLevel();
        if (!level().isClientSide) recordOrigin();
    }

    /** The first time this UUID enters a level. A tag copied with another UUID's origin and home starts afresh. */
    private void recordOrigin() {
        if (origin != null && getUUID().equals(originOwner)) return;
        if (origin != null) { home = null; settlementInstance = null; }
        origin = blockPosition().immutable();
        originOwner = getUUID();
        duplicatesChecked = false;
    }

    @Override public void tick() {
        if (!level().isClientSide && isAddedToLevel()) {
            if (origin == null || !getUUID().equals(originOwner)) recordOrigin();
            if (!duplicatesChecked) {
                duplicatesChecked = true;
                if (resolveDuplicates()) return;
            }
            if (home == null) anchorWhenStanding();
            guardStray();
            if (NpcDialogues.hasReader(this)) stopWalking();
            Path path = getNavigation().getPath();
            if (path != null && !pathLoaded(path)) stopWalking();
        }
        super.tick();
    }

    /**
     * A second copy of one slot placed at the same spot (a structure placed twice) keeps only the copy with the lower
     * UUID. Copies of a reused template sit at different spots, and a passer-by without a slot is never touched.
     * Returns whether this one was removed.
     */
    private boolean resolveDuplicates() {
        if (slot.isEmpty() || origin == null) return false;
        for (TownsfolkEntity other : level().getEntitiesOfClass(TownsfolkEntity.class, getBoundingBox().inflate(DUPLICATE_RANGE),
                other -> other != this && other.isAlive() && sameSlot(other))) {
            TownsfolkEntity copy = other.getUUID().compareTo(getUUID()) < 0 ? this : other;
            JoblessReincarnation.LOGGER.warn("Townsfolk duplicate removed: settlement={} slot={} origin={} kept={} removed={}",
                    settlement, slot, origin, copy == this ? other.getUUID() : getUUID(), copy.getUUID());
            copy.discard();
            if (copy == this) return true;
        }
        return false;
    }

    /** New slots identify the settlement instance; legacy template placements retain their original position test. */
    public boolean sameSlot(TownsfolkEntity other) {
        return !slot.isEmpty() && slot.equals(other.slot) && settlement.equals(other.settlement)
                && (settlementInstance != null ? settlementInstance.equals(other.settlementInstance)
                    : other.settlementInstance == null && origin != null && origin.equals(other.origin));
    }

    private void anchorWhenStanding() {
        if (!isAlive() || isPassenger() || !legalStandingPlace()) return;
        home = blockPosition().immutable();
        stopWalking();
        nextStroll = level().getGameTime() + STROLL_PAUSE + getRandom().nextInt(STROLL_PAUSE_SPREAD);
    }

    private boolean legalStandingPlace() {
        AABB box = getBoundingBox();
        if (getNavigation() instanceof RoaRampartNavigation nav && nav.blocks(box)) return false;
        if (!level().getWorldBorder().isWithinBounds(box) || !NpcLoadedChunks.ready(level(), box.inflate(0.1))
                || !level().noCollision(this, box)) return false;
        return level().getBlockCollisions(this, box.move(0.0, -0.05, 0.0)).iterator().hasNext();
    }

    /** A passer-by that cannot walk back for {@link #STUCK_TELEPORT_TICKS} is put back home, if home is loaded and free. */
    private void guardStray() {
        if (home == null || isPassenger() || insideHome(position(), 1.5)) { strayTicks = 0; return; }
        if (++strayTicks < STUCK_TELEPORT_TICKS) return;
        strayTicks = 0;
        Vec3 target = Vec3.atBottomCenterOf(home);
        AABB box = getDimensions(getPose()).makeBoundingBox(target);
        if (getNavigation() instanceof RoaRampartNavigation nav && nav.blocks(box)) return;
        if (!NpcLoadedChunks.ready(level(), box.inflate(0.1)) || !level().noCollision(this, box)) return;
        stopWalking();
        moveTo(target.x, target.y, target.z, getYRot(), getXRot());
        setDeltaMovement(Vec3.ZERO);
        resetFallDistance();
        JoblessReincarnation.LOGGER.info("Townsfolk returned home after being stuck: settlement={} slot={} home={}", settlement, slot, home);
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        CompoundTag data = new CompoundTag();
        data.putInt("format", FORMAT);
        data.putString("role", role().id());
        data.putString("variant", variant().id());
        if (!settlement.isEmpty()) data.putString("settlement", settlement);
        if (settlementInstance != null) data.putUUID("settlement_instance",settlementInstance);
        if (!slot.isEmpty()) data.putString("slot", slot);
        if (homeRadius >= 0) data.putInt("home_radius", homeRadius);
        if (origin != null && originOwner != null) {
            data.put("origin", NbtUtils.writeBlockPos(origin));
            data.putUUID("origin_owner", originOwner);
        }
        if (home != null) data.put("home", NbtUtils.writeBlockPos(home));
        tag.put(DATA, data);
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        CompoundTag data = tag.getCompound(DATA);
        Role role = Role.byId(data.getString("role"));
        Variant variant = Variant.byId(data.getString("variant"));
        if (role == null || variant == null)
            JoblessReincarnation.LOGGER.warn("Townsfolk with an unknown role or look ({} / {}), shown as {} / {}",
                    data.getString("role"), data.getString("variant"), role == null ? Role.MAN.id() : role.id(), variant == null ? Variant.A.id() : variant.id());
        setLook(role == null ? Role.MAN : role, variant == null ? Variant.A : variant);
        settlement = data.getString("settlement");
        entityData.set(ROA, "roa".equals(settlement));
        settlementInstance = data.hasUUID("settlement_instance") ? data.getUUID("settlement_instance") : null;
        slot = data.getString("slot");
        homeRadius = data.contains("home_radius", Tag.TAG_ANY_NUMERIC) ? Math.max(0, Math.min(data.getInt("home_radius"), MAX_HOME_RADIUS)) : -1;
        origin = NbtUtils.readBlockPos(data, "origin").orElse(null);
        originOwner = data.hasUUID("origin_owner") ? data.getUUID("origin_owner") : null;
        home = NbtUtils.readBlockPos(data, "home").orElse(null);
        if (home != null && !level().getWorldBorder().isWithinBounds(home)) home = null;
        // A template author may leave these out or copy a live entity: the passer-by is always persistent and protected.
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setInvulnerable(true);
        strayTicks = 0;
        duplicatesChecked = false;
    }

    @Override public boolean removeWhenFarAway(double distanceToClosestPlayer) { return false; }
    @Override public boolean canBeLeashed() { return false; }
    /** Boats and minecarts would carry it off; only a forced ride (the /ride command) is allowed. */
    @Override public boolean startRiding(Entity vehicle, boolean force) { return force && super.startRiding(vehicle, true); }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    /** Like the residents: only /kill and the void can remove it. */
    @Override public boolean isInvulnerableTo(DamageSource source) {
        return !(source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD)) || super.isInvulnerableTo(source);
    }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) { }

    private void stopWalking() {
        getNavigation().stop();
        getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0.0);
        setZza(0.0F);
        setXxa(0.0F);
    }

    /**
     * Inside the home circle, measured horizontally so the steps and slopes in it do not count; more than
     * {@link #HOME_HEIGHT} blocks above or below home (a hole, a roof) counts as outside.
     */
    public boolean insideHome(Vec3 point, double slack) {
        if (home == null || Math.abs(point.y - home.getY()) > HOME_HEIGHT + slack) return false;
        double dx = point.x - (home.getX() + 0.5), dz = point.z - (home.getZ() + 0.5), limit = homeRadius() + slack;
        return dx * dx + dz * dz <= limit * limit;
    }

    private boolean pathLoaded(@Nullable Path path) {
        if (path == null) return false;
        for (int index = path.getNextNodeIndex(); index < path.getNodeCount(); index++) {
            Vec3 pos = path.getEntityPosAtNode(this, index);
            if (!NpcLoadedChunks.ready(level(), getBoundingBox().move(pos.subtract(position())).inflate(0.1))) return false;
        }
        return true;
    }

    /** Open floor on firm ground with head room, not farmland or crops and not in an exclusion zone. */
    private boolean strollSpot(BlockPos feet, TownsfolkBounds.Zones zones) {
        if (zones.excluded(feet)) return false;
        BlockState at = level().getBlockState(feet), head = level().getBlockState(feet.above());
        if (!at.getFluidState().isEmpty() || !head.getFluidState().isEmpty() || at.is(BlockTags.CROPS)) return false;
        VoxelShape atShape = at.getCollisionShape(level(), feet);
        if (!atShape.isEmpty() && atShape.max(Direction.Axis.Y) > FLOOR_COVER) return false;
        if (!head.getCollisionShape(level(), feet.above()).isEmpty()) return false;
        BlockPos below = feet.below();
        BlockState ground = level().getBlockState(below);
        if (ground.is(Blocks.FARMLAND) || ground.is(BlockTags.CROPS) || ground.is(Blocks.MAGMA_BLOCK) || ground.is(Blocks.CACTUS)
                || ground.is(BlockTags.CAMPFIRES) || !ground.getFluidState().isEmpty()) return false;
        if (!atShape.isEmpty()) return true;
        VoxelShape groundShape = ground.getCollisionShape(level(), below);
        return !groundShape.isEmpty() && groundShape.max(Direction.Axis.Y) >= 0.5 && groundShape.max(Direction.Axis.Y) <= 1.0;
    }

    /** Every node inside the circle, on loaded terrain, off farmland and outside the exclusion zones. */
    private boolean strollPath(@Nullable Path path, TownsfolkBounds.Zones zones) {
        if (path == null || !path.canReach() || !pathLoaded(path)) return false;
        for (int index = 0; index < path.getNodeCount(); index++) {
            BlockPos node = path.getNode(index).asBlockPos();
            if (!insideHome(Vec3.atBottomCenterOf(node), 0.0) || zones.excluded(node) || level().getBlockState(node.below()).is(Blocks.FARMLAND))
                return false;
        }
        return true;
    }

    /** Server side: whether this home sits in an exclusion zone, which keeps the passer-by standing. */
    private boolean homeExcluded(TownsfolkBounds.Zones zones) {
        if (home == null || !zones.excluded(home)) return false;
        if (!warnedExcludedHome) {
            warnedExcludedHome = true;
            JoblessReincarnation.LOGGER.warn("Townsfolk home is inside an exclusion zone, so it stands still: settlement={} slot={} home={}",
                    settlement, slot, home);
        }
        return true;
    }

    private final class ReturnHomeGoal extends Goal {
        @Nullable private BlockPos target;
        @Nullable private Path path;
        private long nextAttempt;

        ReturnHomeGoal() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override public boolean canUse() {
            if (home == null || isPassenger() || insideHome(position(), 0.5)) return false;
            long now = level().getGameTime();
            if (now < nextAttempt) return false;
            nextAttempt = now + RETURN_RETRY_TICKS;
            stopWalking();
            target = home;
            if (!level().hasChunkAt(target)) return false;
            path = getNavigation().createPath(target, 0);
            return path != null && path.canReach() && pathLoaded(path);
        }

        @Override public void start() { getNavigation().moveTo(path, 1.0); }

        @Override public boolean canContinueToUse() {
            return target != null && target.equals(home) && !isPassenger() && !getNavigation().isDone()
                    && pathLoaded(getNavigation().getPath());
        }

        @Override public void stop() {
            stopWalking();
            path = null;
            nextAttempt = level().getGameTime() + RETURN_RETRY_TICKS;
        }
    }

    /** A short slow walk to another spot in the circle now and then; the rest of the time it stands and looks about. */
    private final class StrollGoal extends Goal {
        @Nullable private BlockPos target;
        @Nullable private Path path;

        StrollGoal() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override public boolean canUse() {
            if (home == null || isPassenger() || NpcDialogues.hasReader(TownsfolkEntity.this) || !insideHome(position(), 0.5)) return false;
            long now = level().getGameTime();
            if (now < nextStroll) return false;
            nextStroll = now + STROLL_PAUSE + getRandom().nextInt(STROLL_PAUSE_SPREAD);
            int radius = homeRadius();
            if (radius <= 0 || !(level() instanceof ServerLevel server)) return false;
            TownsfolkBounds.Zones zones = TownsfolkBounds.zones(server);
            if (homeExcluded(zones)) return false;
            for (int attempt = 0; attempt < 6; attempt++) {
                BlockPos candidate = home.offset(getRandom().nextInt(2 * radius + 1) - radius, 0, getRandom().nextInt(2 * radius + 1) - radius);
                if (!insideHome(Vec3.atBottomCenterOf(candidate), 0.0) || !level().hasChunkAt(candidate)) continue;
                BlockPos feet = null;
                for (int dy : new int[]{0, 1, -1}) {
                    if (strollSpot(candidate.above(dy), zones)) { feet = candidate.above(dy); break; }
                }
                if (feet == null) continue;
                Path found = getNavigation().createPath(feet, 0);
                if (strollPath(found, zones)) {
                    target = feet;
                    path = found;
                    return true;
                }
            }
            return false;
        }

        @Override public void start() { getNavigation().moveTo(path, STROLL_SPEED); }

        @Override public boolean canContinueToUse() {
            return target != null && home != null && !isPassenger() && insideHome(position(), 0.5)
                    && !getNavigation().isDone() && pathLoaded(getNavigation().getPath());
        }

        @Override public void stop() {
            target = null;
            path = null;
            stopWalking();
        }
    }

    /** For the development command: a short status line. */
    public String describe() {
        return String.format(Locale.ROOT, "%s/%s settlement=%s slot=%s home=%s radius=%d", role().id(), variant().id(),
                settlement.isEmpty() ? "-" : settlement, slot.isEmpty() ? "-" : slot,
                home == null ? "-" : home.toShortString(), homeRadius());
    }
}
