package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;

import dev.joblessreincarnation.JoblessReincarnation;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.UUID;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ExcursionColdReturnGameTests {
    private enum Case {
        FOREIGN,
        LIMIT,
        HIDDEN,
        SOURCE_VISIBLE,
        HOME_VISIBLE,
        INTERRUPT,
        OCCUPIED,
        INCOMPLETE
    }

    private static final int TIMEOUT = 30000;
    private static final String MARK = "jr_cold_original";
    private static Scene active;

    @GameTest(template = "empty", batch = "coldForeignWindow", timeoutTicks = TIMEOUT)
    public static void originalHorseReturnsFromColdEndStorageWithinOneLookup(GameTestHelper h) {
        start(h, Case.FOREIGN);
    }

    @GameTest(template = "empty", batch = "coldLimitFallback", timeoutTicks = TIMEOUT)
    public static void coldHomeIsReadyOnTheActualLastBudgetTick(GameTestHelper h) {
        start(h, Case.LIMIT);
    }

    @GameTest(template = "empty", batch = "coldLegacyProbe", timeoutTicks = TIMEOUT)
    public static void exhaustedLegacyPairComesHomeFromDiskOnOneUnseenProbe(GameTestHelper h) {
        start(h, Case.HIDDEN);
    }

    @GameTest(template = "empty", batch = "coldVisibleSource", timeoutTicks = TIMEOUT)
    public static void visibleSourceDefersTheSamePairUntilTheNextUnseenWindow(GameTestHelper h) {
        start(h, Case.SOURCE_VISIBLE);
    }

    @GameTest(template = "empty", batch = "coldVisibleHome", timeoutTicks = TIMEOUT)
    public static void visibleDestinationDefersTheSamePairUntilTheNextUnseenWindow(
            GameTestHelper h) {
        start(h, Case.HOME_VISIBLE);
    }

    @GameTest(template = "empty", batch = "coldViewerArrives", timeoutTicks = TIMEOUT)
    public static void anObserverArrivingDuringAProbeReleasesItsRealTickets(GameTestHelper h) {
        start(h, Case.INTERRUPT);
    }

    @GameTest(template = "empty", batch = "coldOccupiedHome", timeoutTicks = TIMEOUT)
    public static void occupiedLandingsCannotMoveEitherOriginalOrHoldTicketsBetweenWindows(
            GameTestHelper h) {
        start(h, Case.OCCUPIED);
    }

    @GameTest(template = "empty", batch = "coldIncompleteHalo", timeoutTicks = TIMEOUT)
    public static void oneMissingFullNeighbourPreventsProbeTicketsAndGeneration(GameTestHelper h) {
        start(h, Case.INCOMPLETE);
    }

    private static void start(GameTestHelper h, Case kind) {
        var scene = new Scene(h, kind);
        try {
            scene.source.prepare();
            scene.home.prepare();
            h.onEachTick(scene::tick);
        } catch (RuntimeException | Error error) {
            scene.close();
            throw error;
        }
    }

    // The optional evidence-only JVM observer calls this at the actual product scan invocation.
    // Coordinates of the two watched halos are disjoint, including in the cross-dimension trial.
    public static void observeScan(ChunkPos pos) {
        Scene scene = active;
        if (scene == null || !scene.armed) return;
        var area =
                scene.source.centre.getChessboardDistance(pos) <= 3
                        ? scene.source
                        : scene.home.centre.getChessboardDistance(pos) <= 3 ? scene.home : null;
        if (area == null) return;
        if (area.firstRead < 0) {
            area.firstRead = scene.now();
            area.firstLoaded = area.loaded();
            area.firstPrep = ExcursionColdHalo.allTickets(scene.world, true);
            scene.log(
                    "firstProductScan region="
                            + area.level.dimension().location()
                            + " "
                            + area.centre
                            + " at="
                            + pos
                            + " tick="
                            + area.firstRead
                            + " loaded="
                            + area.firstLoaded
                            + "/49 setupTickets="
                            + area.firstPrep);
        }
        if (area == scene.source && scene.kind == Case.INCOMPLETE)
            scene.lastSourceRead = scene.now();
    }

    // Capture completion after the real server-tick handler and before the next tick unloads the
    // originals.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void sample(ServerTickEvent.Post event) {
        var scene = active;
        if (scene != null && scene.armed && scene.world.getServer() == event.getServer())
            scene.sample();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void originalLoaded(EntityJoinLevelEvent event) {
        var scene = active;
        if (scene == null || !scene.armed || !event.loadedFromDisk()) return;
        var entity = event.getEntity();
        if (entity instanceof RoxyTutorEntity tutor && tutor.getUUID().equals(scene.teacherId)) {
            scene.diskTutor = tutor;
        } else if (entity instanceof CaravaggioEntity horse
                && horse.getUUID().equals(scene.horseId)
                && event.getLevel() == scene.source.level) {
            scene.diskHorse = horse;
        } else return;
        scene.log(
                "original loaded from entity storage "
                        + entity.getUUID()
                        + " "
                        + event.getLevel().dimension().location());
    }

    private static final class Scene {
        final GameTestHelper h;
        final Case kind;
        final ServerLevel world;
        final ExcursionColdHalo source, home;
        final ExcursionTestVillage v;
        final UUID trip = UUID.randomUUID(), mark = UUID.randomUUID();
        UUID teacherId, horseId, villageId, blockerId;
        RoxyTutorEntity diskTutor;
        CaravaggioEntity diskHorse;
        long respawnDay, lastPacedTick;
        BlockPos pasture;
        final boolean spectatorRule;
        int phase, peak, windows, occupiedDecisions;
        long armedAt,
                openAt = -1,
                lastClose = -1,
                firstOpen = -1,
                longest,
                gap = -1,
                lastSourceRead = -1,
                interruptAt = -1;
        int count;
        boolean armed,
                closed,
                returned,
                horseReturned,
                teacherWentHome,
                horseWentHome,
                visibleMoved,
                identityError,
                waitingForPlayer;
        long returnAt = -1, horseReturnAt = -1, occupiedReadyAt = -1;
        Vec3 finalTeacher, finalHorse;
        CompoundTag receipt;

        Scene(GameTestHelper h, Case kind) {
            this.h = h;
            this.kind = kind;
            world = h.getLevel();
            // Distinct saved regions on repeat invocations also keep the intentionally partial halo
            // fresh.
            int x = 42000 + Math.floorMod(UUID.randomUUID().hashCode(), 120000);
            int z = -32000 - Math.floorMod(UUID.randomUUID().hashCode(), 90000);
            home = new ExcursionColdHalo(world, new ChunkPos(x, z), false);
            var origin = kind == Case.FOREIGN ? world.getServer().getLevel(Level.END) : world;
            source =
                    new ExcursionColdHalo(
                            origin, new ChunkPos(x + 71, z + 33), kind == Case.INCOMPLETE);
            v = new ExcursionTestVillage(h, home.centre.getBlockAt(12, 222, 10));
            spectatorRule =
                    world.getGameRules().getBoolean(GameRules.RULE_SPECTATORSGENERATECHUNKS);
        }

        long now() {
            return world.getGameTime();
        }

        void log(String s) {
            JoblessReincarnation.LOGGER.info("[return-audit] {} {}", kind, s);
        }

        void tick() {
            if (closed) return;
            try {
                if (h.getTick() >= TIMEOUT - 5)
                    h.fail("Cold fixture timed out in phase " + phase + " " + state());
                switch (phase) {
                    case 0 -> {
                        if (source.ready() && home.ready()) installActors();
                    }
                    case 1 -> {
                        if (!source.level.areEntitiesLoaded(source.centre.toLong())
                                || source.level.getEntity(horseId) != v.horse
                                || !v.horse.onGround()
                                || !v.teacher.onGround()) return;
                        // Keep the live trip inert while the save and two engine unloads complete.
                        world.save(null, true, false);
                        if (source.level != world) source.level.save(null, true, false);
                        source.release();
                        home.release();
                        phase = 2;
                    }
                    case 2 -> {
                        if (!source.cold()
                                || !home.cold()
                                || world.getEntity(teacherId) != null
                                || source.level.getEntity(horseId) != null) return;
                        world.save(null, true, false);
                        if (source.level != world) source.level.save(null, true, false);
                        source.readDisk();
                        home.readDisk();
                        phase = 3;
                    }
                    case 3 -> {
                        if (source.diskFull() < 0 || home.diskFull() < 0) return;
                        h.assertTrue(
                                source.diskFull() == (source.incomplete ? 48 : 49)
                                        && home.diskFull() == 49,
                                "Actual serialized FULL status count "
                                        + source.diskFull()
                                        + "/"
                                        + home.diskFull());
                        if (kind == Case.FOREIGN && Math.floorMod(now(), 600) != 595) return;
                        arm();
                    }
                    case 4 -> check();
                    case 5 -> {
                        if (source.diskFull() < 0) return;
                        h.assertTrue(
                                source.diskFull() == 48,
                                "The unproven corner stayed below FULL after both attempts");
                        finish();
                    }
                }
            } catch (RuntimeException | Error error) {
                log("FAIL phase=" + phase + " " + state() + " " + error);
                close();
                throw error;
            }
        }

        void installActors() {
            v.install();
            teacherId = v.teacher.getUUID();
            horseId = v.horse.getUUID();
            h.assertTrue(
                    ExcursionTravel.begin(world, trip, v.teacher, v.horse),
                    "The canonical village pair really departed");
            var data = ExcursionTravelData.get(world);
            pasture = data.pasture;
            villageId = data.village;
            respawnDay = data.respawnDay;
            for (var c : new BlockPos[] {v.home, pasture})
                for (int dx = -7; dx <= 7; dx++)
                    for (int dz = -7; dz <= 7; dz++)
                        world.setBlock(
                                c.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            for (int dx = -7; dx <= 7; dx++)
                for (int dz = -5; dz <= 5; dz++) {
                    var at = source.feet.offset(dx, 0, dz);
                    source.level.setBlock(at.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                    if (Math.abs(dx) == 7 || Math.abs(dz) == 5)
                        for (int dy = 0; dy < 3; dy++)
                            source.level.setBlock(
                                    at.above(dy), Blocks.STONE.defaultBlockState(), 2);
                }
            v.teacher.getPersistentData().putUUID(MARK, mark);
            v.horse.getPersistentData().putUUID(MARK, mark);
            if (kind == Case.FOREIGN) {
                v.teacher.moveTo(Vec3.atBottomCenterOf(v.home));
                h.assertTrue(
                        v.horse.returnSameHorse(
                                source.level, Vec3.atBottomCenterOf(source.feet.east(2))),
                        "The original horse moved into the separate dimension through its real"
                                + " entity registration");
            } else {
                v.teacher.moveTo(Vec3.atBottomCenterOf(source.feet.west(2)));
                v.horse.moveTo(Vec3.atBottomCenterOf(source.feet.east(2)));
            }
            v.teacher.setOnGround(true);
            v.horse.setOnGround(true);
            if (kind == Case.OCCUPIED) {
                // All candidates have headroom and solid footing, but only this grass tile is a
                // horse
                // landing. Its blocker is a real persisted entity and is reloaded with the
                // destination.
                for (int dx = -6; dx <= 6; dx++)
                    for (int dz = -6; dz <= 6; dz++)
                        if (dx != 0 || dz != 0)
                            world.setBlock(
                                    pasture.offset(dx, -1, dz),
                                    Blocks.STONE.defaultBlockState(),
                                    2);
                var p = Vec3.atBottomCenterOf(pasture);
                var blocker = new ArmorStand(world, p.x, p.y, p.z);
                blocker.setNoGravity(true);
                h.assertTrue(
                        world.addFreshEntity(blocker),
                        "Registered the actual occupant on the sole legal grass landing");
                blockerId = blocker.getUUID();
            }
            phase = 1;
        }

        void arm() {
            h.assertTrue(
                    source.cold()
                            && home.cold()
                            && ExcursionColdHalo.allTickets(world, true) == 0
                            && ExcursionColdHalo.allTickets(world, false) == 0,
                    "Both halos and both original actors unloaded with zero preparation and return"
                            + " tickets");
            var d = ExcursionTravelData.get(world);
            h.assertTrue(
                    d.horseLast != null
                            && new ChunkPos(d.horseLast.pos()).equals(source.centre)
                            && d.teacherLast != null
                            && new ChunkPos(d.teacherLast.pos())
                                    .equals(kind == Case.FOREIGN ? home.centre : source.centre),
                    "Real engine entity-unload receipts identify the two saved sections: "
                            + d.teacherLast
                            + " / "
                            + d.horseLast);
            receipt = d.save(new CompoundTag(), world.registryAccess());
            receipt.remove("next_probe_at");
            receipt.putInt(
                    "return_ticks",
                    switch (kind) {
                        case FOREIGN -> 0;
                        case LIMIT -> 11820;
                        default -> 11760;
                    });
            receipt.putInt("rest", kind == Case.FOREIGN || kind == Case.LIMIT ? 0 : 240);
            ExcursionTravel.unload(world);
            // Save the old-format receipt itself, then re-read the .dat through vanilla storage.
            var legacy =
                    new SavedData() {
                        @Override
                        public CompoundTag save(CompoundTag nbt, HolderLookup.Provider registries) {
                            return receipt.copy();
                        }
                    };
            var storage = world.getDataStorage();
            legacy.setDirty();
            storage.set(ExcursionTravelData.NAME, legacy);
            storage.save();
            net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
            try {
                var disk =
                        storage.readTagFromDisk(
                                        ExcursionTravelData.NAME,
                                        null,
                                        SharedConstants.getCurrentVersion()
                                                .getDataVersion()
                                                .getVersion())
                                .getCompound("data");
                h.assertTrue(
                        disk.equals(receipt)
                                && disk.getInt("version") == 1
                                && !disk.contains("next_probe_at"),
                        "The complete v1 receipt was actually persisted and read back");
                var restored = ExcursionTravelData.load(disk, world.registryAccess());
                storage.set(ExcursionTravelData.NAME, restored);
                h.assertTrue(
                        trip.equals(restored.session)
                                && teacherId.equals(restored.teacher)
                                && horseId.equals(restored.horse)
                                && (kind == Case.FOREIGN
                                        || kind == Case.LIMIT
                                        || restored.returnTicks == 12000),
                        "Loading the old receipt preserved both identities and the exhausted"
                                + " obligation");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            world.getGameRules()
                    .getRule(GameRules.RULE_SPECTATORSGENERATECHUNKS)
                    .set(false, world.getServer());
            v.viewer =
                    new FakePlayer(world, new GameProfile(UUID.randomUUID(), "JRColdWitness")) {
                        @Override
                        public boolean isSpectator() {
                            return true;
                        }
                    };
            v.viewer.moveTo(
                    kind == Case.HOME_VISIBLE
                            ? near(home)
                            : kind == Case.SOURCE_VISIBLE ? near(source) : far());
            waitingForPlayer = kind == Case.HIDDEN;
            if (!waitingForPlayer) world.addNewPlayer(v.viewer);
            active = this;
            armed = true;
            armedAt = now();
            phase = 4;
            log(
                    "armed tick="
                            + armedAt
                            + " diskFull="
                            + source.diskFull()
                            + "/"
                            + home.diskFull()
                            + " loaded=0/0 setup=0 return=0"
                            + " source="
                            + source.centre
                            + " home="
                            + home.centre
                            + " teacher="
                            + teacherId
                            + " horse="
                            + horseId
                            + " trip="
                            + trip
                            + " marker="
                            + mark);
        }

        Vec3 far() {
            return h.absoluteVec(new Vec3(2, 2, 2));
        }

        Vec3 near(ExcursionColdHalo region) {
            return Vec3.atBottomCenterOf(region.feet.south(32));
        }

        boolean visibleTrial() {
            return kind == Case.HOME_VISIBLE || kind == Case.SOURCE_VISIBLE;
        }

        boolean marked(Mob m) {
            return m != null
                    && mark.equals(
                            m.getPersistentData().hasUUID(MARK)
                                    ? m.getPersistentData().getUUID(MARK)
                                    : null);
        }

        void sample() {
            var d = ExcursionTravelData.existing(world);
            int held = ExcursionColdHalo.allTickets(world, false);
            peak = Math.max(peak, held);
            if (held > 0 && count == 0) {
                openAt = now();
                windows++;
                if (firstOpen < 0) firstOpen = now();
                if (lastClose >= 0) gap = now() - lastClose;
                log("tickets opened elapsed=" + (now() - armedAt) + " actual=" + held);
            }
            if (held == 0 && count > 0) {
                lastClose = now();
                longest = Math.max(longest, now() - openAt);
                log(
                        "tickets withdrawn elapsed="
                                + (now() - armedAt)
                                + " width="
                                + (now() - openAt)
                                + " actual=0");
            }
            count = held;
            var t = world.getEntity(teacherId) instanceof RoxyTutorEntity tutor ? tutor : null;
            var horse = world.getEntity(horseId) instanceof CaravaggioEntity m ? m : null;
            if (kind == Case.OCCUPIED
                    && t != null
                    && horse != null
                    && source.sectionReady()
                    && home.sectionReady()) {
                if (count > 0 && occupiedReadyAt < 0) occupiedReadyAt = now();
                var blocker = world.getEntity(blockerId);
                if (lastClose == now()
                        && blocker instanceof ArmorStand
                        && blocker.getBoundingBox()
                                .intersects(
                                        horse.getDimensions(horse.getPose())
                                                .makeBoundingBox(Vec3.atBottomCenterOf(pasture)))) {
                    occupiedDecisions++;
                    log(
                            "occupied decision elapsed="
                                    + (now() - armedAt)
                                    + " actorsAndLandingsTicking=true blocker="
                                    + blockerId
                                    + " tickets=0");
                }
            }
            if (count == 0) occupiedReadyAt = -1;
            boolean tHome = t != null && marked(t) && t.insideHome(t.position()) && t.onGround();
            boolean hHome =
                    horse != null
                            && marked(horse)
                            && horse.position().distanceToSqr(Vec3.atBottomCenterOf(pasture)) <= 36
                            && world.getBlockState(horse.blockPosition().below())
                                    .is(Blocks.GRASS_BLOCK);
            if ((tHome && t != diskTutor) || (hHome && horse != diskHorse)) identityError = true;
            teacherWentHome |= tHome;
            horseWentHome |= hHome;
            if (d == null
                    || !horseId.equals(d.horse)
                    || !villageId.equals(d.village)
                    || d.respawnDay != respawnDay
                    || d.session != null
                            && (!trip.equals(d.session)
                                    || !teacherId.equals(d.teacher)
                                    || d.teacherLost
                                    || d.tripHorseLost)) identityError = true;
            if (hHome && kind == Case.FOREIGN && !horseReturned) {
                horseReturned = true;
                horseReturnAt = now();
                finalHorse = horse.position();
                log(
                        "original foreign horse at pasture elapsed="
                                + (horseReturnAt - armedAt)
                                + " cycle="
                                + Math.floorMod(horseReturnAt, 600)
                                + " foreignTickets="
                                + ExcursionColdHalo.tickets(source.level, false));
            }
            if (d != null && d.session == null && tHome && hHome && !returned) {
                returned = true;
                returnAt = now();
                finalTeacher = t.position();
                finalHorse = horse.position();
            }
        }

        void check() {
            long elapsed = now() - armedAt;
            if (waitingForPlayer) {
                h.assertTrue(
                        world.players().isEmpty()
                                && count == 0
                                && peak == 0
                                && !returned
                                && !identityError,
                        "An empty Overworld keeps the old obligation dormant with zero engine"
                                + " tickets");
                if (elapsed >= 200) {
                    log(
                            "dimensionEmptyTicks="
                                    + elapsed
                                    + " actualTickets=0; distant observer entered");
                    waitingForPlayer = false;
                    world.addNewPlayer(v.viewer);
                    armedAt = now();
                }
                return;
            }
            // GameTestServer otherwise burns the entire streaming window in a few milliseconds.
            // Pace only actual I/O windows at normal dedicated-server speed. Cooldown ticks still
            // go through every vanilla tick and every ticket check at the runner's usual speed.
            boolean ioWindow =
                    kind == Case.FOREIGN
                            ? !horseReturned
                            : kind == Case.LIMIT
                                    || count > 0
                                    || (elapsed % 6000 < 150
                                                    || visibleTrial()
                                                            && elapsed >= 6200
                                                            && elapsed < 6350)
                                            && (!visibleTrial() || visibleMoved);
            if (ioWindow) {
                long wait = lastPacedTick + 50_000_000L - System.nanoTime();
                if (wait > 0)
                    try {
                        Thread.sleep(Duration.ofNanos(wait));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                lastPacedTick = System.nanoTime();
            }
            h.assertTrue(
                    !identityError && peak <= 4 && ExcursionColdHalo.allTickets(world, true) == 0,
                    "Original identities or measured ticket cap changed: " + state());
            if (kind == Case.FOREIGN) {
                if (horseReturned) {
                    h.assertTrue(
                            Math.floorMod(horseReturnAt, 600) < 200
                                    && horseReturnAt - armedAt <= 205
                                    && source.level.getEntity(horseId) == null,
                            "The same marked horse returned within the first native 200/600 clock"
                                    + " window");
                    h.assertValueEqual(
                            ExcursionColdHalo.tickets(source.level, false),
                            0,
                            "Foreign lease released on retrieval");
                    if (returned && count == 0) {
                        verifyReads();
                        finish();
                        return;
                    }
                    if (elapsed > 1100)
                        h.fail(
                                "Foreign lookup succeeded but the home obligation did not finish: "
                                        + state());
                    return;
                }
                if (elapsed > 205)
                    h.fail(
                            "The original foreign horse missed its first cold lookup window: "
                                    + state());
                return;
            }
            if (kind == Case.LIMIT) {
                if (returned) {
                    h.assertTrue(
                            returnAt - armedAt <= 180 && count == 0,
                            "Both original actors were safely home by the actual budget limit");
                    verifyReads();
                    finish();
                    return;
                }
                if (elapsed > 180)
                    h.fail("Cold endpoints missed the 12000-tick fallback: " + state());
                return;
            }
            h.assertTrue(
                    count == 0 || now() - openAt <= 120,
                    "A short exhausted lease outlived its 120-tick window");
            if (visibleTrial() && !visibleMoved) {
                h.assertTrue(
                        peak == 0 && !teacherWentHome && !horseWentHome,
                        "A visible endpoint cannot acquire a probe or move an original");
                if (elapsed >= 6200) {
                    v.viewer.moveTo(far());
                    visibleMoved = true;
                    log("observer left after " + elapsed + " ticks with zero leases");
                }
            }
            if (kind == Case.INTERRUPT && interruptAt < 0 && count > 0) {
                v.viewer.moveTo(near(source));
                interruptAt = now();
            }
            if (kind == Case.INTERRUPT && interruptAt >= 0 && now() > interruptAt)
                h.assertTrue(
                        count == 0 && !horseWentHome && !teacherWentHome,
                        "Seeing the live source revoked the probe on the next server post");
            if (kind == Case.OCCUPIED || kind == Case.INTERRUPT || kind == Case.INCOMPLETE) {
                h.assertTrue(
                        !returned && !horseWentHome && !teacherWentHome,
                        "An unsafe check moved one of the originals");
                h.assertTrue(
                        occupiedReadyAt < 0 || now() - occupiedReadyAt <= 1,
                        "Both originals and occupied landings were ready but the tickets survived");
                if (kind == Case.INCOMPLETE)
                    h.assertTrue(peak == 0, "An incomplete halo cannot issue any probe tickets");
                if (elapsed >= 6250) {
                    if (kind == Case.OCCUPIED)
                        h.assertTrue(
                                windows == 2
                                        && occupiedDecisions == 2
                                        && gap >= 5800
                                        && count == 0
                                        && longest <= 120,
                                "Two short occupied-site probes must be separated by zero actual"
                                        + " tickets: "
                                        + state());
                    if (kind == Case.INTERRUPT)
                        h.assertTrue(
                                interruptAt >= 0 && count == 0 && windows == 1,
                                "The observer interrupted a real lease and prevented the next one");
                    verifyReads();
                    if (kind == Case.INCOMPLETE) {
                        h.assertTrue(
                                !Boolean.getBoolean("jr.audit.scan")
                                        || lastSourceRead - armedAt >= 5900,
                                "Missing disk proof was rechecked in the next window");
                        source.readDisk();
                        phase = 5;
                    } else finish();
                }
                return;
            }
            if (returned) {
                h.assertTrue(
                        count == 0
                                && peak > 0
                                && windows == 1
                                && longest <= 120
                                && (!visibleTrial() || visibleMoved && returnAt - armedAt >= 6200),
                        "Completion withdrew every short-lived ticket");
                verifyReads();
                finish();
                return;
            }
            if (elapsed > (visibleTrial() ? 12330 : 150))
                h.fail("Exhausted original pair missed the expected unseen probe: " + state());
        }

        void verifyReads() {
            if (!Boolean.getBoolean("jr.audit.scan")) return;
            for (var region : new ExcursionColdHalo[] {source, home}) {
                // A negative proof may short-circuit the batch before checking its other endpoint.
                if (kind == Case.INCOMPLETE && region == home && region.firstRead < 0) continue;
                h.assertTrue(
                        region.firstRead >= armedAt
                                && region.firstLoaded == 0
                                && region.firstPrep == 0,
                        "The first real product scan must begin on a fully unloaded halo: "
                                + region.centre
                                + " read="
                                + region.firstRead
                                + " loaded="
                                + region.firstLoaded
                                + " setup="
                                + region.firstPrep);
            }
        }

        String state() {
            return "elapsed="
                    + (now() - armedAt)
                    + " held="
                    + count
                    + " peak="
                    + peak
                    + " windows="
                    + windows
                    + " maxWidth="
                    + longest
                    + " gap="
                    + gap
                    + " return="
                    + (returnAt < 0 ? -1 : returnAt - armedAt)
                    + " teacherAt="
                    + finalTeacher
                    + " horseAt="
                    + finalHorse;
        }

        void finish() {
            log("PASS " + state() + " teacher=" + teacherId + " horse=" + horseId);
            close();
            h.succeed();
        }

        void close() {
            if (closed) return;
            closed = true;
            armed = false;
            if (active == this) active = null;
            source.release();
            home.release();
            ExcursionTravel.unload(world);
            if (teacherId != null && world.getEntity(teacherId) instanceof Mob t) t.discard();
            if (blockerId != null && world.getEntity(blockerId) instanceof ArmorStand blocker)
                blocker.discard();
            if (horseId != null)
                for (var level : world.getServer().getAllLevels())
                    if (level.getEntity(horseId) instanceof CaravaggioEntity m) m.discard();
            world.getGameRules()
                    .getRule(GameRules.RULE_SPECTATORSGENERATECHUNKS)
                    .set(spectatorRule, world.getServer());
            v.close();
        }
    }

    private ExcursionColdReturnGameTests() {}
}
