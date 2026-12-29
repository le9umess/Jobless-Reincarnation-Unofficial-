package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.MigurdActor.Person;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdPartyGameTests {
    private static final Component LABEL = Component.literal("Same label");

    @GameTest(template = "empty", batch = "migurdParty")
    public static void sixRolesNeverUseNamesOrEstateIdentity(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var party = f.party;
            var ids = new HashSet<UUID>();
            for (var role : Role.values()) {
                h.assertTrue(party.show(role, f.at, LABEL), "A separate clear landing for " + role);
                var mob = party.actor(role);
                h.assertTrue(mob != null && ids.add(mob.getUUID()) && party.roleOf(mob) == role
                        && !mob.shouldBeSaved() && !mob.canPickUpLoot() && !mob.canBeSeenAsEnemy()
                        && !VoyageEstate.resident(f.level, mob), "Only this cast recognizes " + role);
                switch (role) {
                    case GATEKEEPER -> villager(h, mob, Person.ROWIN, ModContent.ROWIN_MIGURDIA.get());
                    case CHIEF -> villager(h, mob, Person.ROKUS, ModContent.ROKUS_MIGURDIA.get());
                    case MOTHER -> villager(h, mob, Person.ROKARI, ModContent.ROKARI_MIGURDIA.get());
                    case GIRL -> villager(h, mob, Person.GIRL, ModContent.MIGURD_VILLAGER_GIRL.get());
                    case RUIJERD -> h.assertTrue(mob instanceof RuijerdActor, "The original guide stays in the cast");
                    case ERIS -> h.assertTrue(mob instanceof RoaActor, "The original escort stays in the cast");
                }
                h.assertTrue(party.show(role, f.at, LABEL) && party.actor(role) == mob && party.settled(role),
                        "Showing the same actor twice is idempotent");
                for (var other : Role.values()) {
                    var second = party.actor(other);
                    if (second != null && role != other)
                        h.assertFalse(mob.getBoundingBox().intersects(second.getBoundingBox()), "No shared feet");
                }
            }
            var world = DemonWorlds.identity(f.level).orElseThrow();
            h.assertTrue(ids.size() == 6 && ids.contains(FirstFireParty.identity(world))
                    && ids.contains(CampCompanion.identity(world)), "Both travel leases retained");
            party.sit();
            h.assertTrue(party.actor(Role.RUIJERD) instanceof RuijerdActor guard && guard.campPose() == CampPose.SITTING,
                    "The guide has a supported sitting pose");
            h.assertTrue(party.actor(Role.ERIS) instanceof RoaActor eris && eris.campTraveller()
                    && eris.campPose() == CampPose.STAND, "No invalid pose on the travel companion");
            var girl = (MigurdActor) party.actor(Role.GIRL);
            var rowin = (MigurdActor) party.actor(Role.GATEKEEPER);
            party.nod();
            party.nod();
            long start = f.level.getGameTime();
            h.assertTrue(girl.nodding() && girl.getXRot() == 0, "The nod begins at neutral");
            h.assertTrue(party.tickAt(List.of(f.viewer), start + 8)
                    && girl.nodding() && Math.abs(girl.getXRot() - 6) < .001F, "The safe six-degree crest");
            h.assertTrue(party.tickAt(List.of(f.viewer), start + 15)
                    && girl.nodding() && girl.getXRot() > 0 && girl.getXRot() < 6, "Natural return from the crest");
            h.assertTrue(party.tickAt(List.of(f.viewer), start + 16)
                    && !girl.nodding() && girl.getXRot() == 0, "A repeat cannot extend the nod past the boundary");
            party.gatePose(true, false);
            h.assertTrue(rowin.calling() && !rowin.offering(), "The call has its own visual state");
            party.gatePose(false, true);
            h.assertTrue(!rowin.calling() && rowin.offering() && rowin.getMainHandItem().isEmpty(),
                    "Offering changes the held model, with no new inventory item");
            party.nod();
            party.close();
            h.assertTrue(!rowin.offering() && !rowin.calling() && !girl.nodding() && !girl.walking()
                    && girl.getXRot() == 0,
                    "Discard clears the village-only flags on each owned actor");
            party.close();
            for (UUID id : ids) h.assertTrue(f.level.getEntity(id) == null, "No residual actor " + id);
            h.assertFalse(party.show(Role.GIRL, f.at, LABEL), "Closed sessions stay closed");
        });
    }


    @GameTest(template = "empty", batch = "migurdParty")
    public static void villageHostsTurnToAVisitorAndRestoreTheirDefaultFacing(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var party = f.party;
            h.assertTrue(party.show(Role.GATEKEEPER, f.plan.gatekeeper(), LABEL)
                    && party.show(Role.CHIEF, f.plan.hearth(), LABEL)
                    && party.show(Role.MOTHER, f.at.east(3).north(2), LABEL), "Separate host seats");

            f.viewer.moveTo(f.at.east(3).south(3).getBottomCenter());
            long now = f.level.getGameTime();
            h.assertTrue(party.tickAt(List.of(f.viewer), now), "The hosts retain their posts");
            for (var role : List.of(Role.GATEKEEPER, Role.CHIEF, Role.MOTHER)) {
                assertFacing(h, party.actor(role), f.viewer.position(), role + " looks at the nearby visitor");
            }

            f.viewer.moveTo(f.at.south(7).getBottomCenter());
            h.assertTrue(party.tickAt(List.of(f.viewer), now + 1), "An audience still exists outside the facing radius");
            assertFacing(h, party.actor(Role.GATEKEEPER), f.plan.gateOffset(-4,0).getBottomCenter(),
                    "An idle gatekeeper watches the approach");
            // The chief stands at the hearth centre in this fixture. Move to a different clear
            // post so turning toward the hearth has a measurable direction after the visitor leaves.
            var chief = party.actor(Role.CHIEF);
            var post = f.at.north(2);
            h.assertTrue(party.move(Role.CHIEF, post), "Request another post beside the hearth");
            FirstFireParty.face(chief, post, chief.getYRot());
            h.assertTrue(party.tickAt(List.of(f.viewer), now + 2) && party.settled(Role.CHIEF),
                    "The chief is still available at his new post");
            assertFacing(h, chief, f.plan.hearth().getBottomCenter(), "An idle chief looks toward the hearth");
        });
    }

    private static void assertFacing(GameTestHelper h, Mob actor, Vec3 target, String label) {
        float yaw = (float) Math.toDegrees(Math.atan2(actor.getX() - target.x, target.z - actor.getZ()));
        h.assertTrue(Math.abs(net.minecraft.util.Mth.wrapDegrees(actor.getYHeadRot() - yaw)) <= 3
                && Math.abs(net.minecraft.util.Mth.wrapDegrees(actor.yBodyRot - yaw)) <= 3, label);
    }

    private static void villager(GameTestHelper h, Mob mob, Person person, EntityType<?> type) {
        h.assertTrue(mob instanceof MigurdActor actor && actor.person() == person && mob.getType() == type
                && !actor.calling() && !actor.offering() && !actor.walking() && !actor.nodding()
                && actor.getMainHandItem().isEmpty() && actor.getOffhandItem().isEmpty(),
                "A registered village person with clean visual state and no item props: " + person);
    }

    @GameTest(template = "empty", batch = "migurdParty")
    public static void oldLeaseCannotClaimOrRemoveNewCast(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var a = f.party;
            try (var b = new MigurdParty(f.level, f.plan)) {
                h.assertTrue(a.show(Role.ERIS, f.at, LABEL), "First lease");
                var old = a.actor(Role.ERIS);
                h.assertFalse(b.show(Role.ERIS, f.at, LABEL), "No second lease during an active cast");
                h.assertTrue(b.roleOf(old) == null && !b.move(Role.ERIS, f.at), "No cross-session use");
                a.hide(Role.ERIS);
                h.assertTrue(old.isRemoved() && b.show(Role.ERIS, f.at, LABEL), "Release permits fresh admission");
                var current = b.actor(Role.ERIS);
                a.close();
                h.assertTrue(current != old && b.roleOf(old) == null && b.actor(Role.ERIS) == current,
                        "A reused logical identity does not revive stale references");
                h.assertTrue(!b.tick(List.of()) && current.isRemoved(), "Last participant gone releases the lease");
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdParty")
    public static void stalledWalkRechecksTheOccupiedGoalWithoutMovingPlayers(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var start = f.at.west(3);
            var goal = f.viewer.blockPosition();
            var eyes = f.viewer.position();
            var people = List.of(f.viewer);
            var party = f.party;
            long t = f.level.getGameTime();
            h.assertTrue(party.show(Role.CHIEF, start, LABEL), "Chief starts at the gate");
            var actor = (MigurdActor) party.actor(Role.CHIEF);
            // Close the exit. The test clock advances the director, never the level or player.
            for (var cell : BlockPos.betweenClosed(start.offset(-1, 0, -1), start.offset(1, 2, 1))) {
                if (cell.getX() != start.getX() || cell.getZ() != start.getZ())
                    f.level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            }
            h.assertTrue(party.move(Role.CHIEF, goal) && party.tickAt(people, t), "Walk requested");
            h.assertTrue(party.move(Role.CHIEF, goal) && party.tickAt(people, t + 139)
                    && !party.settled(Role.CHIEF) && !actor.walking() && actor.blockPosition().equals(start),
                    "A blocked movement request is neither a walk animation nor an early relocation");
            h.assertTrue(party.tickAt(people, t + 140) && party.settled(Role.CHIEF) && !actor.walking()
                    && !actor.blockPosition().equals(goal) && actor.blockPosition().distSqr(goal) <= 2
                    && FireEscort.canStand(f.level, actor, actor.blockPosition()), "Checked adjacent feet only");
            h.assertTrue(f.viewer.position().equals(eyes) && !actor.getBoundingBox().intersects(f.viewer.getBoundingBox()),
                    "The viewer remains in place");
            actor.discard();
            h.assertFalse(party.tick(people), "Loss of this actor ends the session");
        });
    }

    @GameTest(template = "empty", batch = "migurdParty")
    public static void noSafeLandingDoesNotCountAsArrival(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var dest = f.at.east(3);
            var party = f.party;
            long t = f.level.getGameTime();
            h.assertTrue(party.show(Role.GATEKEEPER, f.at.west(3), LABEL), "Gatekeeper admitted");
            var actor = (MigurdActor) party.actor(Role.GATEKEEPER);
            h.assertFalse(party.move(Role.GATEKEEPER, dest.east(5000)), "Cannot request a remote relocation");
            for (var cell : BlockPos.betweenClosed(dest.offset(-3, -1, -3), dest.offset(3, -1, 3)))
                f.level.setBlock(cell, Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
            h.assertFalse(party.show(Role.MOTHER, dest, LABEL), "Never spawn on a hazardous pad");
            h.assertTrue(party.move(Role.GATEKEEPER, dest) && party.tickAt(List.of(f.viewer), t), "Allow retry");
            h.assertFalse(party.tickAt(List.of(f.viewer), t + 140), "No fallback on unsafe ground");
            h.assertTrue(actor.isRemoved() && !actor.walking() && !party.settled(Role.GATEKEEPER),
                    "No phantom arrival or walking state after the route fails");
        });
    }

    @GameTest(template = "empty", batch = "migurdParty")
    public static void onlyBothLiveTravellersCanMoveToTheRoadAndOnlyOnce(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var party = f.party;
            h.assertTrue(party.show(Role.RUIJERD, f.at.west(2), LABEL)
                    && party.show(Role.GATEKEEPER, f.at.north(2), LABEL), "Village lease");
            var guide = party.actor(Role.RUIJERD);
            var gate = party.actor(Role.GATEKEEPER);
            h.assertTrue(party.releaseForRoad()==null && party.actor(Role.RUIJERD)==guide,
                    "Missing Eris must not leak half a lease");
            h.assertTrue(party.show(Role.ERIS, f.at.east(2), LABEL), "Both travellers present");
            var eris = party.actor(Role.ERIS);
            try {
                var going = party.releaseForRoad();
                h.assertTrue(going != null && going.guide()==guide && going.eris()==eris,
                        "The same bodies leave the director in place");
                h.assertTrue(guide.isAlive() && eris.isAlive() && party.roleOf(guide)==null
                        && party.roleOf(eris)==null && party.actor(Role.GATEKEEPER)==gate
                        && party.releaseForRoad()==null, "One transfer of travellers, never the family");
                party.close();
                h.assertTrue(gate.isRemoved() && !guide.isRemoved() && !eris.isRemoved(),
                        "Closing the director cannot invalidate a road's new lease");
            } finally {
                if (guide != null && f.level.getEntity(guide.getUUID()) == guide) guide.discard();
                if (eris != null && f.level.getEntity(eris.getUUID()) == eris) eris.discard();
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdParty")
    public static void aBlockedGuardPostNeverPushesTheGuardIntoTheArrivalLane(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            for (var inward : Direction.Plane.HORIZONTAL) {
                var gate = f.at;
                var meeting = gate.relative(inward,3);
                var plan = new MigurdMeeting.Plan(meeting,gate,meeting,meeting);
                var post = plan.gatekeeper();
                var old = f.level.getBlockState(post);
                f.level.setBlock(post,Blocks.STONE.defaultBlockState(),2);
                try (var scene = new MigurdParty(f.level,plan)) {
                    h.assertTrue(scene.show(Role.GATEKEEPER,post,LABEL), "An inside fallback for " + inward);
                    var guard = scene.actor(Role.GATEKEEPER);
                    var offset = guard.blockPosition().subtract(gate);
                    h.assertTrue(!guard.blockPosition().equals(post)
                            && offset.getX()*inward.getStepX() + offset.getZ()*inward.getStepZ() >= 2,
                            "The obstructed guard cannot retreat into the escort stop: " + inward);
                    for (var seat : Map.of(Role.CHIEF,plan.gateOffset(1,2),Role.MOTHER,plan.gateOffset(1,-2),
                            Role.RUIJERD,plan.gateOffset(-2,1),Role.ERIS,plan.gateOffset(-2,-1)).entrySet()) {
                        h.assertTrue(scene.show(seat.getKey(),seat.getValue(),LABEL)
                                && scene.actor(seat.getKey()).blockPosition().equals(seat.getValue()),
                                "An inside fallback cannot displace a neighbour: " + inward + " " + seat);
                    }
                } finally {
                    f.level.setBlock(post,old,2);
                }
            }
        });
    }

    private record Stage(ServerLevel level, BlockPos at, MigurdMeeting.Plan plan, ServerPlayer viewer, MigurdParty party) {}

    private static void check(GameTestHelper h, Consumer<Stage> run) throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(7, 4, 7));
        var plan = new MigurdMeeting.Plan(at, at.west(3), at.east(), at);
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        try (var seats = new StoneTreantParty(h)) {
            for (var cell : BlockPos.betweenClosed(at.offset(-6, -1, -4), at.offset(6, 3, 4))) {
                saved.put(cell.immutable(), level.getBlockState(cell));
                level.setBlock(cell, (cell.getY() < at.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
            var viewer = seats.add(at.east(3).south(4).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                try (var party = new MigurdParty(level, plan)) {
                    run.accept(new Stage(level, at, plan, viewer, party));
                }
            });
        } finally {
            saved.forEach((cell, state) -> level.setBlock(cell, state, 2));
        }
        h.succeed();
    }

    private MigurdPartyGameTests() {}
}
