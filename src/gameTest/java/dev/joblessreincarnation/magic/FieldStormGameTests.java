package dev.joblessreincarnation.magic;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.FieldStormPayload;
import dev.joblessreincarnation.network.FieldStormStrikePayload;
import dev.joblessreincarnation.network.GraduationRecallSlots;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FieldStormGameTests {
    /** Real player, level membership, connection and staff use. Capture the two wire formats at the recipient. */
    private static final class Actor extends ServerPlayer implements AutoCloseable {
        final EmbeddedChannel channel;
        final List<FieldStormPayload> scenes = new ArrayList<>();
        final List<FieldStormStrikePayload> flashes = new ArrayList<>();

        Actor(ServerLevel level, Vec3 feet) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "Storm" + UUID.randomUUID().toString().substring(0, 8)),
                    ClientInformation.createDefault());
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { capture(packet); }
            };
            setPos(feet);
            setNoGravity(true);
            getAbilities().instabuild = false;
            setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            setData(ModAttachments.MANA, ManaData.full(100));
            level.addNewPlayer(this);
        }

        void capture(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket message)) return;
            if (message.payload() instanceof FieldStormPayload snapshot) {
                var buf = new FriendlyByteBuf(Unpooled.buffer());
                try {
                    FieldStormPayload.STREAM_CODEC.encode(buf, snapshot);
                    scenes.add(FieldStormPayload.STREAM_CODEC.decode(buf));
                } finally { buf.release(); }
            } else if (message.payload() instanceof FieldStormStrikePayload strike) {
                var buf = new FriendlyByteBuf(Unpooled.buffer());
                try {
                    FieldStormStrikePayload.STREAM_CODEC.encode(buf, strike);
                    flashes.add(FieldStormStrikePayload.STREAM_CODEC.decode(buf));
                } finally { buf.release(); }
            }
        }

        void hold(int ticks) {
            ModContent.TRAINING_STAFF.get().use(level(), this, InteractionHand.MAIN_HAND);
            for (int i = 0; i < ticks && isUsingItem(); i++) updateUsingItem(getUseItem());
        }

        int mana() { return getData(ModAttachments.MANA).mana(); }

        @Override public void close() {
            SpellCasting.cancel(this);
            discard();
            getAdvancements().stopListening();
            channel.finishAndReleaseAll();
        }
    }

    private static final class Graduation implements AutoCloseable {
        final ServerLevel level;
        final GraduationExamData previous;
        final GraduationExamData exam = new GraduationExamData();

        Graduation(ServerLevel level) {
            this.level = level.getServer().overworld();
            previous = GraduationExamData.existing(level);
            this.level.getDataStorage().set("jobless_graduation_exam", exam);
        }

        void pass(GameTestHelper h, Actor actor) {
            long dawn = Math.floorDiv(level.getDayTime(), 24_000) * 24_000;
            var id = actor.getUUID();
            h.assertTrue(exam.inviteOnce(id) && exam.accept(id, exam.entry(id).revision(), dawn - 1)
                    && exam.meet(id, dawn, true), "The graduate owns the actual examination booking");
            long token = exam.consumeDeparture(id, dawn);
            h.assertTrue(exam.finishDemonstration(id, token) && exam.markPassed(actor, token), "The server records the real pass");
            var reloaded = GraduationExamData.load(exam.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            level.getDataStorage().set("jobless_graduation_exam", reloaded);
            h.assertTrue(reloaded.passed(id), "The qualification survives save and reload");
        }

        @Override public void close() { level.getDataStorage().set("jobless_graduation_exam", previous); }
    }

    @GameTest(template = "empty", batch = "teaserFieldStormQualification")
    public static void graduationKnowledgeAndStaffReleaseControlPayment(GameTestHelper h) {
        try (var calendar = new Graduation(h.getLevel()); var p = new Actor(h.getLevel(), h.absoluteVec(new Vec3(6.5, 3, 6.5)))) {
            var storm = SpellCatalog.CUMULONIMBUS;
            p.getData(ModAttachments.KNOWLEDGE).learn(storm.id());
            h.assertFalse(SpellCasting.select(p, storm.id()), "Knowledge alone cannot authorize a field cast");
            calendar.pass(h, p);
            p.setData(ModAttachments.KNOWLEDGE, new MagicKnowledge());
            h.assertFalse(SpellCasting.select(p, storm.id()), "A pass alone cannot select a missing spell");
            GraduationExamData.syncGraduation(p);
            for (var spell : SpellCatalog.values()) p.getData(ModAttachments.KNOWLEDGE).learn(spell.id());
            SpellCatalog.normalizeSelection(p);
            var data = p.getData(ModAttachments.CASTING);
            h.assertTrue(SpellCasting.moveSlot(p, storm.id(), 3, data.revision()), "A tenth learned spell can replace one of nine assignments");
            h.assertTrue(SpellCasting.recall(p, 3, storm.id(), data.revision()), "The normal recall request selects the storm");
            int ice = GraduationRecallSlots.trialSlot(p);
            h.assertTrue(GraduationRecallSlots.spellAt(p, ice, 3) == null
                    && storm.id().equals(GraduationRecallSlots.spellAt(p, ice, ice)), "An exam exposes only its borrowed ice slot");
            h.assertTrue(SpellCasting.select(p, SpellCatalog.WATER_BOLT.id()) && SpellCasting.select(p, storm.id()),
                    "The graduate can also choose the spell directly from the journal");

            p.hold(79);
            p.releaseUsingItem();
            p.hold(80);
            SpellCasting.openJournal(p);
            p.releaseUsingItem();
            p.hold(80);
            p.getInventory().selected = 1;
            p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            p.releaseUsingItem();
            h.assertTrue(p.mana() == 100 && p.scenes.isEmpty() && p.getData(ModAttachments.MANA).cooldown() == 0,
                    "Early release, a journal cancellation and switching to another staff are free");
            p.setData(ModAttachments.MANA, new ManaData(49, 100, 0, 0));
            p.hold(120);
            h.assertFalse(p.isUsingItem() || ManaDepletion.canOvercast(p, storm), "A shortfall cannot turn the storm into an overdraft");
            p.releaseUsingItem();
            h.assertValueEqual(p.mana(), 49, "Declined staff input preserves mana");
            p.setData(ModAttachments.MANA, ManaData.full(100));
            p.hold(80);
            p.channel.close();
            p.releaseUsingItem();
            h.assertTrue(p.mana() == 100 && p.scenes.isEmpty(), "A disconnected chant cannot commit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "teaserFieldStormLifecycle", skyAccess = true, timeoutTicks = 325)
    public static void paidFieldStrikesInPlaceAndSendsLateEntrySnapshots(GameTestHelper h) {
        var level = h.getLevel();
        var centre = h.absoluteVec(new Vec3(6.5, 5, 6.5));
        var calendar = new Graduation(level);
        var caster = new Actor(level, centre);
        var viewer = new Actor(level, centre.add(80, 0, 0));
        var exposed = fixed(level, EntityType.HUSK, centre.add(5, 0, 0));
        var covered = fixed(level, EntityType.HUSK, centre.add(2, 0, 0));
        var nearerSheep = fixed(level, EntityType.SHEEP, centre.add(-2, 0, 0));
        var roof = BlockPos.containing(covered.getEyePosition()).above();
        var originalRoof = level.getBlockState(roof);
        level.setBlockAndUpdate(roof, Blocks.GLASS.defaultBlockState());
        float health = exposed.getHealth();
        boolean rain = level.getLevelData().isRaining(), thunder = level.getLevelData().isThundering();
        Runnable cleanup = () -> {
            exposed.discard();
            covered.discard();
            nearerSheep.discard();
            level.setBlockAndUpdate(roof, originalRoof);
            viewer.close();
            caster.close();
            calendar.close();
        };
        try {
            assertRainExposure(h, exposed, true);
            assertRainExposure(h, covered, false);
            calendar.pass(h, caster);
            h.assertTrue(SpellCasting.select(caster, SpellCatalog.CUMULONIMBUS.id()), "Select the officially learned spell");
            caster.hold(80);
            caster.releaseUsingItem();
            h.assertTrue(caster.mana() == 50 && caster.getData(ModAttachments.MANA).cooldown() > 0
                    && caster.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get()), "One successful release pays 50 and starts the shared cooldown");
            h.assertTrue(caster.scenes.size() == 1 && viewer.scenes.isEmpty(), "Only a nearby viewer receives the paid opening");
            caster.setData(ModAttachments.MANA, new ManaData(50, 100, 0, 0));
            caster.getCooldowns().removeCooldown(ModContent.TRAINING_STAFF.get());
            caster.hold(80);
            h.assertTrue(!caster.isUsingItem() && caster.mana() == 50, "An existing field blocks another one independently of cooldown");
        } catch (RuntimeException | Error failure) {
            cleanup.run();
            throw failure;
        }
        var first = caster.scenes.getFirst();
        caster.setPos(centre.add(-20, 0, 0));
        var healthAfterStrikes = new ArrayList<Float>();
        for (int tick : List.of(62, 122, 182)) h.runAfterDelay(tick, () -> healthAfterStrikes.add(exposed.getHealth()));
        h.runAfterDelay(72, () -> viewer.setPos(centre.add(24, 0, 0)));
        h.runAfterDelay(151, () -> viewer.setPos(centre.add(80, 0, 0)));
        h.runAfterDelay(201, () -> viewer.setPos(centre.add(24, 0, 0)));
        h.runAfterDelay(284, () -> {
            try {
                h.assertTrue(first.phase() == FieldStormPayload.Phase.FORMING && first.centre().equals(centre) && first.radius() == 16,
                        "The field starts in place with the agreed radius");
                h.assertTrue(caster.scenes.stream().allMatch(p -> p.id().equals(first.id()) && p.centre().equals(centre)
                        && p.dimension().equals(level.dimension().location()) && p.startTick() == first.startTick()),
                        "Caster movement never moves the published field or restarts its clock");
                h.assertValueEqual(caster.scenes.stream().map(FieldStormPayload::phase).distinct().toList(),
                        List.of(FieldStormPayload.Phase.FORMING, FieldStormPayload.Phase.RAIN, FieldStormPayload.Phase.CLEARING, FieldStormPayload.Phase.END),
                        "The ordinary storm completes all public phases");
                h.assertValueEqual(healthAfterStrikes, List.of(health - 6, health - 12, health - 18),
                        "The exposed hostile actually loses six health on each of the three rain pulses");
                h.assertValueEqual(caster.flashes.stream().map(p -> p.tick() - first.startTick()).toList(), List.of(60L, 120L, 180L),
                        "Each accepted hit emits one impact at rain ticks 20, 80 and 140");
                h.assertTrue(covered.getHealth() == covered.getMaxHealth() && nearerSheep.getHealth() == nearerSheep.getMaxHealth(),
                        "The storm prefers the exposed hostile over a closer sheltered hostile and a passive mob");
                h.assertTrue(viewer.scenes.getFirst().phase() == FieldStormPayload.Phase.RAIN
                        && viewer.scenes.getFirst().startTick() == first.startTick()
                        && viewer.scenes.getFirst().sentAt() > first.startTick() + 60, "Entering later receives the actual running phase");
                h.assertValueEqual(viewer.flashes.stream().map(p -> p.tick() - first.startTick()).toList(), List.of(120L),
                        "Entering and reentering range never replay old strikes");
                h.assertTrue(viewer.scenes.stream().filter(p -> p.phase() == FieldStormPayload.Phase.END).count() == 2
                        && viewer.scenes.getLast().sentAt() == first.startTick() + 280, "Range exit and natural expiry both retire the view");
                h.assertTrue(level.getBlockState(roof).is(Blocks.GLASS) && !exposed.isOnFire()
                        && level.getLevelData().isRaining() == rain && level.getLevelData().isThundering() == thunder,
                        "The area preserves the shelter, victim fire state and world weather");
            } finally { cleanup.run(); }
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "teaserFieldStormProtection", skyAccess = true, timeoutTicks = 225)
    public static void pvpTeamsSheltersAndStoryCharactersConstrainEveryStrike(GameTestHelper h) {
        var level = h.getLevel();
        var centre = h.absoluteVec(new Vec3(6.5, 5, 6.5));
        var calendar = new Graduation(level);
        var caster = new Actor(level, centre);
        var player = new Actor(level, centre.add(6, 0, 0));
        player.getFoodData().setFoodLevel(12);
        var pet = fixed(level, EntityType.WOLF, centre.add(-3, 0, 0));
        pet.setOwnerUUID(caster.getUUID());
        var paul = fixed(level, ModContent.PAUL_GREYRAT.get(), centre.add(2, 0, 0));
        var hostile = fixed(level, EntityType.HUSK, centre.add(0, 0, 4));
        var roof = BlockPos.containing(hostile.getEyePosition()).above();
        var originalRoof = level.getBlockState(roof);
        level.setBlockAndUpdate(roof, Blocks.GLASS.defaultBlockState());
        var board = level.getScoreboard();
        var team = board.addPlayerTeam("storm" + UUID.randomUUID().toString().substring(0, 8));
        board.addPlayerToTeam(caster.getScoreboardName(), team);
        board.addPlayerToTeam(player.getScoreboardName(), team);
        boolean oldPvp = level.getServer().isPvpAllowed();
        level.getServer().setPvpAllowed(false);
        team.setAllowFriendlyFire(true);
        Runnable cleanup = () -> {
            level.getServer().setPvpAllowed(oldPvp);
            board.removePlayerTeam(team);
            pet.discard();
            paul.discard();
            hostile.discard();
            level.setBlockAndUpdate(roof, originalRoof);
            player.close();
            caster.close();
            calendar.close();
        };
        try {
            assertRainExposure(h, player, true);
            assertRainExposure(h, hostile, false);
            calendar.pass(h, caster);
            h.assertTrue(SpellCasting.select(caster, SpellCatalog.CUMULONIMBUS.id()), "Select the field spell");
            caster.hold(FieldStorm.CHANT_TICKS);
            caster.releaseUsingItem();
            h.assertValueEqual(caster.mana(), 50, "The protected area starts with one paid release");
        } catch (RuntimeException | Error failure) {
            cleanup.run();
            throw failure;
        }
        long paid = caster.scenes.getFirst().startTick();
        float fullHealth = player.getHealth();
        var healthAfterStrikes = new ArrayList<Float>();
        for (int tick : List.of(62, 122, 182)) h.runAfterDelay(tick, () -> healthAfterStrikes.add(player.getHealth()));
        h.runAfterDelay(80, () -> {
            team.setAllowFriendlyFire(false);
            level.getServer().setPvpAllowed(true);
        });
        h.runAfterDelay(140, () -> team.setAllowFriendlyFire(true));
        h.runAfterDelay(186, () -> caster.channel.close());
        h.runAfterDelay(191, () -> {
            try {
                h.assertValueEqual(healthAfterStrikes, List.of(fullHealth, fullHealth, fullHealth - 6),
                        "The player takes damage exactly when both PvP and friendly fire permit it");
                h.assertValueEqual(player.flashes.stream().map(p -> p.tick() - paid).toList(), List.of(180L),
                        "The accepted PvP impact alone emits a strike packet");
                h.assertTrue(pet.getHealth() == pet.getMaxHealth() && paul.getHealth() == paul.getMaxHealth()
                        && hostile.getHealth() == hostile.getMaxHealth(), "Own pets, story characters and roofed enemies stay unharmed");
                var end = player.scenes.getLast();
                h.assertTrue(end.phase() == FieldStormPayload.Phase.END && end.sentAt() < paid + FieldStormPayload.LIFETIME_TICKS,
                        "The surviving observer receives an early END when the caster disconnects");
            } finally { cleanup.run(); }
            h.succeed();
        });
    }

    private static void assertRainExposure(GameTestHelper h, LivingEntity target, boolean expected) {
        var level = h.getLevel();
        var head = BlockPos.containing(target.getEyePosition());
        int precipitationY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, head.getX(), head.getZ());
        boolean seesSky = level.canSeeSky(head);
        h.assertTrue((seesSky && head.getY() >= precipitationY) == expected,
                "Fixture rain exposure for " + target.getType() + " at " + head + " expected " + expected
                        + ", canSeeSky=" + seesSky + ", MOTION_BLOCKING=" + precipitationY);
    }

    private static <T extends Mob> T fixed(ServerLevel level, EntityType<T> type, Vec3 position) {
        T mob = type.create(level);
        mob.setPos(position);
        mob.setNoAi(true);
        mob.setNoGravity(true);
        mob.setPersistenceRequired();
        mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        level.addFreshEntity(mob);
        return mob;
    }

    private FieldStormGameTests() {}
}
