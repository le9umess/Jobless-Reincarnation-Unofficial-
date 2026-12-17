package dev.joblessreincarnation.magic;

import com.mojang.authlib.GameProfile;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationRecallPayload;
import dev.joblessreincarnation.network.GraduationRecallSlots;
import dev.joblessreincarnation.npc.IcicleCourse;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.UUID;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationStormCastingGameTests {
    private static final class Trial implements GraduationStormCasting.Listener {
        final GameTestHelper h;
        final FakePlayer p;
        final UUID session = UUID.randomUUID();
        final GraduationStormCasting turn;
        final Tag ordinaryBar;
        final long start;
        int changes, passes, retirements;
        GraduationStormCasting.Method passedBy;
        GraduationStormCasting.Failure failure;
        GraduationStormCasting.Notice notice;

        Trial(GameTestHelper h, int mana) {
            this(h, mana, new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ExamStorm")));
        }

        Trial(GameTestHelper h, int mana, FakePlayer owner) {
            this.h = h;
            var world = h.getLevel();
            p = owner;
            var centre = h.absoluteVec(new Vec3(2.5, 2, 2.5));
            p.setPos(centre);
            p.getAbilities().instabuild = false;
            p.setItemInHand(
                    InteractionHand.MAIN_HAND,
                    ModContent.TRAINING_STAFF.get().getDefaultInstance());
            p.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
            for (var spell : SpellCatalog.values())
                p.getData(ModAttachments.KNOWLEDGE).learn(spell.id());
            p.setData(ModAttachments.MANA, new ManaData(mana, 100, 0, 0));
            SpellCatalog.normalizeSelection(p);
            var data = p.getData(ModAttachments.CASTING);
            h.assertTrue(
                    SpellCasting.moveSlot(p, SpellCatalog.ICICLE_FIELD.id(), 1, data.revision()),
                    "Moved ice to a non-default slot");
            SpellCasting.select(p, SpellCatalog.EARTH_WALL.id());
            ordinaryBar = CastingData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
            var field =
                    new GraduationStormCasting.Field(
                            world,
                            centre,
                            BlockPos.containing(centre).north(10),
                            BlockPos.containing(centre).east(9));
            turn = GraduationStormCasting.openTurn(p, session, field, this);
            h.assertTrue(
                    turn != null && turn.snapshot().temporarySlot() == 1,
                    "Lend the actual bound ice slot");
            start = world.getGameTime();
        }

        int mana() {
            return p.getData(ModAttachments.MANA).mana();
        }

        void use() {
            ModContent.TRAINING_STAFF.get().use(p.level(), p, InteractionHand.MAIN_HAND);
            h.assertTrue(p.isUsingItem(), "Real staff use started");
        }

        void choose(ResourceLocation id) {
            var s = turn.snapshot();
            for (int i = 0; i < CastingData.SLOT_COUNT; i++)
                if (id.equals(GraduationRecallSlots.spellAt(p, s.temporarySlot(), i))) {
                    int before = changes;
                    long revision =
                            GraduationStormCasting.recall(p, session, s.selectionRevision(), i, id);
                    h.assertTrue(
                            revision > s.selectionRevision()
                                    && changes > before
                                    && turn.snapshot().selected().equals(id),
                            "Choice acknowledged");
                    int accepted = changes;
                    h.assertTrue(
                            GraduationStormCasting.recall(p, session, s.selectionRevision(), i, id)
                                            == revision
                                    && changes > accepted,
                            "Stale same-session selection republishes the actual choice");
                    return;
                }
            h.fail("Missing effective slot " + id);
        }

        void ordinary(SpellCatalog spell) {
            use();
            h.assertTrue(
                    SpellCatalog.active(p) == spell
                            && SpellCasting.release(p, p.getMainHandItem(), spell.chantTicks(p)),
                    "The effective ordinary spell committed through the staff");
            p.stopUsingItem();
        }

        void done() {
            turn.close();
            h.assertTrue(
                    !GraduationStormCasting.active(p)
                            && ordinaryBar.equals(
                                    CastingData.CODEC
                                            .encodeStart(
                                                    NbtOps.INSTANCE,
                                                    p.getData(ModAttachments.CASTING))
                                            .getOrThrow()),
                    "Original selection, previous spell and nine saved slots survived");
            h.succeed();
        }

        @Override
        public boolean commitPass(UUID id, long attempt, GraduationStormCasting.Method method) {
            h.assertTrue(
                    session.equals(id) && turn.snapshot().attempt() == attempt,
                    "Same attempt passed");
            passes++;
            passedBy = method;
            return true;
        }

        @Override
        public void failed(UUID id, long attempt, GraduationStormCasting.Failure why) {
            failure = why;
        }

        @Override
        public void changed(UUID id) {
            changes++;
        }

        @Override
        public void retired(UUID id, ServerPlayer recipient) {
            h.assertTrue(session.equals(id) && recipient.connection == p.connection, "END belongs to the original turn and connection");
            retirements++;
        }

        @Override
        public void notice(UUID id, GraduationStormCasting.Notice cause, int cost) {
            notice = cause;
        }
    }

    @GameTest(template = "empty", batch = "aquaHeartiaTrial")
    public static void aquaHeartiaCannotStartAnExaminationCast(GameTestHelper h) {
        var trial = new Trial(h, 100);
        var training = trial.p.getMainHandItem();
        try {
            var aqua = ModContent.AQUA_HEARTIA.get();
            trial.p.setItemInHand(InteractionHand.MAIN_HAND, aqua.getDefaultInstance());
            var before = trial.turn.snapshot();
            aqua.use(trial.p.level(), trial.p, InteractionHand.MAIN_HAND);
            h.assertTrue(!trial.p.isUsingItem() && trial.mana() == 100
                            && trial.turn.snapshot().attempt() == before.attempt()
                            && trial.turn.snapshot().phase() == before.phase(),
                    "Aqua Heartia cannot start the trial or spend its mana");
            trial.p.setItemInHand(InteractionHand.MAIN_HAND, training);
            trial.use();
            h.assertTrue(trial.turn.snapshot().attempt() == before.attempt() + 1,
                    "The same trial still starts with the original training staff");
        } finally {
            trial.p.stopUsingItem();
            trial.turn.close();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "g01StormRecallRetirement")
    public static void losingIceSlotDuringRecallBlocksTheNextVanillaUse(GameTestHelper h) {
        var owner = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ExamRecall"));
        var link = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(link);
        NetworkRegistry.configureMockConnection(link);
        owner.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), link, owner,
                CommonListenerCookie.createInitial(owner.getGameProfile(), false));
        var trial = new Trial(h, 100, owner);
        try {
            var snapshot = trial.turn.snapshot();
            var saved = (CompoundTag) trial.ordinaryBar.copy();
            saved.getList("recallSlots", Tag.TAG_STRING).set(snapshot.temporarySlot(), StringTag.valueOf(""));
            var changedBar = CastingData.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
            owner.setData(ModAttachments.CASTING, changedBar);
            h.assertTrue(IcicleLesson.qualified(owner) && changedBar.revision() != snapshot.barRevision()
                            && GraduationRecallSlots.trialSlot(owner) == -1,
                    "The qualified student kept their saved spell but lost the borrowed ice slot");

            owner.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new GraduationRecallPayload(
                    trial.session, snapshot.selectionRevision(), snapshot.temporarySlot(), GraduationRecallSlots.TRIAL_SPELL, 1)));
            h.assertFalse(GraduationStormCasting.active(owner), "The recall handler itself closes the invalid layout");
            owner.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new GraduationRecallPayload.Retired(UUID.randomUUID())));
            owner.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 1, 0, 0));
            h.assertTrue(!owner.isUsingItem() && SpellCatalog.active(owner) == null,
                    "The immediately following vanilla use cannot start the saved spell before the matching END receipt");
            trial.turn.close();
            h.assertValueEqual(trial.retirements, 1, "Later director cleanup sends no duplicate END");
            owner.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new GraduationRecallPayload.Retired(trial.session)));
            owner.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 2, 0, 0));
            h.assertTrue(owner.isUsingItem() && SpellCatalog.active(owner) == SpellCatalog.EARTH_WALL,
                    "A new vanilla use after the receipt starts the original saved spell");
        } finally {
            trial.turn.close();
            owner.stopUsingItem();
            GraduationRecallPayload.opened(owner);
            channel.finishAndReleaseAll();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "g01StormLowManaRetry", timeoutTicks = 1000)
    public static void unpaidInfusionAllowsANaturallyRecoveredSecondCloudInTheSameTurn(GameTestHelper h) {
        int opening = MagicConfig.EXAM_STORM_OPENING_COST.getAsInt();
        int regen = MagicConfig.REGEN_PER_SECOND.getAsInt();
        int delay = MagicConfig.RECOVERY_DELAY_TICKS.getAsInt();
        var x = new Trial(h, Math.max(0, opening - regen));
        var mana = x.p.getData(ModAttachments.MANA);
        var scenario = new Object() {
            long firstUnpaidAt = -1, failedAt = -1;

            void tick() {
                long now = h.getLevel().getGameTime();
                if (now - x.start >= 990) h.fail("Same-turn retry stalled: " + x.turn.snapshot());
                var before = x.turn.snapshot();
                if (before.attempt() == 0) {
                    int balance = x.mana();
                    var use = ModContent.TRAINING_STAFF.get().use(x.p.level(), x.p, InteractionHand.MAIN_HAND);
                    h.assertTrue(balance < opening && use.getResult() == InteractionResult.FAIL && !x.p.isUsingItem()
                                    && x.notice == GraduationStormCasting.Notice.NEED_MANA && x.mana() == balance
                                    && !mana.overcastLocked() && !ManaDepletion.isDepleted(x.p),
                            "Below the opening cost the staff refuses the chant without payment or overdraft");
                }

                // FakePlayer has no player tick. Drive the production player and director ticks in server order.
                ManaEvents.onPlayerTick(new PlayerTickEvent.Post(x.p));
                int available = x.mana();
                x.turn.tick();
                var after = x.turn.snapshot();
                if (before.attempt() == 0) {
                    h.assertTrue(after.attempt() == 0 && after.phase() == GraduationStormCasting.Phase.READY
                                    && available >= opening,
                            "The rejected press leaves a fresh attempt available when natural recovery reaches the cost");
                    x.use();
                } else if (before.phase() == GraduationStormCasting.Phase.CHANTING
                        && now - before.phaseStart() == GraduationStormCasting.CHANT_TICKS) {
                    h.assertTrue(after.phase() == GraduationStormCasting.Phase.CHANNELING && after.infusedTicks() == 0
                                    && x.mana() == available - opening && x.passes == 0 && after.session().equals(x.session),
                            "The held chant forms a fresh cloud and pays the configured opening cost in this turn");
                    if (after.attempt() == 2) {
                        h.assertTrue(failedAt >= 0 && failedAt == firstUnpaidAt,
                                "The second cloud follows the first attempt's unpaid infusion in the same turn");
                        x.done();
                        return;
                    }
                    // First tick where cumulative infusion cost would exceed the remaining balance.
                    firstUnpaidAt = now + Math.ceilDiv((long) (x.mana() + 1) * GraduationStormCasting.INFUSION_TICKS,
                            after.sustainCost());
                } else if (before.phase() == GraduationStormCasting.Phase.CHANNELING) {
                    if (now < firstUnpaidAt) {
                        h.assertTrue(after.infusedTicks() == before.infusedTicks() + 1 && x.failure == null,
                                "Every affordable infusion tick keeps the first cloud alive");
                    } else {
                        h.assertTrue(now == firstUnpaidAt && x.failure == GraduationStormCasting.Failure.NO_MANA
                                        && after.phase() == GraduationStormCasting.Phase.READY && after.formedAt() == -1
                                        && after.infusedTicks() == 0 && !x.p.isUsingItem() && x.passes == 0
                                        && x.mana() == 0 && mana.recoveryDelay() == delay && !mana.overcastLocked()
                                        && !ManaDepletion.isDepleted(x.p) && GraduationStormCasting.active(x.p),
                                "The first unpaid tick disperses the cloud, resets the hold and preserves the turn without a pass or overdraft");
                        failedAt = now;
                    }
                } else if (before.phase() == GraduationStormCasting.Phase.READY) {
                    long elapsed = now - failedAt;
                    if (elapsed < delay) h.assertValueEqual(available, 0, "Recovery waits for the configured delay");
                    if (elapsed == Math.max(1, delay))
                        h.assertValueEqual(available, regen, "Natural mana recovery begins on the first eligible tick");
                    if (available >= opening) x.use();
                }
            }
        };
        h.onEachTick(() -> {
            try { scenario.tick(); }
            catch (RuntimeException | Error failure) { x.turn.close(); throw failure; }
        });
    }

    @GameTest(template = "empty", batch = "g01StormStaffAccounting", timeoutTicks = 1500)
    public static void onePaidCloudResumesAt159WithoutChangingTheSavedBar(GameTestHelper h) {
        var x = new Trial(h, 100);
        x.use();
        var trial =
                new Object() {
                    long paused = -1;
                    boolean resumed;

                    void step() {
                        long now = h.getLevel().getGameTime();
                        if (now - x.start >= 1490)
                            h.fail("Exam accounting stalled: " + x.turn.snapshot());
                        ManaEvents.onPlayerTick(new PlayerTickEvent.Post(x.p));
                        x.turn.tick();
                        x.turn.tick(); // A second director observation cannot charge the tick
                        // twice.
                        var s = x.turn.snapshot();
                        if (now - x.start == 119) {
                            x.p.releaseUsingItem();
                            h.assertTrue(
                                    x.turn.snapshot().phase() == GraduationStormCasting.Phase.READY
                                            && x.mana() == 100,
                                    "Releasing on 119 is free and never fires the ordinary"
                                        + " selection");
                            x.use();
                        } else if (now - x.start == 239) {
                            h.assertTrue(
                                    s.attempt() == 2 && s.infusedTicks() == 0 && x.mana() == 70,
                                    "Tick 120 pays only the opening cost");
                        } else if (paused < 0 && s.infusedTicks() == 333) {
                            h.assertTrue(
                                    x.mana() == 51
                                            && x.p.getData(ModAttachments.MANA).cooldown() == 0,
                                    "333 ticks spent exactly 19 more mana");
                            h.assertTrue(
                                    !SpellCasting.select(x.p, SpellCatalog.FIRE_BALL.id())
                                            && GraduationStormCasting.recall(
                                                            x.p,
                                                            UUID.randomUUID(),
                                                            s.selectionRevision(),
                                                            1,
                                                            GraduationRecallSlots.TRIAL_SPELL)
                                                    == -1,
                                    "Unscoped and foreign selections cannot alter the turn");
                            x.choose(SpellCatalog.FIRE_BALL.id());
                            h.assertTrue(
                                    !x.p.isUsingItem()
                                            && x.turn.snapshot().phase()
                                                    == GraduationStormCasting.Phase.GRACE,
                                    "Switch releases without a cast");
                            paused = now;
                        } else if (!resumed && paused >= 0 && now - paused == 159) {
                            h.assertTrue(
                                    s.infusedTicks() == 333 && x.mana() == 51,
                                    "Neither countdown nor mana recovers during the pause");
                            x.choose(GraduationRecallSlots.TRIAL_SPELL);
                            x.use();
                            resumed = true;
                        } else if (x.passes != 0) {
                            h.assertTrue(
                                    resumed
                                            && s.infusedTicks() == 1000
                                            && x.mana() == 10
                                            && x.passes == 1
                                            && x.passedBy == GraduationStormCasting.Method.ENDURANCE
                                            && x.p.getData(ModAttachments.MANA).recoveryDelay()
                                                    == MagicConfig.RECOVERY_DELAY_TICKS.getAsInt(),
                                    "One qualification, 90 mana total, normal recovery delay");
                            x.done();
                        }
                    }
                };
        h.onEachTick(
                () -> {
                    try {
                        trial.step();
                    } catch (RuntimeException | Error e) {
                        x.turn.close();
                        throw e;
                    }
                });
    }

    @GameTest(
            template = "empty",
            batch = "g01StormAttemptCredentials",
            skyAccess = true,
            timeoutTicks = 530)
    public static void onlyThisCloudsPaidFireAndUpwardPulseCanPass(GameTestHelper h) {
        var x = new Trial(h, 100);
        BlockPos target = h.absolutePos(new BlockPos(2, 1, 2));
        h.getLevel().setBlock(target, Blocks.STONE.defaultBlockState(), 3);
        x.p.setPos(Vec3.atBottomCenterOf(target.above()).add(0, 1, 0));
        x.use();
        var trial =
                new Object() {
                    GraduationStormCasting.CloudStamp old;

                    void step() {
                        long elapsed = h.getLevel().getGameTime() - x.start;
                        if (elapsed >= 520) h.fail("Combination stalled: " + x.turn.snapshot());
                        x.p.getCooldowns().tick();
                        ManaEvents.onPlayerTick(new PlayerTickEvent.Post(x.p));
                        x.turn.tick();
                        if (elapsed == 120) {
                            old = GraduationStormCasting.stamp(x.p);
                            h.assertTrue(
                                    old != null && old.attempt() == 1,
                                    "Saved the actual first cloud credential");
                            x.p.releaseUsingItem();
                        }
                        if (elapsed == 279)
                            h.assertTrue(
                                    x.turn.snapshot().phase() == GraduationStormCasting.Phase.GRACE,
                                    "Grace includes tick 159");
                        if (elapsed == 280) {
                            h.assertTrue(
                                    x.failure == GraduationStormCasting.Failure.GRACE_EXPIRED
                                            && x.turn.snapshot().phase()
                                                    == GraduationStormCasting.Phase.READY,
                                    "Grace excludes tick 160");
                            x.use();
                        }
                        if (elapsed == 400) {
                            x.choose(SpellCatalog.FIRE_BALL.id());
                            var hit =
                                    new BlockHitResult(
                                            Vec3.atBottomCenterOf(target.above()),
                                            Direction.UP,
                                            target,
                                            false);
                            GraduationStormCasting.fireHit(x.p, old, hit);
                            h.assertTrue(
                                    x.turn.snapshot().hotspot() == null,
                                    "An earlier attempt cannot heat this cloud");
                            x.p.setXRot(90);
                            x.ordinary(SpellCatalog.FIRE_BALL);
                            var balls =
                                    h.getLevel()
                                            .getEntitiesOfClass(
                                                    FireBallProjectile.class,
                                                    new AABB(target).inflate(8),
                                                    e -> e.getOwner() == x.p);
                            h.assertTrue(balls.size() == 1, "One real paid fireball");
                            var ball = balls.getFirst();
                            for (int i = 0; i < 10 && !ball.isRemoved(); i++) ball.tick();
                            h.assertTrue(
                                    target.equals(x.turn.snapshot().hotspot()),
                                    "Its actual accepted top face heated the cell");
                            x.choose(SpellCatalog.AIR_BURST.id());
                            h.assertTrue(
                                    !AirBurstSpell.cast(x.p) && x.passes == 0,
                                    "Rejected pulse during shared cooldown cannot pass");
                        }
                        if (elapsed == 435) {
                            x.p.setXRot(-90);
                            h.assertTrue(
                                    AirBurstSpell.targets(x.p).isEmpty(),
                                    "Upward pulse has no target");
                            int before = x.mana();
                            x.ordinary(SpellCatalog.AIR_BURST);
                            h.assertTrue(
                                    x.passedBy == GraduationStormCasting.Method.COMBINATION
                                            && x.passes == 1
                                            && x.mana()
                                                    == before
                                                            - MagicConfig.AIR_BURST_COST.getAsInt(),
                                    "Empty upward pulse qualifies once and pays once");
                            x.done();
                        }
                    }
                };
        h.onEachTick(
                () -> {
                    try {
                        trial.step();
                    } catch (RuntimeException | Error e) {
                        x.turn.close();
                        throw e;
                    }
                });
    }

    private GraduationStormCastingGameTests() {}
}
