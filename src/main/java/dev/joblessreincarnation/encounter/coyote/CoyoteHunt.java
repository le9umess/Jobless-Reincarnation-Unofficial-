package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.coyote.CoyoteGroups.Group;
import dev.joblessreincarnation.encounter.coyote.CoyotePack.Kind;
import dev.joblessreincarnation.encounter.coyote.CoyotePack.Order;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity.Motion;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.terrain.CoyoteHabitat;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A pack may attack one real traveller at a time. All references below are IDs or per-tick locals.
 * The two attack vectors are frozen at the beginning of each telegraph and never follow a dodge. */
final class CoyoteHunt {
    @FunctionalInterface
    interface Site {
        boolean safe(ServerLevel world, BlockPos feet);
        default boolean chase(ServerLevel world, BlockPos feet) { return safe(world,feet); }
        default boolean participant(ServerPlayer player) { return true; }
        default boolean wild() { return true; }
    }
    static final Site WILD = new Site() {
        public boolean safe(ServerLevel w, BlockPos feet) { return CoyoteHabitat.safe(w,feet); }
        public boolean chase(ServerLevel w, BlockPos feet) { return CoyoteHabitat.chasing(w,feet); }
    };
    private final Site site;

    CoyoteHunt() { this(WILD); }
    CoyoteHunt(Site site) { this.site = java.util.Objects.requireNonNull(site); }
    boolean safe(ServerLevel world, BlockPos feet) {
        return provoked != null ? site.chase(world,feet) : site.safe(world,feet);
    }

    // A short lived, world-local grudge. Neither player references nor targets go into saved data.
    private UUID provoked, pursuing;
    private int actorId;
    private long struck;
    private static final int CHASE = 40, ALARM_TICKS = 200;

    @Nullable UUID pursuing() { return pursuing; }
    boolean alerted() { return provoked != null; }

    void struck(ServerLevel level, ServerPlayer source, long now) {
        if (!site.wild() || source.level() != level || level.getEntity(source.getUUID()) != source
                || !StoneTreantSpawns.traveler(source)) return;
        provoked = source.getUUID();
        actorId = source.getId();
        struck = Math.max(now,last);
    }

    private void expire(ServerLevel level, long now) {
        if (provoked != null && (now < struck || now - struck >= ALARM_TICKS
                || !(level.getEntity(actorId) instanceof ServerPlayer p)
                || !provoked.equals(p.getUUID()) || !StoneTreantSpawns.traveler(p))) provoked = null;
    }

    private static final double LEASH = 26, SIGHT = 18;
    private static final double RUN = 4.066148 / 20, WALK = 1.426719 / 20;
    private long last = Long.MIN_VALUE, launched, howling;
    private @Nullable Order order;
    private int caller = -1;
    private float highYaw, yaw;
    private boolean airborne, spent;

    static float bearing(Vec3 from, Vec3 to) {
        return (float)Math.toDegrees(Math.atan2(from.x-to.x,to.z-from.z));
    }

    static boolean flank(float high, float low) { return Math.abs(Mth.wrapDegrees(low-high)) >= 60; }

    private boolean allowedRange(BlockPos home, Vec3 point) {
        return inRange(home,point,provoked != null);
    }

    static boolean inRange(BlockPos home, Vec3 point, boolean chase) {
        double reach = chase ? CHASE : LEASH;
        double x = point.x-home.getX()-.5, z = point.z-home.getZ()-.5;
        return x*x+z*z <= reach*reach && Math.abs(point.y-home.getY()) <= 7;
    }

    boolean permitted(ServerLevel world, BlockPos home, AABB area, boolean retreat) {
        if (area.getXsize() > 6 || area.getZsize() > 6) return false;
        for (int x = Mth.floor(area.minX+.00001); x <= Mth.floor(area.maxX-.00001); x++) {
            for (int z = Mth.floor(area.minZ+.00001); z <= Mth.floor(area.maxZ-.00001); z++) {
                var pos = new BlockPos(x,Mth.floor(area.minY),z);
                if (retreat) {
                    if (!inRange(home,pos.getBottomCenter(),true) || !site.chase(world,pos)) return false;
                } else if (!allowedRange(home,pos.getBottomCenter()) || !safe(world,pos)) return false;
            }
        }
        return true;
    }

    private boolean sees(ServerLevel world, PaxCoyoteEntity wolf, ServerPlayer victim) {
        return !wolf.hasEffect(MobEffects.BLINDNESS) && !wolf.isAlliedTo(victim)
                && wolf.distanceToSqr(victim) <= sightSquared()
                && NpcLoadedChunks.ready(world,wolf.getBoundingBox().minmax(victim.getBoundingBox()))
                && wolf.canAttack(victim) && wolf.hasLineOfSight(victim);
    }

    private double sightSquared() { return provoked == null && site.wild() ? SIGHT*SIGHT : CHASE*CHASE; }

    private boolean eligible(ServerLevel world, ServerPlayer victim) {
        return victim.level() == world && site.participant(victim) && StoneTreantSpawns.traveler(victim)
                && world.getEntity(victim.getUUID()) == victim && safe(world,victim.blockPosition());
    }

    /** Absent ranks keep their titles. The closest available witness can spot a traveller in their place. */
    private @Nullable ServerPlayer acquire(ServerLevel world, Group group, PaxCoyoteEntity[] live, int present) {
        if (present == 0) return null;
        UUID locked = group.brain().target();
        int leader = group.brain().leader();
        int eyes = site.wild() && provoked == null && (present & (1 << leader)) != 0 ? 1 << leader : present;
        // An advertised strike always finishes against the original player, even on another hit.
        if (locked == null) locked = provoked;
        double closest = sightSquared();
        ServerPlayer best = null;
        for (var p : world.players()) {
            if (locked != null && !locked.equals(p.getUUID())) continue;
            if (!allowedRange(group.home(),p.position()) || !eligible(world,p)) continue;
            for (int i=0;i<group.members().size();i++) {
                if ((eyes & 1 << i)==0) continue;
                var observer = live[i];
                double d = observer.distanceToSqr(p);
                if (d > closest || !sees(world,observer,p) && (site.wild() || locked != null
                        || !observer.canAttack(p) || observer.isAlliedTo(p))) continue;
                if (d == closest && best != null && best.getUUID().compareTo(p.getUUID()) < 0) continue;
                closest = d;
                best = p;
            }
        }
        return best;
    }

    /** Exposed for collision regression. Vertical and lateral bounds refer to the actual hitbox. */
    static boolean contact(Vec3 feet, float bearing, boolean high, AABB box) {
        var fwd = Vec3.directionFromRotation(0,bearing);
        Vec3 diff = box.getCenter().subtract(feet);
        double x = box.getXsize()/2, z = box.getZsize()/2;
        double forward = diff.x*fwd.x + diff.z*fwd.z;
        double side = diff.x*fwd.z - diff.z*fwd.x;
        double reach = x*Math.abs(fwd.x)+z*Math.abs(fwd.z);
        double halfWidth = x*Math.abs(fwd.z)+z*Math.abs(fwd.x);
        double y = feet.y + (high ? .82 : .29);
        return forward > 0 && forward < 1.20+reach && Math.abs(side) < .28+halfWidth
                && box.minY < y+.18 && box.maxY > y-.18;
    }

    boolean canBite(ServerLevel world, PaxCoyoteEntity wolf, ServerPlayer victim) {
        boolean high = wolf.visualPhase() == Motion.HIGH;
        if (!high && wolf.visualPhase() != Motion.LOW || !eligible(world,victim) || !sees(world,wolf,victim)
                || !contact(wolf.position(),wolf.lockedYaw(),high,victim.getBoundingBox())) return false;
        var a = wolf.position().add(0,high ? .82 : .29,0);
        var b = victim.getBoundingBox().getCenter();
        var point = new Vec3(b.x,Math.clamp(a.y,victim.getY()+.01,victim.getBoundingBox().maxY-.01),b.z);
        return world.clip(new ClipContext(a,point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,wolf))
                .getType() == HitResult.Type.MISS;
    }

    private static boolean mobile(PaxCoyoteEntity wolf,long time) {
        return !wolf.hurtPose(time) && !wolf.isNoAi() && !wolf.isPassenger() && !wolf.isVehicle()
                && !wolf.isInWaterOrBubble() && !wolf.isInLava()
                && wolf.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED) > .001;
    }

    private boolean canWarn(ServerLevel world, PaxCoyoteEntity wolf, ServerPlayer victim, long now) {
        var delta = wolf.position().subtract(victim.position());
        return mobile(wolf,now) && wolf.onGround() && Math.abs(delta.y) <= 1.15
                && delta.horizontalDistanceSqr() <= 3.65*3.65 && sees(world,wolf,victim);
    }

    private static @Nullable PaxCoyoteEntity loaded(ServerLevel w,Group group,int rank) {
        if (rank < 0 || rank >= group.members().size()) return null;
        var id = group.members().get(rank);
        if (group.alive(rank,id) && w.getEntity(id) instanceof PaxCoyoteEntity c && c.isAlive()
                && c.matches(group,rank) && w.isPositionEntityTicking(c.blockPosition())) return c;
        return null;
    }

    void changed(ServerLevel world, Group group) {
        var pack = group.brain();
        if (order != null && pack.target() == null) order = null;
        for (int i=0;i<group.members().size();i++) {
            var wolf = loaded(world,group,i);
            if (wolf == null) continue;
            wolf.alpha(i == pack.leader());
            if (order == null && wolf.getTarget() != null) wolf.setTarget(null);
        }
    }

    void interrupt(Group group, PaxCoyoteEntity member) {
        if (order == null || !member.matches(group,order.slot())) return;
        group.brain().finish(order,true);
        order = null;
        member.setTarget(null);
    }

    void advance(ServerLevel world, Group group, long now) {
        if (last == now) return;
        last = now;
        expire(world,now);
        var brain = group.brain();
        int present = 0, ready = 0, flank = 0;
        var wolves = new PaxCoyoteEntity[group.members().size()];
        for (int i=0;i<group.members().size();i++) {
            var wolf = loaded(world,group,i);
            if (wolf == null || wolf.isNoAi()) continue;
            wolves[i] = wolf;
            wolf.alpha(i == brain.leader());
            wolf.retreating = false;
            if (safe(world,wolf.blockPosition()) && allowedRange(group.home(),wolf.position())
                    && permitted(world,group.home(),wolf.getBoundingBox(),false)) present |= 1<<i;
            else if (site.wild() && provoked == null
                    && permitted(world,group.home(),wolf.getBoundingBox(),true)) wolf.retreating = true;
        }
        ServerPlayer victim = acquire(world,group,wolves,present);
        pursuing = victim == null ? null : victim.getUUID();
        if (victim != null) {
            for (int i=0;i<group.members().size();i++) {
                var wolf = wolves[i];
                if ((present & 1<<i) == 0) continue;
                if (order != null && order.slot() == i && (order.kind() == Kind.WARN_HIGH || order.kind() == Kind.WARN_LOW)) {
                    if (!mobile(wolf,now) || !wolf.onGround() || !sees(world,wolf,victim)
                            || wolf.distanceToSqr(victim) > 6*6) continue;
                } else if (!canWarn(world,wolf,victim,now)) continue;
                ready |= 1<<i;
                // A sidestep after a tell changes the hit, never the already advertised bearing.
                boolean warned = order != null && order.slot() == i && order.kind() == Kind.WARN_LOW;
                if (flank(highYaw,warned ? yaw : bearing(wolf.position(),victim.position()))) flank |= 1<<i;
            }
        }
        var next = brain.tick(now,victim == null ? null : victim.getUUID(),present,ready,flank);
        if (next != null) {
            switch (next.kind()) {
                case CANCEL -> order = null;
                case HOWL -> {
                    caller = next.slot(); howling = now;
                    var leader = wolves[caller];
                    leader.motion(Motion.HOWL);
                    leader.playSound(SoundEvents.WOLF_HOWL,1F,.88F);
                }
                case WARN_HIGH, WARN_LOW -> {
                    var who = wolves[next.slot()];
                    order = next;
                    yaw = bearing(who.position(),victim.position());
                    if (next.kind() == Kind.WARN_HIGH) highYaw = yaw;
                    who.aim(yaw);
                    who.setTarget(victim);
                    who.playSound(SoundEvents.WOLF_GROWL,.85F,next.kind()==Kind.WARN_HIGH ? 1.12F : .75F);
                }
                case HIGH, LOW -> {
                    order = next; launched = now; spent = false; airborne = false;
                }
            }
        }
        if (caller != brain.leader() || now-howling >= 40 || now < howling) caller = -1;
        for (int i=0;i<group.members().size();i++) {
            var wolf = wolves[i];
            if (wolf == null) continue;
            if (order != null && i == order.slot()) {
                if (victim == null || wolf.getTarget()!=victim || !mobile(wolf,now)
                        || !sees(world,wolf,victim) || (present & 1<<i) == 0) {
                    interrupt(group,wolf);
                    if (!wolf.hurtPose(now)) wolf.motion(Motion.IDLE);
                } else execute(world,group,wolf,victim,now);
                continue;
            }
            if (wolf.getTarget() != null) wolf.setTarget(null);
            if (wolf.hurtPose(now)) continue;
            if (i==caller) { wolf.motion(Motion.HOWL); continue; }
            if (!mobile(wolf,now)) { wolf.motion(Motion.IDLE); continue; }
            if (wolf.retreating) {
                moveToward(world,group,wolf,wolf.den(group.home()),null);
            } else if ((present & 1<<i) == 0) wolf.motion(Motion.IDLE);
            else if (victim == null) {
                var pad = wolf.den(group.home());
                moveToward(world,group,wolf,site.wild() ? wolf.idleGoal(pad,now) : pad,null);
            } else {
                var to = victim.position();
                int ordinal = Integer.bitCount(present & ((1 << i)-1));
                // For 5 or 6 guards separate the first pair by at least 90 degrees.
                if (Integer.bitCount(present) >= 5 && ordinal == 1) ordinal=2;
                else if (Integer.bitCount(present) >= 5 && ordinal == 2) ordinal=1;
                double turn = 2 * Math.PI * ((double)ordinal / Math.max(3,Integer.bitCount(present))
                        + Math.floorMod(now,360)/360.0);
                double ring = Integer.bitCount(present & ((1 << i)-1)) < 2 ? 2.55 : 4.1;
                var spot = to.add(Math.sin(turn)*ring,0,Math.cos(turn)*ring);
                if (!allowedRange(group.home(),spot) || wolf.distanceToSqr(victim)>6*6 && i == brain.leader()) spot=to;
                moveToward(world,group,wolf,spot,to);
            }
        }
    }

    private void execute(ServerLevel world, Group group, PaxCoyoteEntity wolf, ServerPlayer victim,long now) {
        var live = order;
        if (live.kind()==Kind.WARN_HIGH || live.kind()==Kind.WARN_LOW) {
            wolf.motion(live.kind()==Kind.WARN_HIGH ? Motion.WARN_HIGH : Motion.WARN_LOW);
            if (wolf.onGround()) wolf.setDeltaMovement(0,wolf.getDeltaMovement().y,0);
            return;
        }
        boolean high = live.kind()==Kind.HIGH;
        long elapsed = now-launched;
        wolf.motion(high ? Motion.HIGH : Motion.LOW);
        if (elapsed == 0) {
            var fwd = Vec3.directionFromRotation(0,yaw);
            var impulse = fwd.scale(high ? .448 : .47);
            if (!safeStep(world,group,wolf,impulse)) { interrupt(group,wolf); return; }
            wolf.setDeltaMovement(impulse.x,high ? .28 : wolf.getDeltaMovement().y,impulse.z);
            wolf.hasImpulse=true;
            return;
        }
        if (high && !wolf.onGround()) airborne = true;
        if (!high && elapsed < 6) {
            var slip = Vec3.directionFromRotation(0,yaw).scale(.43);
            if (!safeStep(world,group,wolf,slip)) { interrupt(group,wolf); return; }
            wolf.setDeltaMovement(slip.x,wolf.getDeltaMovement().y,slip.z);
        }
        if (wolf.horizontalCollision || high && !airborne && elapsed>=2) {
            interrupt(group,wolf);
            return;
        }
        if (!spent && elapsed <= (high ? 9 : 7) && canBite(world,wolf,victim)) {
            spent = true;
            wolf.bite(victim);
            if (order != live) return;
        }
        if (high ? airborne && wolf.onGround() : elapsed >= 8) {
            group.brain().finish(live,false);
            order = null;
            wolf.setTarget(null);
            wolf.motion(Motion.IDLE);
        }
    }

    private boolean safeStep(ServerLevel world, Group group, PaxCoyoteEntity wolf, Vec3 vector) {
        var path = wolf.getBoundingBox().expandTowards(vector);
        if (!NpcLoadedChunks.ready(world,path) || !permitted(world,group.home(),path,wolf.retreating)) return false;
        var at = BlockPos.containing(wolf.position().add(vector.normalize().scale(.67)));
        for (int dy = 0; dy >= -2; dy--) {
            var foot = at.offset(0,dy,0);
            var state = world.getBlockState(foot);
            if (!state.getFluidState().isEmpty()) return false;
            if (state.isFaceSturdy(world,foot,net.minecraft.core.Direction.UP)) return true;
        }
        return false;
    }

    static boolean runFor(double distanceSquared, boolean running) {
        return distanceSquared > (running ? 1 : 2.5*2.5);
    }

    private static void stand(PaxCoyoteEntity wolf, @Nullable Vec3 look) {
        if (look != null) wolf.face(bearing(wolf.position(),look));
        wolf.setDeltaMovement(0,wolf.getDeltaMovement().y,0);
        wolf.motion(Motion.IDLE);
    }

    private void moveToward(ServerLevel world, Group group, PaxCoyoteEntity wolf, Vec3 point, @Nullable Vec3 look) {
        if (!wolf.onGround()) return;
        var delta = point.subtract(wolf.position()).multiply(1,0,1);
        double d = delta.horizontalDistanceSqr();
        if (d <= (look == null ? .03 : 1E-10) || !allowedRange(group.home(),point)) {
            stand(wolf,look);
            return;
        }
        boolean run = look != null && runFor(d,wolf.visualPhase() == Motion.RUN);
        var ahead = delta.normalize();
        double speed = (run ? RUN : WALK) * Math.clamp(wolf.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)/.205,0,1.6);
        for (int sign : new int[]{0,1,-1,2,-2}) {
            var stride = ahead.yRot((float)(sign * Math.PI / 4)).scale(Math.min(speed,Math.sqrt(d)));
            if (wolf.retreating && stride.dot(delta) <= 0) continue;
            if (!safeStep(world,group,wolf,stride)) continue;
            var shifted = wolf.getBoundingBox().move(stride);
            if (!world.noCollision(wolf,shifted) && !world.noCollision(wolf,shifted.move(0,1,0))) continue;
            wolf.face(bearing(Vec3.ZERO,stride));
            wolf.setDeltaMovement(stride.x,wolf.getDeltaMovement().y,stride.z);
            wolf.motion(run ? Motion.RUN : Motion.WALK);
            return;
        }
        stand(wolf,look);
    }
}
