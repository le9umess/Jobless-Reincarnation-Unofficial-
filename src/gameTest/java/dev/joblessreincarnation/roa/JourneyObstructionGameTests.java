package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Synchronous geometry and order checks plus separate real-tick leases. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyObstructionGameTests {
    private JourneyObstructionGameTests() {}

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void seatedApproachRejectsOnlyTheSweptDiagonalAcrossAVisitor(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var pair = f.party();
            var level = f.level();
            var player = f.player();
            var start = f.at();
            var goal = start.east().south();
            var fire = goal.east().north(2);
            var guide = goal.north(4);
            var stove = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth");
            h.assertTrue(level.setBlock(fire, stove.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, false), 2),
                    "Place the cold hearth off the diagonal");
            var centre = start.getBottomCenter();
            var from = centre.add(-.48, 0, .03);
            var visitor = centre.add(-.76, 0, .78);
            player.moveTo(visitor);
            h.assertTrue(pair.settle(guide, start, false), "Both original actors fit");
            var girl = pair.eris();
            girl.moveTo(from);
            girl.setOnGround(true);
            var to = goal.getBottomCenter();
            for (var cell : List.of(start, start.east(), start.south(), goal))
                h.assertTrue(JourneyParty.safe(level, girl, cell), "Every centred footprint is clear: " + cell);
            var body = girl.getBoundingBox();
            h.assertTrue(!JourneyParty.occupiedSeat(level, girl, goal) && !body.intersects(player.getBoundingBox())
                    && body.move(to.subtract(from).scale(.18)).intersects(player.getBoundingBox()),
                    "Only motion from the off-centre feet clips the visitor");
            long now = level.getGameTime();
            var viewers = List.of(player);
            h.assertTrue(!pair.settle(guide, goal, true, player, fire) && pair.tickAt(viewers, now)
                    && !pair.stalled(now) && pair.blockedByOccupant(now, true) == null
                    && player.position().equals(visitor) && girl.position().equals(from), "Not an occupied seat");
            var move = girl.getMoveControl();
            h.assertFalse(move.hasWanted() && move.getWantedX() == to.x && move.getWantedZ() == to.z,
                    "A seated order must not steer the first stride through the visitor");

            // Cancel the unused route, then repeat the very same order without the visitor in the sweep.
            player.moveTo(start.west(3).getBottomCenter());
            pair.settle(guide, start, true, player, fire);
            h.assertTrue(!pair.settle(guide, goal, true, player, fire) && pair.tickAt(viewers, now + 1)
                    && move.hasWanted() && move.getWantedX() == to.x && move.getWantedZ() == to.z,
                    "The unobstructed seated diagonal still uses the short step");
        });
    }

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void obliquePlayerInGuideLaneIsNotAPlacementFailure(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var pair=f.party();
            var start=f.at().north(2);
            var cover=f.at().east(2).south(3);
            var end=f.at().east(5).south(3);
            var viewers=List.of(f.player());
            long t=f.level().getGameTime();
            h.assertTrue(pair.settle(start,end,false), "Setup before the bend");
            var guide=pair.guide();
            var eris=pair.eris();
            // Relative positions of the pass obstruction, with the forward station shortened to fit the pad.
            guide.moveTo(f.at().getBottomCenter().add(-.411406884188,0,-2.4292802473));
            guide.setOnGround(true);
            f.player().moveTo(f.at().getBottomCenter().add(.3234573511,0,-.7982380861));
            var held=f.player().position();
            var from=guide.position();
            h.assertTrue(!pair.settle(cover,end,false,f.player()) && pair.tickAt(viewers,t+140)
                    && guide.position().equals(from), "No early correction through a player");
            h.assertTrue(pair.blockedByOccupant(t+179)==null && pair.blockedByOccupant(t+180)==guide,
                    "Only the guide is stalled behind the player");
            pair.alertedAt(eris,t+180);
            pair.alertedAt(t+180);
            h.assertTrue(pair.tickAt(viewers,t+390) && guide.position().equals(from),
                    "A query, wrong actor, or generic notice cannot authorize an occupant correction");
            pair.alertedAt(guide,t+390);
            h.assertTrue(pair.tickAt(viewers,t+589) && !pair.settle(cover,end,false,f.player())
                    && guide.position().equals(from), "No early arrival at +199");
            h.assertTrue(pair.tickAt(viewers,t+590) && pair.settle(cover,end,false,f.player())
                    && guide.position().equals(cover.getBottomCenter()) && pair.guide()==guide && pair.eris()==eris
                    && f.player().position().equals(held), "Same pair, exact seat, no player motion");
        });
    }

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void onlyLiveObstaclesOnAnOtherwiseUsableLaneCount(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var pair=f.party();
            var w=f.level();
            var from=f.at().west(4).north(2);
            var goal=from.east(8);
            var guide=f.at().south(3);
            var p=from.east(2);
            var wall=from.east(5);
            var pig=EntityType.PIG.create(w);
            var viewers=List.of(f.player());
            long now=w.getGameTime()+180;
            h.assertTrue(pair.settle(guide,from,false) && !pair.settle(guide,goal,false), "Two stops");
            try {
                pig.moveTo(p.getBottomCenter());
                h.assertTrue(w.addFreshEntity(pig) && pair.blockedByOccupant(now)==pair.eris(), "Live obstruction");
                w.setBlock(wall,Blocks.STONE.defaultBlockState(),2);
                w.setBlock(wall.above(),Blocks.STONE.defaultBlockState(),2);
                h.assertTrue(pair.blockedByOccupant(now)==null, "Pig hid a wall");
                w.setBlock(wall.above(),Blocks.AIR.defaultBlockState(),2);
                w.setBlock(wall,Blocks.WATER.defaultBlockState(),2);
                h.assertTrue(pair.blockedByOccupant(now)==null, "Pig hid liquid");
                w.setBlock(wall,Blocks.AIR.defaultBlockState(),2);
                w.setBlock(goal.below(),Blocks.AIR.defaultBlockState(),2);
                h.assertTrue(pair.blockedByOccupant(now)==null, "Missing target support");
                w.setBlock(goal.below(),Blocks.STONE.defaultBlockState(),2);
                pair.alertedAt(pair.eris(),now);
                pig.moveTo(goal.getBottomCenter());
                h.assertTrue(pair.tickAt(viewers,now+200) && pair.eris().blockPosition().equals(from),
                        "An expired warning cannot authorize an occupied destination");
                pig.moveTo(p.getBottomCenter());
                for (var block:List.of(Blocks.AIR,Blocks.MAGMA_BLOCK,Blocks.WATER)) {
                    w.setBlock(goal.below(),block.defaultBlockState(),2);
                    h.assertTrue(pair.tickAt(viewers,++now+200) && pair.eris().blockPosition().equals(from),
                            "Unsafe target support: "+block);
                }
                w.setBlock(goal.below(),Blocks.STONE.defaultBlockState(),2);
                w.setBlock(goal,Blocks.WATER.defaultBlockState(),2);
                h.assertTrue(pair.tickAt(viewers,++now+200) && pair.eris().blockPosition().equals(from), "Wet destination");
                w.setBlock(goal,Blocks.AIR.defaultBlockState(),2);
                h.assertTrue(pair.tickAt(viewers,++now+200) && pair.eris().position().equals(goal.getBottomCenter())
                        && pig.position().equals(p.getBottomCenter()), "Use the restored goal without moving the blocker");
            } finally {
                if (pig!=null) pig.discard();
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void aChangedOrderAndColdTerrainCannotInheritARelease(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var w=f.level();
            long t=w.getGameTime();
            var viewers=List.of(f.player());
            var pair=f.party();
            var left=f.at().west(3);
            var guide=f.at().north(3);
            var end=f.at().east(3);
            h.assertTrue(pair.settle(guide,left,false) && !pair.settle(guide,end,false),"Setup");
            pair.alertedAt(pair.eris(),t+180);
            h.assertFalse(pair.settle(guide,end.east(),false),"New fixed seat");
            h.assertTrue(pair.tickAt(viewers,t+380) && pair.eris().blockPosition().equals(left)
                    && pair.blockedByOccupant(t+380)==pair.eris(),"Stale warning armed another seat");
            var cold=f.at().east(26_000_000);
            var source=w.getChunkSource();
            int before=source.getLoadedChunksCount();
            h.assertTrue(source.getChunkNow(cold.getX()>>4,cold.getZ()>>4)==null && !pair.settle(guide,cold,false),
                    "Expected a cold distant target");
            h.assertTrue(pair.blockedByOccupant(t+400)==null,"Cold seat diagnosed as an occupant");
            pair.alertedAt(t+400);
            h.assertTrue(pair.tickAt(viewers,t+600) && pair.eris().blockPosition().equals(left)
                    && source.getLoadedChunksCount()==before && source.getChunkNow(cold.getX()>>4,cold.getZ()>>4)==null,
                    "An alert loaded or used a cold destination");
        });
    }

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void planningMayDescendThreeButStillClimbsOnlyOne(GameTestHelper h) {
        var p=BlockPos.ZERO;
        for (int dy=-5;dy<=4;dy++)
            h.assertTrue(JourneyParty.walkableRise(p,p.east().above(dy))==(dy>=-3 && dy<=1),
                    "Wrong descent/step height "+dy);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyFollowClock", timeoutTicks = 3000)
    public static void rejectedSecondSpawnWaitsThenRealStallReturnsBehindTheOwner(GameTestHelper h) {
        new Road(h,false).start();
    }

    @GameTest(template = "empty", batch = "journeyRallyClock", timeoutTicks = 3000)
    public static void visibleDistantGuideFirstRalliesThenWalksToTheExactStop(GameTestHelper h) {
        new Road(h,true).start();
    }

    @GameTest(template = "empty", batch = "journeyHiddenLease", timeoutTicks = 3000)
    public static void hiddenOriginalsReleaseTheirRealUuidsWithoutReloadingTheOldPad(GameTestHelper h) {
        new Road(h,true,true).start();
    }

    @GameTest(template = "empty", batch = "journeyQuarryDetour", timeoutTicks = 3000)
    public static void erisWalksAroundTheStationaryQuarryVisitorBeforeAWarning(GameTestHelper h) {
        new QuarryApproach(h).start();
    }

    /** Keep the last few steps of the trial's approach on the same flat pad. Neither
     * player input nor the clock is simulated once the fixed marker has been issued. */
    private static final class QuarryApproach {
        private final Road pad;
        private final BlockPos guide, start, goal;
        private final Vec3 visitor;
        private Vec3 previous;
        private int moves, stable;

        QuarryApproach(GameTestHelper h) {
            pad = new Road(h, false);
            guide = pad.at.west();
            start = guide.west(2).south(3);
            goal = guide.east(4);
            // Actual visitor (8229.219287,84,-3223.664586), relative to the guide at 8229.5 / -3225.5.
            visitor = guide.getBottomCenter().add(-.28071289442, 0, 1.83541385418);
        }

        void start() {
            pad.start(5, this::observe);
        }

        private void prepare() throws Exception {
            for (var cell : BlockPos.betweenClosed(pad.at.offset(-6,-1,-6), pad.at.offset(6,-1,6))) pad.block(cell);
            pad.owner = new Visitor(pad.level, guide.south(2));
            pad.peer = new Visitor(pad.level, pad.at.north(5));
            pad.owner.p.stand(visitor, 0);
            pad.lease = MigurdVisitAdmission.open(pad.level, pad.atlas, pad.owner.p, pad.peer.p, MigurdProgress.Step.GATE);
            var party = pad.party = new JourneyParty(pad.level);
            pad.h.assertTrue(party.settle(guide, start, false, pad.owner.p), "Stage the same standing pair");
            pad.actor = party.guide();
            pad.partner = party.eris();
            pad.age = pad.actor.tickCount;
            pad.partnerAge = pad.partner.tickCount;
            previous = pad.partner.position();
            pad.began = pad.last = pad.level.getGameTime();
            pad.h.assertTrue(JourneyParty.safe(pad.level, pad.partner, goal)
                    && JourneyParty.occupiedSeat(pad.level, pad.partner, start.east().north())
                    && !party.settle(guide, goal, false, pad.owner.p), "Player blocks the next step, not the stop");
        }

        private void observe() {
            if (pad.closed) return;
            try {
                var h = pad.h;
                var level = pad.level;
                if (pad.party == null) {
                    h.assertTrue(h.getTick() < 2100, "Quarry pad did not warm up");
                    if (level.areEntitiesLoaded(new ChunkPos(pad.at).toLong()) && level.isPositionEntityTicking(pad.at)
                            && NpcLoadedChunks.ready(level, new AABB(pad.at).inflate(48,0,48))) prepare();
                    return;
                }
                long now = level.getGameTime();
                var girl = pad.partner;
                var player = pad.owner.p;
                var pair = pad.party;
                double vertical = girl.getDeltaMovement().y;
                String info = " elapsed=" + (now-pad.began) + " feet=" + girl.position()
                        + " stable=" + stable + " grounded=" + girl.onGround() + "/" + pad.actor.onGround()
                        + " dy=" + vertical + "/" + pad.actor.getDeltaMovement().y;
                h.assertTrue(now == ++pad.last && girl.tickCount == ++pad.partnerAge && pad.actor.tickCount == ++pad.age
                        && pair.tick(List.of(player)) && pair.guide() == pad.actor && pair.eris() == girl,
                        "Both original actors must tick" + info);
                var feet = girl.position();
                double step = feet.distanceTo(previous);
                h.assertTrue(player.position().distanceToSqr(visitor) < 1e-8
                        && pad.actor.position().equals(guide.getBottomCenter()) && step < .85
                        && feet.y == goal.getY() && level.noCollision(girl)
                        && !girl.getBoundingBox().intersects(player.getBoundingBox())
                        && !girl.getBoundingBox().intersects(pad.actor.getBoundingBox()), "No push, cut or rescue" + info);
                if (step > .005) moves++;
                previous = feet;
                h.assertTrue(!pair.stalled(now) && player.notices(Road.NOTICE) == 0 && now-pad.began < 140,
                        "Walk around the visitor before the warning or recovery" + info);
                if (pair.settle(guide, goal, false, player)) {
                    h.assertTrue(moves >= 5 && girl.onGround() && feet.equals(goal.getBottomCenter()),
                            "Reach the original quarry marker by walking" + info);
                    if (stable == 0 && vertical < 0)
                        h.assertTrue(girl.getDeltaMovement().y == vertical,
                                "Centring erased the next floor probe" + info + " after=" + girl.getDeltaMovement().y);
                    if (++stable == 8) pad.finish();
                } else h.assertTrue(stable == 0, "Lost the marker after arrival" + info);
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Quarry approach: " + e.getMessage(), e);
            }
        }
    }

    @GameTest(template = "empty", batch = "journeyObstruction")
    public static void closedSidesAndAnOccupiedFinalMarkerCannotBeBypassed(GameTestHelper h) throws Exception {
        JourneyPartyGameTests.check(h, f -> {
            var pair = f.party();
            var start = f.at().west();
            var guide = f.at().north(3);
            var goal = f.at().east(3);
            var viewers = List.of(f.player());
            long t = f.level().getGameTime();
            for (var side : List.of(Direction.NORTH, Direction.SOUTH, Direction.WEST))
                for (int y=0; y<3; y++) f.level().setBlock(start.relative(side).above(y), Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(pair.settle(guide, start, false) && !pair.settle(guide, goal, false), "One-cell exit");
            var girl = pair.eris();
            h.assertTrue(pair.tickAt(viewers,t) && pair.tickAt(viewers,t+180)
                    && pair.blockedByOccupant(t+180)==girl && girl.position().equals(start.getBottomCenter())
                    && !girl.getMoveControl().hasWanted(), "A visitor seals the only exit");
            f.player().moveTo(goal.getBottomCenter());
            h.assertTrue(pair.blockedByOccupant(t+180)==girl, "An occupied destination still requires a warning");
            pair.alertedAt(girl,t+180);
            h.assertTrue(pair.tickAt(viewers,t+380) && !pair.settle(guide,goal,false)
                    && girl.position().equals(start.getBottomCenter()) && !girl.getMoveControl().hasWanted()
                    && f.player().position().equals(goal.getBottomCenter()), "Never walk or snap onto the visitor");
        });
    }

    // Like JourneyDirectorGameTests.RoadClock, run with an isolated admission and
    // registered in-memory players. Only these GameTests ticket their staging pads.
    private static final class Road implements GameTestListener {
        private static final TicketType<UUID> PAD=TicketType.create("jr_test_road_lane", UUID::compareTo, 2800);
        private static final String NOTICE="message.jobless_reincarnation.migurd.npc_unstuck_tp";
        private final GameTestHelper h;
        private final ServerLevel level;
        private final boolean far, hide;
        private final DemonAtlas atlas;
        private final BlockPos at, source, second, target;
        private final UUID ticket=UUID.randomUUID();
        private final List<ChunkPos> held=new ArrayList<>();
        private final List<BlockPos> blocks=new ArrayList<>();
        private final List<EntityJoinLevelEvent> attempts=new ArrayList<>();
        private final Consumer<EntityJoinLevelEvent> veto=this::reject;
        private Visitor owner, peer;
        private MigurdVisitAdmission.Scope lease;
        private JourneyParty party;
        private Mob actor;
        private RoaActor partner;
        private long began, ordered, visible=-1, last;
        private int age, partnerAge;
        private boolean listening, rallied, closed;

        Road(GameTestHelper h,boolean far) { this(h,far,false); }

        Road(GameTestHelper h,boolean far,boolean hide) {
            this.h=h;
            this.far=far;
            this.hide=hide;
            level=h.getLevel();
            h.assertTrue(level.getServer() instanceof GameTestServer && level==level.getServer().overworld(),
                    "Detached GameTest lease only");
            atlas=new DemonAtlas(level.getSeed());
            var mark=atlas.marks().get(4);
            at=new ChunkPos(mark.x()>>4,mark.z()>>4).getMiddleBlockPosition(220);
            source=at.west(hide ? 768 : far ? 80 : 5);
            second=hide ? source.east(2) : far ? at.east(2).north(2) : at.east(2).south(2);
            target=at.east(5).south(2);
        }

        private int radius = 3;

        void start() { start(3, this::observe); }

        void start(int radius, Runnable observer) {
            this.radius = radius;
            h.testInfo.addListener(this);
            for (var pos:far ? List.of(at,source) : List.of(at)) {
                var chunk=new ChunkPos(pos);
                var chunks=level.getChunkSource();
                chunks.getChunk(chunk.x,chunk.z,ChunkStatus.FULL,true);
                chunks.addRegionTicket(PAD,chunk,radius,ticket,false);
                held.add(chunk);
            }
            h.onEachTick(observer);
        }

        private void reject(EntityJoinLevelEvent event) {
            if (level==event.getLevel() && event.getEntity() instanceof RoaActor a && a.campTraveller()
                    && second.equals(a.blockPosition())) {
                attempts.add(event);
                if (attempts.size()==1) event.setCanceled(true);
            }
        }

        private void block(BlockPos p) {
            h.assertTrue(level.getBlockState(p).isAir(),"Unexpected fixture obstacle at "+p);
            blocks.add(p.immutable());
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        }

        private void prepare() throws Exception {
            for (var cell:BlockPos.betweenClosed(at.offset(-6,-1,-6),at.offset(6,-1,6))) block(cell);
            if (hide) {
                block(source.below());
                block(second.below());
            } else {
                if (far) for (var cell:BlockPos.betweenClosed(source.offset(-1,-1,-1),source.offset(1,-1,1))) block(cell);
                // A sealed tree-root pocket with no navigable first step, on either pad.
                for (var dir:Direction.Plane.HORIZONTAL)
                    for (int y=0;y<3;y++) block(source.relative(dir).above(y));
            }
            owner=new Visitor(level,at.east(4));
            peer=new Visitor(level,at.north(5));
            owner.p.setYRot(far ? 90F : -90F);
            owner.p.setYHeadRot(owner.p.getYRot());
            owner.p.setXRot(0);
            lease=MigurdVisitAdmission.open(level,atlas,owner.p,peer.p,MigurdProgress.Step.GATE);
            party=new JourneyParty(level);
            began=level.getGameTime();
            if (!far) {
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class,veto);
                listening=true;
            }
        }

        void observe() {
            if (closed) return;
            try {
                long now=level.getGameTime();
                if (party==null) {
                    h.assertTrue(h.getTick()<2100,"Fixture remained cold");
                    for (var chunk:held) if (!level.areEntitiesLoaded(chunk.toLong())
                            || !level.isPositionEntityTicking(chunk.getMiddleBlockPosition(220))) return;
                    prepare();
                } else h.assertTrue(now==last+1,"The test needs consecutive server ticks");
                last=now;
                h.assertTrue(now-began<380,"No rescue at "+now+" from "+source+" actor="+(actor==null?null:actor.position()));
                if (actor==null) {
                    boolean appeared=party.settle(source,second,false,owner.p);
                    if (!far && now-began<20) {
                        h.assertTrue(!appeared && party.guide()==null && party.eris()==null && attempts.size()==1,
                                "Repeated or partial admission during 20-tick backoff");
                        return;
                    }
                    h.assertTrue(appeared && (far || attempts.size()==2),"Admission retry or original cast failed");
                    actor=party.guide();
                    partner=party.eris();
                    age=actor.tickCount;
                    partnerAge=partner.tickCount;
                    ordered=now;
                    if (hide) {
                        // Restore the remote pad while hot. The old bodies now wait only for vanilla tracking to stop.
                        actor.setNoGravity(true);
                        partner.setNoGravity(true);
                        var remote=new ChunkPos(source);
                        for (var floor:List.of(source.below(),second.below())) {
                            level.setBlock(floor,Blocks.AIR.defaultBlockState(),2);
                            blocks.remove(floor);
                        }
                        level.getChunkSource().removeRegionTicket(PAD,remote,3,ticket,false);
                        held.remove(remote);
                    } else if (far) h.assertFalse(party.settle(target,second,false,owner.p),"Order skipped the walk");
                    else party.follow(owner.p,at.east(20));
                    return;
                }
                if (hide) {
                    if (level.getEntity(actor.getUUID())!=null || level.getEntity(partner.getUUID())!=null) return;
                    h.assertTrue(!actor.isRemoved() && !partner.isRemoved(),"Expected hidden, nonpersistent originals");
                    var chunks=level.getChunkSource();
                    var remote=new ChunkPos(source);
                    var before=chunks.getChunkNow(remote.x,remote.z);
                    party.close();
                    h.assertTrue(actor.isRemoved() && partner.isRemoved() && chunks.getChunkNow(remote.x,remote.z)==before,
                            "Release must use the original callbacks without a chunk request");
                    party=new JourneyParty(level);
                    h.assertTrue(party.settle(at.west(2),at.north(2),false)
                            && party.guide()!=actor && party.eris()!=partner
                            && party.guide().getUUID().equals(actor.getUUID()) && party.eris().getUUID().equals(partner.getUUID()),
                            "A hidden predecessor still owns an admitted UUID");
                    finish();
                    return;
                }
                h.assertTrue(actor.tickCount==++age && partner.tickCount==++partnerAge
                        && party.guide()==actor && party.eris()==partner,"Both actors must really tick and keep identity");
                if (!far && (now-ordered)%10==0) party.follow(owner.p,at.east(20));
                boolean onPad=actor.blockPosition().equals(source);
                if (far && visible<0 && onPad && actor.onGround()) visible=now;
                h.assertTrue(party.tick(List.of(owner.p)),"Lost lease");
                if (!rallied) {
                    long wait=far ? now-visible : now-ordered;
                    int deadline=far ? 100 : 140;
                    if ((far && visible<0) || wait<deadline) {
                        h.assertTrue(actor.blockPosition().equals(source),"Early return at "+wait);
                        return;
                    }
                    h.assertTrue(wait==deadline && actor.distanceToSqr(owner.p)<36 && !actor.blockPosition().equals(target)
                            && actor.position().subtract(owner.p.position()).dot(owner.p.getViewVector(1))<0,
                            "Expected a checked point behind the player, not a skipped stop at "+wait+" feet "+actor.position());
                    h.assertTrue(owner.p.notices(NOTICE)==0,"A near-owner rally must be silent");
                    rallied=true;
                    if (!far) finish();
                    return;
                }
                if (party.settle(target,second,false,owner.p)) {
                    h.assertTrue(actor.position().equals(target.getBottomCenter()) && owner.p.notices(NOTICE)==0,
                            "No second teleport to the stop");
                    finish();
                }
            } catch (Exception | AssertionError problem) {
                throw new IllegalStateException("Road fixture at "+level.getGameTime()+": "+problem.getMessage(),problem);
            }
        }

        private void finish() {
            close();
            h.succeed();
        }

        private void close() {
            if (closed) return;
            closed=true;
            if (listening) NeoForge.EVENT_BUS.unregister(veto);
            try (var a=owner; var b=peer; var scope=lease; var people=party) {
                // No story advance. The lease removes only its own temporary receipts.
            } catch (Exception failure) {
                throw new IllegalStateException("Could not release the test party",failure);
            } finally {
                try {
                    for (var pos:blocks) level.setBlock(pos,Blocks.AIR.defaultBlockState(),2);
                } finally {
                    for (var chunk:held) level.getChunkSource().removeRegionTicket(PAD,chunk,radius,ticket,false);
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { close(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { close(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { close(); }
    }

    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;
        Visitor(ServerLevel w, BlockPos feet) throws ReflectiveOperationException {
            var type=Class.forName(MigurdDirectorGameTests.class.getName()+"$Visitor");
            var ctor=type.getDeclaredConstructor(ServerLevel.class,BlockPos.class);
            var field=type.getDeclaredField("p");
            ctor.setAccessible(true);
            field.setAccessible(true);
            host=(AutoCloseable)ctor.newInstance(w,feet);
            p=(CampLessonProbe)field.get(host);
        }
        @Override public void close() throws Exception { host.close(); }
    }
}
