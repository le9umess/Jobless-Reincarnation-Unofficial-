package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.naming.PlayerNaming;
import dev.joblessreincarnation.registry.ModAttachments;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyClockGameTests {
    private JourneyClockGameTests() {}

    private static BlockPos at(GameTestHelper h) {
        return h.absolutePos(new BlockPos(2, 3, 2));
    }

    /** Scoped to an otherwise empty automatic server. Never change a user's world clock. */
    private static final class TimeScope implements AutoCloseable {
        final ServerLevel level;
        final long day;
        final boolean daylight;

        TimeScope(GameTestHelper h) {
            level = h.getLevel();
            if (!(level.getServer() instanceof GameTestServer) || !level.getServer().isSameThread()
                    || !level.getServer().getPlayerList().getPlayers().isEmpty())
                throw new IllegalStateException("Journey clock requires an isolated GameTest server");
            day = level.getDayTime();
            daylight = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
            cycle(true);
        }

        void cycle(boolean enabled) {
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(enabled, level.getServer());
        }

        @Override public void close() {
            level.setDayTime(day);
            cycle(daylight);
        }
    }

    @GameTest(template = "empty", batch = "journeyClockRoster")
    public static void lateSelectionWaitsTenTicksAndDoesNotSpendTwoMornings(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var time = new TimeScope(h); var party = new StoneTreantParty(h)) {
            var level = time.level;
            var a = party.add(at(h).getBottomCenter());
            var b = party.add(at(h).east(2).getBottomCenter());
            var both = List.of(a, b);
            var reverse = List.of(b, a);
            var rest = new JourneyClock.Rest();
            long now = level.getGameTime();
            level.setDayTime(29_000);
            boolean rain = level.isRaining(), storm = level.isThundering();
            h.assertTrue(rest.confirm(level, both, a, now) && rest.waiting(a)
                    && !rest.waiting(b) && !rest.holding(), "Only A has chosen");
            for (int i=1; i<=100; i++)
                h.assertFalse(rest.tick(level, reverse, now+i, true), "A's fade is not B's consent");
            h.assertTrue(rest.confirm(level, reverse, b, now+100) && rest.holding(),
                    "B completes the original group after A's personal fade");
            h.assertFalse(rest.confirm(level, both, a, now+104), "A cannot postpone the shared moment");
            h.assertFalse(rest.tick(level, both, now+109, true), "Do not get up early");
            h.assertTrue(level.getDayTime()==29_000 && rest.tick(level, both, now+110, true)
                    && level.getDayTime()==48_000 && rest.advanced(), "One next morning");
            h.assertTrue(!rest.holding() && !rest.waiting(a) && !rest.waiting(b)
                    && !rest.confirm(level, both, b, now+111) && !rest.tick(level, both, now+112, true)
                    && !new JourneyClock.Rest().tick(level, both, now+120, true)
                    && level.getDayTime()==48_000, "No repeat, no replay after a reload");
            h.assertTrue(level.getGameTime()==now && level.isRaining()==rain && level.isThundering()==storm,
                    "A morning changes neither game time nor the weather");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyClockGates")
    public static void visitorsAndRulesVetoOnlyTheClockAndSpectatorsStillSeeIt(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var time = new TimeScope(h); var party = new StoneTreantParty(h)) {
            var level = time.level;
            var a = party.add(at(h).getBottomCenter());
            var b = party.add(at(h).east(2).getBottomCenter());
            var outsider = party.add(at(h).south(2).getBottomCenter());
            var both = List.of(a, b);
            long now = level.getGameTime();
            level.setDayTime(5_000);
            var blocked = new JourneyClock.Rest();
            blocked.confirm(level, both, a, now);
            blocked.confirm(level, both, b, now);
            h.assertTrue(blocked.tick(level, both, now+10, true) && !blocked.advanced()
                    && level.getDayTime()==5_000, "Third visitor vetoes time, not the story");
            var dusk = new JourneyClock.Dusk();
            h.assertFalse(dusk.start(level, both, a, at(h), now), "No sunset over unrelated players");
            h.assertTrue(outsider.setGameMode(GameType.SPECTATOR), "Real spectator");
            time.cycle(false);
            var stopped = new JourneyClock.Rest();
            stopped.confirm(level, both, a, now);
            stopped.confirm(level, both, b, now);
            h.assertTrue(stopped.tick(level, both, now+10, true) && !stopped.advanced()
                    && !new JourneyClock.Dusk().start(level, both, b, at(h), now)
                    && level.getDayTime()==5_000 && !level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT),
                    "Daylight off forbids both effects and remains off");
            time.cycle(true);
            var morning = new JourneyClock.Rest();
            try (var view = new Wire(outsider)) {
                morning.confirm(level, both, a, now);
                morning.confirm(level, both, b, now);
                h.assertTrue(morning.tick(level, both, now+10, true) && morning.advanced()
                        && view.count==1 && view.day==24_000 && view.game==now, "Spectator sees the morning");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyClockInvalidation")
    public static void changedMembershipConnectionOrCampCannotResumeAnOldClock(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var time = new TimeScope(h); var party = new StoneTreantParty(h)) {
            var level = time.level;
            var a = party.add(at(h).getBottomCenter());
            var b = party.add(at(h).east(2).getBottomCenter());
            var both = List.of(a,b);
            long now = level.getGameTime();
            level.setDayTime(5_000);
            var cues = new java.util.ArrayList<ServerPlayer>();
            var rest = new JourneyClock.Rest(false, cues::add);
            rest.confirm(level, both, a, now);
            h.assertTrue(cues.isEmpty(), "Do not fade before both choices");
            h.assertFalse(rest.tick(level, List.of(a), now+1, true) || rest.waiting(a)
                    || rest.confirm(level, both, b, now+2), "Leaving cannot make A unanimous");
            rest.cancel();
            h.assertTrue(cues.equals(List.of(a)), "Only the confirmed player sees the interrupted cut, once");
            var pending = new JourneyClock.Rest(true, cues::add);
            pending.confirm(level, both, b, now);
            try (var replacement = new Wire(b)) {
                h.assertFalse(pending.tick(level, both, now+1, true) || pending.pending(),
                        "Replacing a waiting listener cancels the vote");
                h.assertTrue(cues.equals(List.of(a)), "No cut may cross to a replacement connection");
            }
            var changed = new JourneyClock.Rest();
            changed.confirm(level, List.of(a), a, now);
            h.assertTrue(!changed.tick(level, both, now+10, true) && !changed.holding(), "Joining cancels the old set");
            var swap = new JourneyClock.Rest();
            swap.confirm(level, both, a, now);
            swap.confirm(level, both, b, now);
            var dusk = new JourneyClock.Dusk();
            h.assertTrue(dusk.start(level, both, b, at(h), now), "Before connection swap");
            try (var replacement = new Wire(b)) {
                h.assertFalse(swap.tick(level, both, now+10, true) || dusk.tick(level, both, now+1, true)
                        || dusk.active() || swap.holding(), "Same UUID and player, different listener");
            }
            h.assertTrue(!swap.tick(level, both, now+11, true) && level.getDayTime()==5_000,
                    "Reconnecting cannot recover an old approval");
            for (boolean leaveCamp : List.of(true,false)) {
                var run = new JourneyClock.Dusk();
                h.assertTrue(run.start(level, both, a, at(h), now) && run.tick(level, both, now+1, true),
                        "One real update before losing admission");
                long before = level.getDayTime();
                if (!leaveCamp) time.cycle(false);
                h.assertFalse(run.tick(level, both, now+2, !leaveCamp), "No tick after loss of site or rule");
                time.cycle(true);
                h.assertTrue(!run.active() && run.hearth()==null && !run.tick(level, both, now+3, true)
                        && !run.start(level, both, b, at(h), now+4) && before==level.getDayTime(),
                        "No compensation or restart from a second slot");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyClockDusk")
    public static void firstPortionOwnsOneDeadlineEvenWhenOtherSlotsFinish(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var time = new TimeScope(h); var party = new StoneTreantParty(h)) {
            var level = time.level;
            var p = party.add(at(h).getBottomCenter());
            var solo = List.of(p);
            var pos = at(h);
            long now = level.getGameTime();
            for (int start : new int[]{12_500,14_000,22_000,22_001,23_999,47_999}) {
                level.setDayTime(start);
                var dark = new JourneyClock.Dusk();
                h.assertTrue(!dark.start(level, solo, p, pos, now) && !dark.active()
                        && !dark.tick(level, solo, now+1, true) && level.getDayTime()==start,
                        "Already night at " + start);
            }
            for (int start : new int[]{0,5_000,12_499,24_000,36_499}) {
                level.setDayTime(start);
                long goal = start<24_000 ? 13_500 : 37_500;
                var clock = new JourneyClock.Dusk();
                h.assertTrue(clock.start(level, solo, p, pos, now) && pos.equals(clock.hearth()),
                        "Start at " + start);
                h.assertFalse(clock.start(level,solo,p,pos.east(),now), "Second stove cannot steal the clock");
                clock.cooked(pos.east(),now+5);
                for (int tick=1; tick<=140; tick++) {
                    if (tick==100 || tick==120) clock.cooked(pos,now+tick);
                    h.assertTrue(clock.tick(level,solo,now+tick,true), "One update per game tick");
                    h.assertFalse(clock.tick(level,solo,now+tick,true), "No duplicate packet in the same tick");
                    long base = start + (goal-start)*100/600;
                    long expected = tick<=100 ? start+(goal-start)*tick/600 : base+(goal-base)*(tick-100)/40;
                    h.assertTrue(level.getDayTime()==expected, "Steady dusk plus a forty-tick finish");
                }
                h.assertTrue(!clock.active() && !clock.start(level,solo,p,pos,now+141)
                        && level.getDayTime()==goal, "No overlap or second sunset");
            }
            level.setDayTime(5_000);
            var shortTail = new JourneyClock.Dusk();
            shortTail.start(level,solo,p,pos,now);
            for (int i=1;i<=600;i++) {
                if (i==585) shortTail.cooked(pos,now+i);
                h.assertTrue(shortTail.tick(level,solo,now+i,true), "A short remainder must never extend");
            }
            h.assertTrue(level.getDayTime()==13_500 && !shortTail.active(), "Still ends on tick 600");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyClockMorning")
    public static void onlyTheRoadRestKeepsAnExistingMorning(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var time = new TimeScope(h); var party = new StoneTreantParty(h)) {
            var level = time.level;
            var p = party.add(at(h).getBottomCenter());
            var solo = List.of(p);
            long now = level.getGameTime();
            for (int start : new int[]{0, 1, 2_999, 3_000, 3_001, 12_500, 22_001, 23_999, 24_000, 27_000, 27_001}) {
                for (boolean road : List.of(false,true)) {
                    level.setDayTime(start);
                    var rest = new JourneyClock.Rest(road);
                    h.assertTrue(rest.confirm(level,solo,p,now) && rest.holding(), "Solo confirmation");
                    boolean keep = road && start % 24_000 <= 3_000;
                    long expected = keep ? start : (start / 24_000 + 1L) * 24_000;
                    h.assertTrue(rest.tick(level,solo,now+10,true) && rest.advanced()!=keep
                            && level.getDayTime()==expected && !rest.holding(), "Morning boundary at " + start);
                }
            }
            for (int start : new int[]{3_000,23_999}) {
                level.setDayTime(start);
                var rest = new JourneyClock.Rest(true);
                rest.confirm(level,solo,p,now);
                level.setDayTime(start+10);
                h.assertTrue(rest.tick(level,solo,now+10,true) && !rest.advanced()
                        && level.getDayTime()==start+10, "A fade must not add an extra night");
            }
        }
        h.succeed();
    }

    /** A separate batch with a registered player, not a 600-iteration simulation in one game tick. */
    @GameTest(template = "empty", batch = "journeyClockLive", timeoutTicks = 720)
    public static void fiveThousandToDuskInSixHundredWorldTicks(GameTestHelper h) throws ReflectiveOperationException {
        var run = new Live(h);
        h.testInfo.addListener(new GameTestListener() {
            @Override public void testStructureLoaded(GameTestInfo test) {}
            @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { run.close(); }
            @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { run.close(); }
            @Override public void testAddedForRerun(GameTestInfo previous, GameTestInfo next, GameTestRunner runner) {
                run.close();
            }
        });
        h.onEachTick(run::tick);
    }

    private static final class Live implements AutoCloseable {
        final GameTestHelper h;
        final TimeScope scope;
        final CampLessonProbe p;
        final List<ServerPlayer> online;
        final Map<UUID,ServerPlayer> byId;
        final Map<?,?> stats, advancements;
        final Wire wire;
        final List<ServerPlayer> solo;
        final JourneyClock.Dusk clock = new JourneyClock.Dusk();
        long start, last;
        int steps;
        boolean closed, started;

        @SuppressWarnings("unchecked")
        Live(GameTestHelper h) throws ReflectiveOperationException {
            this.h = h;
            var players = h.getLevel().getServer().getPlayerList();
            online = (List<ServerPlayer>) field(players,"players");
            byId = (Map<UUID,ServerPlayer>) field(players,"playersByUUID");
            stats = (Map<?,?>) field(players,"stats");
            advancements = (Map<?,?>) field(players,"advancements");
            scope = new TimeScope(h);
            try {
                p = new CampLessonProbe(scope.level, at(h).getBottomCenter());
            } catch (RuntimeException | Error failure) {
                scope.close();
                throw failure;
            }
            solo = List.of(p);
            try {
                if (byId.putIfAbsent(p.getUUID(),p)!=null) throw new AssertionError("Duplicate observer");
                online.add(p);
                p.setData(ModAttachments.NAMING, PlayerNaming.UNKNOWN);
                wire = new Wire(p);
            } catch (RuntimeException | Error failure) {
                dispose();
                throw failure;
            }
        }

        private static Object field(PlayerList list, String name) throws ReflectiveOperationException {
            Field f = PlayerList.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(list);
        }

        void tick() {
            if (closed) return;
            var level = scope.level;
            long now = level.getGameTime();
            if (!started) {
                started = true;
                start = last = now;
                level.setDayTime(5_000);
                h.assertTrue(clock.start(level,solo,p,at(h),now), "First valid portion");
                return;
            }
            if (now==last) return;
            h.assertTrue(now==last+1 && now-start==++steps, "No missed or simulated world ticks");
            last = now;
            int before = wire.count;
            h.assertTrue(clock.tick(level,solo,now,true), "One dusk update");
            long expected = 5_000 + 8_500L*steps/600;
            h.assertTrue(level.getDayTime()==expected && wire.count==before+1 && wire.day==expected
                    && wire.game==now && level.getGameTime()==now, "Exact day and packet on tick " + steps);
            if (steps == 600) {
                h.assertTrue(!clock.active() && level.getDayTime()==13_500, "The last tick lands exactly on dusk");
                close();
                h.succeed();
            }
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            try { wire.close(); }
            finally { dispose(); }
        }

        private void dispose() {
            try {
                var logout = new PlayerEvent.PlayerLoggedOutEvent(p);
                FirstFire.logout(logout);
                PlayerDiary.logout(logout);
            } finally {
                try { p.close(); }
                finally {
                    online.removeIf(actor -> actor == p);
                    byId.remove(p.getUUID(),p);
                    stats.remove(p.getUUID());
                    advancements.remove(p.getUUID());
                    scope.close();
                }
            }
        }
    }

    /** Observe the actual packet sent by PlayerList. Never enter the server's network connection list. */
    private static final class Wire implements AutoCloseable {
        final ServerPlayer owner;
        final ServerGamePacketListenerImpl previous;
        final EmbeddedChannel channel;
        int count;
        long day, game;

        Wire(ServerPlayer owner) {
            this.owner = owner;
            previous = owner.connection;
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            try {
                NetworkRegistry.configureMockConnection(link);
                owner.connection = new ServerGamePacketListenerImpl(owner.serverLevel().getServer(),link,owner,
                        CommonListenerCookie.createInitial(owner.getGameProfile(), false)) {
                    @Override public void send(Packet<?> packet) { observe(packet); }
                    @Override public void send(Packet<?> packet, PacketSendListener listener) { observe(packet); }
                };
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void observe(Packet<?> packet) {
            if (packet instanceof ClientboundSetTimePacket time) {
                count++;
                day = time.getDayTime();
                game = time.getGameTime();
            }
        }

        @Override public void close() {
            owner.connection = previous;
            channel.finishAndReleaseAll();
        }
    }
}
