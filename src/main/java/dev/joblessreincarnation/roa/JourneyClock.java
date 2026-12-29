package dev.joblessreincarnation.roa;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameRules;
import org.jetbrains.annotations.Nullable;

/** Per-visit effects only. Neither a saved checkpoint nor a loaded stove replays a time change. */
final class JourneyClock {
    private JourneyClock() {}

    private static final long DAY = 24_000;

    /** Membership is by the original player object AND connection, not just a returning UUID. */
    private static final class Party {
        final ServerLevel world;
        final Map<ServerPlayer, ServerGamePacketListenerImpl> seats = new IdentityHashMap<>();

        Party(ServerLevel level, Collection<ServerPlayer> current) {
            world = level;
            for (var p : current) seats.put(p, p.connection);
        }

        boolean same(ServerLevel level, Collection<ServerPlayer> current) {
            if (level != world || !level.getServer().isSameThread() || level != level.getServer().overworld()
                    || seats.isEmpty() || seats.size() != current.size()) return false;
            for (var p : seats.keySet()) {
                if (!current.contains(p) || !connected(p)) return false;
            }
            return true;
        }

        boolean connected(ServerPlayer p) {
            var link = seats.get(p);
            return p.level() == world && !p.isRemoved() && p.isAlive() && !p.isSpectator() && !p.isFakePlayer()
                    && !p.isChangingDimension() && !p.hasDisconnected()
                    && world.getServer().getPlayerList().getPlayer(p.getUUID()) == p && world.getEntity(p.getUUID()) == p
                    && link != null && p.connection == link && link.player == p && link.isAcceptingMessages();
        }

        boolean exclusive() {
            if (!world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)) return false;
            int count = 0;
            for (var p : world.getServer().getPlayerList().getPlayers()) {
                if (p.level() != world || p.isSpectator()) continue;
                if (!seats.containsKey(p)) return false;
                count++;
            }
            return count == seats.size();
        }
    }

    /** The normal server tick owns game time, weather, and rule changes. */
    private static void set(ServerLevel level, long dayTime) {
        level.setDayTime(dayTime);
        level.getServer().getPlayerList().broadcastAll(
                new ClientboundSetTimePacket(level.getGameTime(), dayTime, true), level.dimension());
    }

    /** One fresh instance per shared overnight decision, independent of personal fade durations. */
    static final class Rest {
        private final boolean afterSpear;
        private final Consumer<ServerPlayer> beginFade;
        private final Set<ServerPlayer> confirmed = Collections.newSetFromMap(new IdentityHashMap<>());
        private @Nullable Party party;
        private boolean finished, mayAdvance = true, advanced;
        private long last, unanimous;

        Rest() { this(false); }

        Rest(boolean afterSpear) { this(afterSpear, ignored -> {}); }

        Rest(boolean afterSpear, Consumer<ServerPlayer> beginFade) {
            this.afterSpear = afterSpear;
            this.beginFade = beginFade;
        }

        private boolean needsMorning(long dayTime) {
            return !afterSpear || Math.floorMod(dayTime, DAY) > 3_000;
        }

        boolean confirm(ServerLevel level, Collection<ServerPlayer> members, ServerPlayer p, long now) {
            if (finished || !level.getServer().isSameThread()) return false;
            if (party == null) {
                if (!members.contains(p)) return false;
                var initial = new Party(level, members);
                if (!initial.seats.containsKey(p) || !initial.same(level, members)) return false;
                party = initial;
                last = now;
            }
            if (now < last || !party.same(level, members)) {
                cancel();
                return false;
            }
            last = now;
            mayAdvance &= party.exclusive();
            if (!party.seats.containsKey(p) || !confirmed.add(p)) return false;
            if (holding()) {
                unanimous = now;
                // At 3000 the ten-tick fade alone must not cause a second night to pass.
                mayAdvance &= needsMorning(level.getDayTime());
                // The notice starts the local cut. Start everyone's fade on the same tick, even
                // when an outsider or the daylight rule prevents advancing the world clock.
                confirmed.forEach(beginFade);
            }
            return true;
        }

        boolean waiting(ServerPlayer p) { return confirmed.contains(p); }
        boolean pending() { return party != null; }
        boolean holding() { return party != null && confirmed.size() == party.seats.size(); }
        boolean advanced() { return advanced; }

        /** A single release edge, even if daylight was vetoed. Never block the personal storyline. */
        boolean tick(ServerLevel level, Collection<ServerPlayer> members, long now, boolean valid) {
            if (party == null) return false;
            if (!valid || now < last || !party.same(level, members)) {
                cancel();
                return false;
            }
            last = now;
            // An outsider going away or a rule being turned back on cannot retroactively approve a vote.
            mayAdvance &= party.exclusive();
            if (!holding() || now - unanimous < 10) return false;
            cancel();
            long time = level.getDayTime();
            long delta = DAY - Math.floorMod(time, DAY);
            if (mayAdvance && needsMorning(time) && time >= 0 && time <= Long.MAX_VALUE - delta) {
                advanced = true;
                set(level, time + delta);
            }
            return true;
        }

        void cancel() {
            if (party == null) return;
            var seats = party;
            boolean interrupted = !holding();
            party = null;
            finished = true;
            // An incomplete vote cannot move the sun. Finish the private cuts already earned
            // by live players, never a replacement connection or someone who hasn't answered.
            if (interrupted) {
                for (var p : confirmed) if (seats.connected(p)) beginFade.accept(p);
            }
            confirmed.clear();
        }
    }

    /** Arm once from an actual first portion. The director checks the live hearth and proximity. */
    static final class Dusk {
        private static final int COOK = 600, FINISH = 40;
        private @Nullable Party party;
        private @Nullable BlockPos hearth;
        private boolean used;
        private long startTick, lastTick, startTime, goal;
        private int duration;

        boolean start(ServerLevel level, Collection<ServerPlayer> members, ServerPlayer cook,
                      BlockPos pos, long now) {
            if (used || !level.getServer().isSameThread() || !members.contains(cook)) return false;
            var initial = new Party(level, members);
            if (!initial.seats.containsKey(cook) || !initial.same(level, members)) return false;
            used = true;
            if (!initial.exclusive()) return false;
            long time = level.getDayTime();
            long phase = Math.floorMod(time, DAY);
            if (time < 0 || phase >= 12_500) return false;
            long delta = 13_500 - phase;
            if (time > Long.MAX_VALUE - delta) return false;
            party = initial;
            hearth = pos.immutable();
            startTick = lastTick = now;
            startTime = time;
            goal = time + delta;
            duration = COOK;
            return true;
        }

        boolean active() { return party != null; }
        @Nullable BlockPos hearth() { return hearth; }

        private long timeAt(long elapsed) {
            return startTime + (goal - startTime) * elapsed / duration;
        }

        /** The block tick may precede the director's Post event on this same game tick. */
        void cooked(BlockPos pos, long now) {
            if (hearth == null || !hearth.equals(pos) || now < lastTick || duration <= FINISH) return;
            long elapsed = now - startTick;
            if (elapsed < 0 || elapsed >= duration - FINISH) return;
            startTime = timeAt(elapsed);
            startTick = now;
            duration = FINISH;
        }

        boolean tick(ServerLevel level, Collection<ServerPlayer> members, long now, boolean valid) {
            if (party == null) return false;
            if (!valid || now < lastTick || !party.same(level, members) || !party.exclusive()) {
                cancel();
                return false;
            }
            if (now == lastTick) return false;
            // Never catch up a missed visit, paused controller, or unloaded hearth.
            if (now - lastTick != 1) {
                cancel();
                return false;
            }
            lastTick = now;
            long elapsed = now - startTick;
            long next = timeAt(elapsed);
            if (level.getDayTime() > next) {
                cancel();
                return false;
            }
            if (elapsed == duration) cancel();
            set(level, next);
            return true;
        }

        void cancel() {
            party = null;
            hearth = null;
        }
    }
}
