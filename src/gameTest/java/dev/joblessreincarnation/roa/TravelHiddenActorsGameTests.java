package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real FULL -> hidden -> FULL. No visibility overrides, clock edits, UUID writes or manual manager ticks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TravelHiddenActorsGameTests {
    private static final TicketType<UUID> CAMP = TicketType.create("jr_hidden_camp", UUID::compareTo, 3020);
    private static final int LIMIT = 3000;

    @GameTest(template = "empty", batch = "travelHiddenActors", timeoutTicks = LIMIT)
    public static void aColdCampReleasesBothIdsAndReturningReadersCanSpeakAgain(GameTestHelper h) throws Exception {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld()
                && w.getServer().isSameThread() && w.isFlat() && !w.noSave(), "Saving flat GameTest overworld only");
        var trip = new Trip(h);
        h.testInfo.addListener(trip);
        trip.request();
        h.onEachTick(trip::poll);
    }

    private enum Phase { FIRST_LOAD, AWAY, RELOAD, READING }

    /** A private batch owns the normal admission lease until the real server timeout and re-entry. */
    private static final class Trip implements GameTestListener {
        final GameTestHelper h;
        final ServerLevel w;
        final DemonAtlas atlas;
        final BlockPos centre;
        final ChunkPos chunk;
        final UUID ticket = UUID.randomUUID();
        final List<BlockPos> floor = new ArrayList<>();
        final List<Entity> bodies = new ArrayList<>();
        final Map<ServerLevel, FirstFireParty> casts;
        final PersistentEntitySectionManager<Entity> manager;
        Phase phase = Phase.FIRST_LOAD;
        boolean held, closed, witnessedHidden;
        long left, spoke;
        Visitor owner, late;
        MigurdVisitAdmission.Scope admission;
        FirstFireParty old, fresh, other;
        RoaActor girl;
        RuijerdActor man;
        ArmorStand witness;
        UUID witnessId;

        @SuppressWarnings("unchecked")
        Trip(GameTestHelper h) throws ReflectiveOperationException {
            this.h = h;
            w = h.getLevel();
            atlas = new DemonAtlas(w.getSeed());
            var point = atlas.marks().getFirst();
            int y = new IslandTerrain(atlas, atlas.main()).sample(point.x(), point.z()).ground() + 1;
            centre = new BlockPos(point.x(), y, point.z());
            chunk = new ChunkPos(centre);
            casts = (Map<ServerLevel, FirstFireParty>) field(FirstFire.class, "CAST").get(null);
            // Read-only: the visible lookup and the UUID admission check answer different questions.
            manager = (PersistentEntitySectionManager<Entity>) field(ServerLevel.class, "entityManager").get(w);
            h.assertFalse(casts.containsKey(w), "Cannot replace a live camp");
        }

        void request() {
            var source = w.getChunkSource();
            source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
            source.addRegionTicket(CAMP, chunk, 3, ticket, false);
            held = true;
        }

        void releaseTicket() {
            if (!held) return;
            w.getChunkSource().removeRegionTicket(CAMP, chunk, 3, ticket, false);
            held = false;
        }

        private boolean hot() {
            if (!NpcLoadedChunks.ready(w, new AABB(centre).inflate(6, 0, 7))) return false;
            for (var p : BlockPos.betweenClosed(centre.offset(-5,0,-6), centre.offset(5,0,2))) {
                if (!w.isPositionEntityTicking(p) || !w.areEntitiesLoaded(ChunkPos.asLong(p))) return false;
            }
            return true;
        }

        /** None of these probes supplies an UNKNOWN ticket. Include the flanks across chunk boundaries. */
        private boolean cold(Entity actor) {
            var at = actor.chunkPosition();
            var source = w.getChunkSource();
            return source.chunkMap.getVisibleChunkIfPresent(at.toLong()) == null
                    && source.getChunkNow(at.x, at.z) == null && !w.areEntitiesLoaded(at.toLong());
        }

        void poll() {
            if (closed) return;
            try {
                h.assertTrue(h.getTick() < LIMIT - 30, "Camp timed out in " + phase + ", hidden=" + witnessedHidden);
                switch (phase) {
                    case FIRST_LOAD -> { if (hot()) depart(); }
                    case AWAY -> waitForRetirement();
                    case RELOAD -> { if (hot()) returnToCamp(); }
                    case READING -> verifyReply();
                }
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Camp unload " + phase + " at " + w.getGameTime() + ": " + e.getMessage(), e);
            }
        }

        private void depart() throws Exception {
            for (var pos : BlockPos.betweenClosed(centre.offset(-4,-1,-5), centre.offset(4,-1,2))) {
                h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "Only use empty test space");
                floor.add(pos.immutable());
                w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            owner = new Visitor(w, centre.above(35));
            late = new Visitor(w, centre.above(38));
            admission = MigurdVisitAdmission.open(w, atlas, owner.p, late.p, MigurdProgress.Step.GATE);
            var record = FirstFireProgress.read(owner.p);
            for (var step : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                    Step.TRAVELLING, Step.WARNED, Step.CLEARED, Step.VILLAGE)) record = record.advance(owner.p, step);

            owner.p.stand(centre.north().getBottomCenter(), 180);
            old = install();
            girl = old.eris();
            man = old.guard();
            h.assertTrue(girl != null && man != null && !girl.shouldBeSaved() && !man.shouldBeSaved(),
                    "Both camp travellers must be transient");
            // Positive control: vanilla must actually unload a saveable neighbour and
            // read it back from entity storage. This stand is above both spawn boxes.
            witness = new ArmorStand(w, centre.getX()+.5, centre.getY()+5, centre.getZ()+.5);
            witness.setNoGravity(true);
            witnessId = witness.getUUID();
            bodies.add(witness);
            h.assertTrue(witness.shouldBeSaved() && w.addFreshEntity(witness), "Persistent unload control");
            h.assertTrue(w.getEntity(old.guardId) == man && w.getEntity(old.erisId) == girl,
                    "Both original world keys are in the visible entity table");
            for (var actor : List.of(girl, man, witness)) {
                h.assertTrue(w.getEntity(actor.getUUID()) == actor && manager.isLoaded(actor.getUUID())
                        && w.isPositionEntityTicking(actor.blockPosition()), "Visible admitted body before departure");
            }
            owner.disconnect();
            late.disconnect();
            left = w.getGameTime();
            phase = Phase.AWAY;
            releaseTicket();
        }

        private void waitForRetirement() {
            long age = w.getGameTime() - left;
            h.assertTrue(!w.players().contains(owner.p) && !w.players().contains(late.p),
                    "Neither reader may keep the pad visible");
            if (!witnessedHidden) {
                h.assertTrue(casts.get(w) == old && age < 200, "Camp did not go cold before the real idle timeout");
                if (!cold(girl) || !cold(man) || !cold(witness)) return;
                h.assertTrue(witness.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                        && !manager.isLoaded(witnessId), "Saveable neighbour did not unload");
                for (var actor : List.of(girl, man)) {
                    h.assertTrue(!actor.isRemoved() && manager.isLoaded(actor.getUUID())
                            && w.getEntity(actor.getUUID()) == null && w.getEntity(actor.getId()) == null,
                            "Hidden transient must still reserve its UUID: " + actor.getType());
                }
                witnessedHidden = true;
            }
            // The actual ServerTickEvent.Post runs FirstFire's 200-tick director.
            // Do not call discard on the pair or rewrite the director's clock here.
            if (casts.get(w) == old) {
                h.assertTrue(age < 230, "Idle camp was not collected by FirstFire.tick");
                return;
            }
            h.assertTrue(!casts.containsKey(w) && age >= 200 && old.eris() == null && old.guard() == null,
                    "Production cleanup must retire just this cast after the real grace period");
            for (var actor : List.of(girl, man)) {
                h.assertTrue(cold(actor) && actor.isRemoved() && !manager.isLoaded(actor.getUUID()),
                        "Cold cleanup leaked " + actor.getType() + " UUID " + actor.getUUID());
            }
            if (age < 300) return;
            phase = Phase.RELOAD;
            request();
        }

        // The flat server has no Fittoa generator. As in CampReturnGameTests only the road
        // planner is supplied; FirstFire.arrived and FirstFireParty.assemble do the actual work.
        private FirstFireParty install() throws Exception {
            var pair = party();
            h.assertTrue(pair.centre.equals(centre) && casts.putIfAbsent(w, pair) == null, "Exclusive surveyed camp");
            try {
                FirstFire.arrived(owner.p);
                h.assertTrue(pair.atCamp(), "A real arrival must assemble both camp actors");
                return pair;
            } finally {
                if (!pair.atCamp()) {
                    casts.remove(w, pair);
                    pair.discard();
                }
            }
        }

        private FirstFireParty party() throws Exception {
            return new FirstFireParty(owner.p, CompletableFuture.completedFuture(new FirstFireRoad.Plan(List.of(), -1, -1)));
        }

        private void returnToCamp() throws Exception {
            for (var id : List.of(old.erisId, old.guardId)) {
                h.assertTrue(!manager.isLoaded(id) && w.getEntity(id) == null,
                        "A stale section or reload stole the camp UUID " + id);
            }
            Entity readBack = w.getEntity(witnessId);
            h.assertTrue(readBack instanceof ArmorStand && readBack != witness
                    && readBack.blockPosition().equals(witness.blockPosition()), "Real entity I/O must also come back");
            bodies.add(readBack);
            owner.rejoin(centre.south());
            late.rejoin(centre);
            fresh = install();
            h.assertTrue(fresh != old && fresh.guardId.equals(old.guardId) && fresh.erisId.equals(old.erisId)
                    && fresh.guard() != man && fresh.eris() != girl && fresh.atCamp(), "Same world IDs, new bodies");
            FirstFire.arrived(late.p);
            h.assertTrue(casts.get(w) == fresh && fresh.atCamp(), "A second arrival reuses the pair");
            var target = CampReturn.Target.GATE.destination(atlas);
            for (var actor : List.of(fresh.guard(), fresh.eris())) {
                owner.p.stand(actor.blockPosition().south(2).getBottomCenter(), 180);
                int before = owner.p.received(RoaWaypointPayload.class).size();
                click(owner.p, actor);
                var packets = owner.p.received(RoaWaypointPayload.class);
                h.assertTrue(packets.size() > before && !packets.getLast().clear()
                        && packets.getLast().target().equals(target), "A new route from each reloaded speaker");
            }
            h.assertTrue(late.p.received(RoaWaypointPayload.class).isEmpty()
                    && FirstFireProgress.read(late.p).step() == Step.NEW, "The late reader has a separate conversation");
            owner.p.stand(centre.south().getBottomCenter(), 0);
            late.p.stand(centre.north().getBottomCenter(), 180);
            click(late.p, fresh.guard());
            h.assertTrue(FirstFire.engaged(late.p), "Interaction must start the actual conversation");
            spoke = w.getGameTime();
            phase = Phase.READING;
        }

        private void click(CampLessonProbe p, Entity target) {
            h.assertTrue(NpcDialogues.validSpeaker(p, target), "Normal speaker range and line of sight");
            var click = NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(
                    p, InteractionHand.MAIN_HAND, target, Vec3.ZERO));
            h.assertTrue(click.isCanceled(), "Expected a handled main-hand interaction");
        }

        private void verifyReply() throws Exception {
            h.assertTrue(w.getGameTime() - spoke < 30 && FirstFire.engaged(late.p) && fresh.atCamp(),
                    "The replacement session must stay live until its next server turn");
            var reader = late.p;
            if (!NpcDialogues.reading(reader)) return;
            var turn = reader.lastTurn();
            if (FirstFireProgress.read(reader).step() == Step.NEW) {
                h.assertTrue(turn.npcUuid().equals(reader.getUUID()) && !turn.choices().isEmpty()
                        && DialogueChannelChecks.hasPage(turn, FirstFire.LINE + "entry.opening_no_hearth"),
                        "A private opening for the new reader");
                reader.answer(turn, 0);
                h.assertTrue(FirstFireProgress.read(reader).step() == Step.ASK_FIRST, "Accept the real choice once");
                return;
            }
            var guard = fresh.guard();
            h.assertTrue(turn.npcId() == guard.getId() && turn.npcId() != man.getId() && turn.npcUuid().equals(old.guardId)
                    && w.getEntity(turn.npcId()) == guard && !turn.choices().isEmpty()
                    && DialogueChannelChecks.hasPage(turn, FirstFire.LINE + "r_blind_check"),
                    "The reply must come from the returned, clickable guard, not the original runtime ID");
            admission.verify();
            late.leave();
            h.assertFalse(FirstFire.engaged(reader) || NpcDialogues.reading(reader), "Reader lease released");
            staleCleanupCannotStealNewBodies();
            close();
            h.succeed();
        }

        // Simulate a different director winning the IDs before late camp cleanup.
        // Spawn a second real pair of the same types, poses and UUIDs, not merely a sheep.
        private void staleCleanupCannotStealNewBodies() throws Exception {
            late.p.stand(centre.south(2).getBottomCenter(), 180);
            var staleGirl = fresh.eris();
            var staleGuard = fresh.guard();
            staleGirl.discard();
            staleGuard.discard();
            other = party();
            h.assertTrue(other.assemble(), "An independent owner acquired the now-free IDs");
            var replacementGirl = other.eris();
            var replacementGuard = other.guard();
            bodies.add(replacementGirl);
            bodies.add(replacementGuard);
            h.assertTrue(replacementGirl != staleGirl && replacementGuard != staleGuard
                    && w.getEntity(fresh.erisId) == replacementGirl && w.getEntity(fresh.guardId) == replacementGuard,
                    "Install distinct replacements under the same UUIDs");
            fresh.discard();
            h.assertTrue(fresh.guard() == null && fresh.eris() == null && other.live()
                    && w.getEntity(fresh.erisId) == replacementGirl && w.getEntity(fresh.guardId) == replacementGuard
                    && !replacementGirl.isRemoved() && !replacementGuard.isRemoved(),
                    "Stale cleanup must not remove either foreign replacement");
        }

        private void close() {
            if (closed) return;
            closed = true;
            try (var scope = admission; var a = owner; var b = late) {
                if (scope != null) {
                    // End any pending turn before releasing its bodies. Never evict someone else's cast.
                    if (owner != null) owner.leave();
                    if (late != null) late.leave();
                }
            } catch (Exception ex) {
                throw new IllegalStateException("Could not close the camp fixture", ex);
            } finally {
                try {
                    for (var pair : new FirstFireParty[]{old, fresh, other}) {
                        if (pair == null) continue;
                        casts.remove(w, pair);
                        pair.discard();
                    }
                    // References, never a UUID search. A failing pre-fix run must not leak the hidden originals.
                    for (var body : bodies) if (!body.isRemoved()) body.discard();
                    if (witnessId != null && w.getEntity(witnessId) instanceof ArmorStand stand
                            && stand.blockPosition().equals(witness.blockPosition())) stand.discard();
                    // Only after the last assertion (or failure) may cleanup touch cold terrain.
                    for (var pos : floor) {
                        if (w.getBlockState(pos).is(Blocks.STONE)) w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                } finally {
                    releaseTicket();
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { close(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) {
            try { close(); }
            catch (RuntimeException cleanup) { test.getError().addSuppressed(cleanup); }
        }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { close(); }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Reuse the registered village probe, including its packet, receipt and per-UUID cleanup.
     * The in-memory channel is retained, but no player or view ticket stays in the level while away.
     * Only the two player probes use the removal/respawn API, never the NPCs or the witness. */
    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;
        final List<ServerPlayer> players;
        final Map<UUID, ServerPlayer> ids;

        @SuppressWarnings("unchecked")
        Visitor(ServerLevel w, BlockPos spot) throws ReflectiveOperationException {
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            var probe = field(type, "p");
            var roster = field(type, "players");
            var byId = field(type, "ids");
            host = (AutoCloseable) ctor.newInstance(w, spot);
            p = (CampLessonProbe) probe.get(host);
            players = (List<ServerPlayer>) roster.get(host);
            ids = (Map<UUID, ServerPlayer>) byId.get(host);
        }

        void leave() {
            var e = new PlayerEvent.PlayerLoggedOutEvent(p);
            FirstFire.logout(e);
            NpcDialogues.logout(e);
            PlayerDiary.logout(e);
        }

        void disconnect() {
            leave();
            var level = p.serverLevel();
            level.removePlayerImmediately(p, Entity.RemovalReason.UNLOADED_WITH_PLAYER);
            if (!players.remove(p) || !ids.remove(p.getUUID(), p) || level.players().contains(p)
                    || level.getEntity(p.getUUID()) != null) throw new IllegalStateException("Probe still online");
        }

        void rejoin(BlockPos at) {
            var level = p.serverLevel();
            if (!p.isRemoved() || ids.containsKey(p.getUUID()) || players.contains(p) || level.getEntity(p.getUUID()) != null)
                throw new IllegalStateException("Another player owns this admission");
            p.revive();
            p.stand(at.getBottomCenter(), 180);
            level.addRespawnedPlayer(p);
            if (level.getEntity(p.getUUID()) != p) throw new IllegalStateException("Traveller did not return");
            ids.put(p.getUUID(), p);
            players.add(p);
        }

        @Override public void close() throws Exception { host.close(); }
    }

    private TravelHiddenActorsGameTests() {}
}
