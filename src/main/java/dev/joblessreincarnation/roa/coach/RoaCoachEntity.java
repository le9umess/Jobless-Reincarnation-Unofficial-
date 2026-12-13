package dev.joblessreincarnation.roa.coach;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaStory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import org.jetbrains.annotations.Nullable;

/** One server-driven, non-steerable vehicle per journey. The director owns dialogue, fares and story progress. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaCoachEntity extends Entity {
    public enum Result { RIDING, WAITING, SKIPPED, RESCUED, ARRIVED, INTERRUPTED, INVALID }

    private static final int MAX_POINTS = 8192;
    private static final int BLOCKED_LIMIT = 100;
    private static final int COLD_LIMIT = 600;
    private static final int LANDING_LIMIT = 200;
    private static final int EXIT_LIMIT = 60;
    private static final int RESTORE_GRACE = 40;
    private static final int[] STOP_OFFSETS = {0,3,-6};
    private static final double CRUISE = .36;
    private static final float TURN = 8;
    private static final TicketType<UUID> LANDING = TicketType.create("jr_roa_coach", UUID::compareTo, 80);

    /** World-space wheel height, in travel order. The optional skip stop can precede the final stop. */
    public record Route(List<Vec3> points, int skipIndex) {
        public Route {
            points = List.copyOf(points);
            if (points.size()<2 || points.size()>MAX_POINTS || skipIndex < -1 || skipIndex==0 || skipIndex>=points.size())
                throw new IllegalArgumentException("Invalid coach itinerary or skip stop");
            Vec3 previous = null;
            for (var point : points) {
                if (!(Math.abs(point.x)<30_000_000 && Math.abs(point.z)<30_000_000 && Math.abs(point.y)<2048))
                    throw new IllegalArgumentException("Invalid coach coordinates");
                if (previous!=null && point.subtract(previous).horizontalDistanceSqr()<1.0e-8)
                    throw new IllegalArgumentException("A coach leg needs horizontal travel");
                previous=point;
            }
        }

        float yaw(int leg) {
            Vec3 delta=points.get(leg).subtract(points.get(leg-1));
            return (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        }

        // Permit a step only where the route itself rises. Dirt paths sit 1/16 below a full paving block.
        double ceiling(int leg, Vec3 at) {
            double highest=at.y;
            for (int i=leg-1;i>=0 && points.get(i).closerThan(at,6);i--) highest=Math.max(highest,points.get(i).y);
            for (int i=leg;i<points.size() && points.get(i).closerThan(at,6);i++) highest=Math.max(highest,points.get(i).y);
            return Math.min(at.y+1.0625,Math.ceil(highest));
        }
    }

    private @Nullable UUID ownerId, tripId, companionId;
    private @Nullable Route route;
    private int next, blocked, waiting, coldTicks, orphanTicks;
    private boolean skipRequested;
    private long lastDrive = Long.MIN_VALUE;
    private @Nullable ChunkPos leased;
    private @Nullable Vec3 ownerExit, companionExit;
    private int lerpTicks;
    private Vec3 lerpPoint = Vec3.ZERO;
    private float lerpYaw;

    public RoaCoachEntity(EntityType<? extends RoaCoachEntity> type, Level level) {
        super(type,level);
        setNoGravity(true);
        setInvulnerable(true);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    // A live journey is serialized by ServerPlayer.RootVehicle. A dismounted shell must
    // never become an independently persisted obstacle when the player leaves the chunk.
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean isPickable() { return !isRemoved(); }
    @Override public boolean canRiderInteract() { return true; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean canBeHitByProjectile() { return false; }
    @Override public boolean startRiding(Entity vehicle, boolean force) { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
    @Override public boolean canChangeDimensions(Level from, Level to) { return false; }
    @Override public PushReaction getPistonPushReaction() { return PushReaction.IGNORE; }
    @Override public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(4,0,4); }

    public @Nullable UUID ownerId() { return ownerId; }
    public @Nullable UUID tripId() { return tripId; }
    public @Nullable UUID companionId() { return companionId; }
    public int nextIndex() { return next; }
    boolean occupied() { return hasPassenger(p -> p instanceof ServerPlayer && p.getUUID().equals(ownerId)); }
    public boolean canSkip() { return route!=null && !skipRequested && route.skipIndex()>=next && !isRemoved(); }

    private static UUID vehicleId(UUID owner, UUID trip) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:coach/"+owner+"/"+trip).getBytes(StandardCharsets.UTF_8));
    }

    public boolean matches(ServerPlayer owner, UUID trip) {
        return !isRemoved() && owner.level()==level() && owner.getUUID().equals(ownerId)
                && trip!=null && trip.equals(tripId) && route!=null;
    }

    public static @Nullable RoaCoachEntity find(ServerPlayer owner, UUID trip) {
        if (trip==null) return null;
        if (owner.getVehicle() instanceof RoaCoachEntity coach && coach.matches(owner,trip)) return coach;
        var found = owner.serverLevel().getEntity(vehicleId(owner.getUUID(),trip));
        return found instanceof RoaCoachEntity coach && coach.matches(owner,trip) ? coach : null;
    }

    @Override protected boolean canAddPassenger(Entity rider) {
        return route!=null && rider.isAlive() && !hasPassenger(rider) && !rider.isVehicle()
                && (rider instanceof ServerPlayer && rider.getUUID().equals(ownerId)
                || rider instanceof Mob && rider.getUUID().equals(companionId));
    }

    // Forced boarding (including a restored RootVehicle) bypasses vanilla canAddPassenger.
    @SubscribeEvent
    public static void protectSeats(EntityMountEvent event) {
        if (!(event.getEntityBeingMounted() instanceof RoaCoachEntity coach) || event.getLevel().isClientSide) return;
        if (event.isMounting() && !coach.canAddPassenger(event.getEntityMounting())) event.setCanceled(true);
    }

    static Vec3 seat(Entity passenger, float yaw) {
        double forward = passenger instanceof Player ? -.75 : .75;
        return Vec3.directionFromRotation(0,yaw).scale(forward).add(0,1.3125,0);
    }

    @Override protected Vec3 getPassengerAttachmentPoint(Entity rider, EntityDimensions dimensions, float partialTick) {
        return seat(rider,getYRot());
    }

    @Override protected void positionRider(Entity rider, Entity.MoveFunction move) {
        super.positionRider(rider,move);
        if (rider instanceof Mob) {
            float facing = Mth.wrapDegrees(getYRot()+180);
            rider.setYRot(facing);
            rider.setYHeadRot(facing);
            rider.setYBodyRot(facing);
        }
    }

    public boolean begin(ServerPlayer owner, UUID trip, Route path, @Nullable Entity companion) {
        if (!(level() instanceof ServerLevel world) || trip==null || isAddedToLevel() || isRemoved() || route!=null
                || owner.level()!=world || !owner.isAlive() || owner.isSpectator() || owner.isPassenger() || owner.isVehicle()
                || world.getEntity(vehicleId(owner.getUUID(),trip))!=null) return false;
        if (companion!=null && (!(companion instanceof Mob) || companion.level()!=world || !companion.isAlive()
                || !companion.isAddedToLevel() || companion.isPassenger() || companion.isVehicle())) return false;
        var first=path.points().getFirst();
        var start=CoachGround.fit(world,this,first,path.yaw(1),path.ceiling(1,first),owner,(Mob)companion);
        if (start==null) return false;

        ownerId=owner.getUUID();
        tripId=trip;
        companionId=companion==null ? null : companion.getUUID();
        setUUID(vehicleId(ownerId,tripId));
        route=path;
        next=1;
        moveTo(start.x,start.y,start.z,path.yaw(1),0);
        if (!world.addFreshEntity(this)) return false;
        if (companion!=null && !companion.startRiding(this,true)) {
            discard();
            return false;
        }
        float before=owner.getYRot();
        owner.setYRot(getYRot());
        if (!owner.startRiding(this,true)) {
            owner.setYRot(before);
            if (companion!=null) companion.removeVehicle();
            discard();
            return false;
        }
        if (companion!=null) positionRider(companion);
        world.getChunkSource().move(owner);
        return true;
    }

    private @Nullable Mob companion() {
        for (var rider : getPassengers())
            if (rider instanceof Mob mob && mob.isAlive() && rider.getUUID().equals(companionId)) return mob;
        return null;
    }

    /** The vanilla player save carries the coach, route and escort in RootVehicle. Never spawn a replacement here. */
    public boolean resume(ServerPlayer owner, UUID trip) {
        if (!matches(owner,trip) || !isAddedToLevel() || !owner.isAlive() || owner.isSpectator()
                || companionId!=null && companion()==null) return false;
        if (owner.getVehicle()==this) return true;
        return !owner.isPassenger() && !owner.isVehicle() && owner.distanceToSqr(this)<=36
                && CoachGround.loaded(owner.serverLevel(),position()) && owner.startRiding(this,true);
    }

    public boolean requestSkip(ServerPlayer owner, UUID trip) {
        if (!matches(owner,trip) || owner.getVehicle()!=this || !canSkip()
                || companionId!=null && companion()==null) return false;
        skipRequested=true;
        waiting=0;
        return true;
    }

    /** One active server tick. Dialogue pauses and repeated calls never spend the obstruction budget. */
    public Result drive(ServerPlayer owner, UUID trip, boolean advance) {
        if (!matches(owner,trip) || !isAddedToLevel()) return Result.INVALID;
        var world=owner.serverLevel();
        if (!owner.isAlive() || owner.getVehicle()!=this || companionId!=null && companion()==null) {
            releaseTicket();
            return Result.INTERRUPTED;
        }
        if (!advance) {
            releaseTicket();
            return Result.WAITING;
        }
        if (lastDrive==world.getGameTime()) return Result.WAITING;
        lastDrive=world.getGameTime();
        if (next>=route.points().size()) {
            if (leave(owner,false)) return Result.ARRIVED;
            return ++waiting>=EXIT_LIMIT ? interrupt(owner) : Result.WAITING;
        }
        if (skipRequested || blocked>=BLOCKED_LIMIT) return jumpToStop(owner);
        return follow(owner);
    }

    private Result follow(ServerPlayer owner) {
        var world=owner.serverLevel();
        var goal=route.points().get(next);
        var from=route.points().get(next-1);
        float yaw=route.yaw(next);
        float turn=Mth.wrapDegrees(yaw-getYRot());
        float rotation=Mth.clamp(turn,-TURN,TURN);
        double left=goal.subtract(position()).horizontalDistance();
        double speed=Math.min(CRUISE,.09+.05*position().distanceTo(route.points().getLast()));
        double distance=Math.abs(turn)>TURN ? 0 : Math.min(speed,left);
        double leg=goal.subtract(from).horizontalDistance();
        double before=Math.clamp(1-left/leg,0,1);
        double after=Math.clamp(1-(left-distance)/leg,0,1);
        // A fallback stop may be a few blocks before the nominated stop. Continue from
        // the actual wheels, never snap to the nominal waypoint at the next tick.
        Vec3 resting = position();
        // Subdivide the swing of the long horse nose as well as the travel of the wheels.
        int slices=Math.max(1,Mth.ceil((distance+Math.abs(Math.toRadians(rotation))*5.1)/.15));
        Vec3 end=position();
        for (int i=1;i<=slices;i++) {
            double t=(double)i/slices;
            var projected=left<=1.0e-8 ? goal : resting.lerp(goal,t*distance/left);
            double grade=Mth.lerp(Mth.lerp(t,before,after),from.y,goal.y);
            var nominal=new Vec3(projected.x,grade,projected.z);
            if (!CoachGround.loaded(world,nominal)) return waitForGround(owner,nominal);
            var fit=CoachGround.fit(world,this,nominal,getYRot()+rotation*(float)t,route.ceiling(next,nominal),owner,companion());
            if (fit==null || Math.abs(fit.y-end.y)>1.0625) return stalled();
            end=fit;
        }
        releaseTicket();
        blocked=coldTicks=0;
        setYRot(Mth.wrapDegrees(getYRot()+rotation));
        setPos(end);
        for (var rider : getPassengers()) positionRider(rider);
        if (distance>=left) next++;
        return Result.RIDING;
    }

    private Result stalled() {
        ++blocked;
        return Result.WAITING;
    }

    private Result waitForGround(ServerPlayer owner, Vec3 point) {
        // Slow disk or generation is not evidence of a physically blocked road.
        if (++coldTicks>=COLD_LIMIT) return interrupt(owner);
        hold(owner.serverLevel(),point);
        return Result.WAITING;
    }

    private Result jumpToStop(ServerPlayer owner) {
        int target=route.skipIndex()>=next ? route.skipIndex() : route.points().size()-1;
        var point=route.points().get(target);
        var world=owner.serverLevel();
        if (!CoachGround.loaded(world,point)) return waitForGround(owner,point);
        coldTicks=0;
        int heading=Math.min(target+1,route.points().size()-1);
        float yaw=route.yaw(heading);
        var forward=Vec3.directionFromRotation(0,yaw);
        Vec3 landing=null;
        for (int offset : STOP_OFFSETS) {
            if (offset>0 && target<route.points().size()-1 && point.distanceTo(route.points().get(target+1))<=offset) continue;
            Vec3 candidate=point.add(forward.scale(offset));
            landing=CoachGround.fit(world,this,candidate,yaw,route.ceiling(heading,candidate),owner,companion());
            if (landing!=null) break;
        }
        if (landing==null) {
            if (++waiting>=LANDING_LIMIT) return interrupt(owner);
            hold(world,point);
            return Result.WAITING;
        }

        var result=skipRequested ? Result.SKIPPED : Result.RESCUED;
        // Small corrections turn the rider with client interpolation. Far jumps snap in
        // lerpTo, so apply the missing turn here while preserving the player's view offset.
        float turn=snapsTo(landing,yaw) ? Mth.wrapDegrees(yaw-getYRot()) : 0;
        float view=owner.getYRot()+turn;
        // The tracker still owns its previous position base. An unsolicited absolute packet
        // before its short relative delta would apply that delta twice on the rider's client.
        boolean longJump=Math.abs(landing.x-getX())>9 || Math.abs(landing.z-getZ())>9;
        setYRot(yaw);
        teleportTo(landing.x,landing.y,landing.z);
        for (var rider : getPassengers()) positionRider(rider);
        if (longJump) owner.connection.send(new ClientboundTeleportEntityPacket(this));
        owner.connection.teleport(owner.getX(),owner.getY(),owner.getZ(),view,owner.getXRot());
        world.getChunkSource().move(owner);
        next=target+1;
        blocked=waiting=0;
        skipRequested=false;
        releaseTicket();
        return result;
    }

    private boolean snapsTo(Vec3 point, float yaw) {
        return position().distanceToSqr(point)>64 || Math.abs(Mth.wrapDegrees(yaw-getYRot()))>45;
    }

    /** One expiring local lease, even when the distance skipped spans many regions. */
    private void hold(ServerLevel world, Vec3 point) {
        var at=new ChunkPos(BlockPos.containing(point));
        if (!at.equals(leased)) {
            releaseTicket();
            leased=at;
        }
        world.getChunkSource().addRegionTicket(LANDING,at,3,getUUID(),false);
    }

    private void releaseTicket() {
        if (leased!=null && level() instanceof ServerLevel world) {
            world.getChunkSource().removeRegionTicket(LANDING,leased,3,getUUID(),false);
            leased=null;
        }
    }

    @Override public void onRemovedFromLevel() {
        releaseTicket();
        super.onRemovedFromLevel();
    }

    @Override public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        var planned=passenger instanceof Player ? ownerExit : companionExit;
        if (planned!=null) return planned;
        if (level() instanceof ServerLevel world && !isRemoved()) {
            var safe=CoachGround.exit(world,this,passenger,null);
            if (safe==null) safe=CoachGround.nearbyExit(world,this,passenger,null);
            if (safe!=null) return safe;
        }
        // If the whole neighbourhood was edited away, do not teleport into an unverified block.
        return passenger.position();
    }

    public boolean cancel(ServerPlayer owner, UUID trip) {
        if (!matches(owner,trip)) return false;
        interrupt(owner);
        return isRemoved();
    }

    private Result interrupt(ServerPlayer owner) {
        releaseTicket();
        if (!leave(owner,true)) retire();
        return Result.INTERRUPTED;
    }

    private boolean leave(ServerPlayer owner, boolean recovery) {
        var world=owner.serverLevel();
        var escort=companion();
        try {
            if (owner.getVehicle()==this) {
                ownerExit=recovery ? CoachGround.nearbyExit(world,this,owner,null) : CoachGround.exit(world,this,owner,null);
                if (ownerExit==null) return false;
            }
            AABB reserved=ownerExit==null ? null : owner.getDimensions(Pose.STANDING).makeBoundingBox(ownerExit);
            if (escort!=null) {
                companionExit=recovery ? CoachGround.nearbyExit(world,this,escort,reserved) : CoachGround.exit(world,this,escort,reserved);
                if (companionExit==null) return false;
                escort.stopRiding();
                if (escort.getVehicle()==this) return false;
                escort.resetFallDistance();
            }
            if (owner.getVehicle()==this) {
                owner.stopRiding();
                if (owner.getVehicle()==this) {
                    if (escort!=null) escort.startRiding(this,true);
                    return false;
                }
                owner.resetFallDistance();
                owner.teleportTo(owner.getX(),owner.getY(),owner.getZ());
            }
            releaseTicket();
            discard();
            return true;
        } finally {
            ownerExit=null;
            companionExit=null;
        }
    }

    private void retire() {
        var escort=companion();
        releaseTicket();
        ejectPassengers();
        if (escort instanceof RoaActor actor && !actor.isPassenger() && actor.inCoach()) actor.discard();
        discard();
    }

    private void checkOwner(ServerLevel world) {
        var rider=ownerId==null ? null : world.getEntity(ownerId);
        if (rider instanceof ServerPlayer player && player.isAlive() && player.getVehicle()==this
                && RoaStory.read(player).ride().filter(ride -> ride.id().equals(tripId)).isPresent()) {
            orphanTicks=0;
            return;
        }
        // On login vanilla adds the saved root and the companion before reattaching the player.
        if (++orphanTicks>=RESTORE_GRACE) retire();
    }

    @Override public void tick() {
        super.tick();
        if (level() instanceof ServerLevel world && !isRemoved()) checkOwner(world);
        if (level().isClientSide && lerpTicks>0) {
            float oldYaw=getYRot();
            lerpPositionAndRotationStep(lerpTicks--,lerpPoint.x,lerpPoint.y,lerpPoint.z,lerpYaw,0);
            float delta=Mth.wrapDegrees(getYRot()-oldYaw);
            for (var rider : getPassengers()) if (rider instanceof Player player && player.isLocalPlayer()) {
                player.setYRot(player.getYRot()+delta);
                player.yRotO+=delta;
            }
        }
    }

    @Override public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        lerpPoint=new Vec3(x,y,z);
        lerpYaw=yaw;
        if (snapsTo(lerpPoint,yaw)) {
            lerpTicks=0;
            moveTo(x,y,z,yaw,pitch);
        } else lerpTicks=Math.max(1,steps);
    }

    @Override public double lerpTargetX() { return lerpTicks>0 ? lerpPoint.x : super.lerpTargetX(); }
    @Override public double lerpTargetY() { return lerpTicks>0 ? lerpPoint.y : super.lerpTargetY(); }
    @Override public double lerpTargetZ() { return lerpTicks>0 ? lerpPoint.z : super.lerpTargetZ(); }
    @Override public float lerpTargetYRot() { return lerpTicks>0 ? lerpYaw : super.lerpTargetYRot(); }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        if (route==null) return;
        tag.putInt("CoachFormat",1);
        tag.putUUID("Owner",ownerId);
        tag.putUUID("Trip",tripId);
        if (companionId!=null) tag.putUUID("Escort",companionId);
        tag.putInt("Next",next);
        tag.putInt("SkipIndex",route.skipIndex());
        tag.putBoolean("SkipRequested",skipRequested);
        tag.putInt("Blocked",blocked);
        tag.putInt("LandingTicks",waiting);
        tag.putInt("ColdTicks",coldTicks);
        var list=new ListTag();
        for (var p : route.points()) list.add(newDoubleList(p.x,p.y,p.z));
        tag.put("Route",list);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.getInt("CoachFormat")!=1 || !tag.hasUUID("Owner") || !tag.hasUUID("Trip")) return;
        var list=tag.getList("Route",Tag.TAG_LIST);
        if (list.size()>MAX_POINTS || !tag.contains("Next",Tag.TAG_INT) || !tag.contains("SkipIndex",Tag.TAG_INT)) return;
        var points=new ArrayList<Vec3>(list.size());
        for (int i=0;i<list.size();i++) {
            var p=list.getList(i);
            if (p.size()!=3 || p.getElementType()!=Tag.TAG_DOUBLE) return;
            points.add(new Vec3(p.getDouble(0),p.getDouble(1),p.getDouble(2)));
        }
        int cursor=tag.getInt("Next");
        if (cursor<1 || cursor>points.size() || tag.contains("Escort") && !tag.hasUUID("Escort")) return;
        var owner=tag.getUUID("Owner");
        var trip=tag.getUUID("Trip");
        if (!vehicleId(owner,trip).equals(getUUID())) return;
        try {
            route=new Route(points,tag.getInt("SkipIndex"));
        } catch (IllegalArgumentException invalid) {
            return;
        }
        ownerId=owner;
        tripId=trip;
        companionId=tag.hasUUID("Escort") ? tag.getUUID("Escort") : null;
        next=cursor;
        skipRequested=tag.getBoolean("SkipRequested") && route.skipIndex()>=next;
        blocked=Mth.clamp(tag.getInt("Blocked"),0,BLOCKED_LIMIT);
        waiting=Mth.clamp(tag.getInt("LandingTicks"),0,LANDING_LIMIT);
        coldTicks=Mth.clamp(tag.getInt("ColdTicks"),0,COLD_LIMIT);
    }
}
