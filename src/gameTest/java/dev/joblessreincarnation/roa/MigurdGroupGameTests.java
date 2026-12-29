package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.MigurdGroup.Station;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdGroupGameTests {
    @GameTest(template = "empty", batch = "migurdGroup")
    public static void helpingAtTheGateDoesNotReplaceAnotherReadersCheckpoint(GameTestHelper h) {
        var group = new MigurdGroup<String>();
        var records = new HashMap<>(Map.of("A",Step.HEARTH, "B",Step.GATE));
        h.assertTrue(group.join("A") && group.join("B") && !group.join("B"),"Unique company leases");
        h.assertTrue(group.destination(records::get) == Station.GATE,"B has to answer for themselves");
        records.put("B",Step.HEARTH);
        h.assertTrue(group.destination(records::get) == Station.HEARTH,"Both can sit down");
        records.put("A",Step.OVERNIGHT);
        h.assertTrue(group.destination(records::get) == Station.HEARTH,"No second promise on behalf of B");
        group.leave("B");
        h.assertTrue(group.destination(records::get) == Station.FAREWELL,"Departure unblocks the remaining party");
        group.join("B");
        h.assertTrue(group.destination(records::get) == Station.HEARTH && records.get("A")==Step.OVERNIGHT,
                "Rejoining preserves both answers");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGroup")
    public static void aSecondGroupCannotTakeTheActorsFromTheFirst(GameTestHelper h) {
        var group = new MigurdGroup<String>();
        group.join("A"); group.join("B"); group.waitForNext("C"); group.waitForNext("D");
        h.assertTrue(!group.waitForNext("A") && !group.waitForNext("C"),"One place per person");
        group.leave("A");
        h.assertTrue("B".equals(group.first()) && group.promote()==null,"B is not displaced");
        group.leave("B");
        h.assertTrue("C".equals(group.promote()) && group.waiting("D"),"FIFO, never auto-join another team");
        group.leave("D");
        group.leave("C");
        h.assertTrue(group.promote()==null && group.first()==null,"Disconnected waiters go away");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGroup")
    public static void waitingPlayersMayExplicitlyRejoinWithoutLosingTurns(GameTestHelper h) {
        var group = new MigurdGroup<Integer>();
        group.join(1);
        group.waitForNext(2);
        h.assertTrue(group.join(2) && !group.waiting(2),"Voluntary join removes the old wait");
        group.leave(1);
        h.assertTrue(group.contains(2) && group.members().size()==1,"One member remains");
        group.leave(2);
        h.assertTrue(group.promote()==null && group.destination(p -> Step.GATE)==null,"No hidden wait");
        h.assertTrue(MigurdGroup.station(Step.TRAVEL)==null,"An outstanding blade does not reserve two companions");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdGroup")
    public static void idleCountsOnlySinceAnotherPlayerCanActuallyTakeThePair(GameTestHelper h) {
        var group = new MigurdGroup<String>();
        group.join("A");
        group.join("B");
        group.waitForNext("paused");
        group.waitForNext("D");
        var watch = new MigurdGroup.Activity();
        var feet = Vec3.ZERO;
        h.assertFalse(group.hasWaiter("A"::equals), "A team member does not contest their own turn");
        h.assertFalse(watch.expired(0, feet, false, false)
                || watch.expired(6_000, feet, false, false), "A solo stop can last five minutes");
        h.assertTrue(group.hasWaiter("D"::equals), "A paused reader must not mask a ready waiter");
        h.assertFalse(watch.expired(6_010, feet, true, false)
                || watch.expired(8_409, feet, true, false), "No time charged before the wait started");
        var walking = feet.add(.6, 0, 0);
        h.assertFalse(watch.expired(8_410, walking, true, false)
                || watch.expired(10_809, walking, true, false), "Walking starts a fresh turn");
        h.assertFalse(watch.expired(10_810, walking, true, true)
                || watch.expired(14_000, walking, true, false), "The speaker's turn is activity");
        watch.reset();
        h.assertFalse(watch.expired(16_400, walking, true, false)
                || watch.expired(18_799, walking, true, false), "A checkpoint also resets the clock");
        h.assertTrue(watch.expired(18_800, walking, true, false), "Exactly two quiet contested minutes");
        h.assertFalse(watch.expired(18_801, walking, false, false)
                || watch.expired(29_000, walking, true, false), "Someone else cannot inherit a past wait");
        group.leave("A");
        h.assertTrue(group.promote("D"::equals)==null && group.contains("B"), "Keep the active partner");
        group.leave("B");
        h.assertTrue("D".equals(group.promote("D"::equals)) && group.waiting("paused"),
                "Admit the ready waiter while retaining an unavailable reader");
        h.succeed();
    }
}
