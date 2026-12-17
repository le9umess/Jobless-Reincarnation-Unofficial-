package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.Banquet.Dance;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Local hall on the empty template. Exercise vanilla collision, actor movement, choice revisions and real inventories. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BanquetGameTests {
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.roa_";

    static final class Guest extends ServerPlayer implements AutoCloseable {
        final List<NpcDialoguePayload> turns = new ArrayList<>();
        final List<String> prompts = new ArrayList<>();
        final List<net.minecraft.network.protocol.common.custom.CustomPacketPayload> received = new ArrayList<>();
        private final EmbeddedChannel channel;

        Guest(ServerLevel world, Vec3 spot) {
            super(world.getServer(), world, new GameProfile(UUID.randomUUID(), "Ball" + UUID.randomUUID().toString().substring(0, 8)),
                    ClientInformation.createDefault());
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(server, link, this, CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            stand(spot);
            world.addNewPlayer(this);
            UUID id = UUID.randomUUID();
            var history = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                    .readLetter(id).arrive(id).admit().challenge().showMagic().appoint();
            for (int bit : List.of(1, 2, 4, 8, 16)) history = history.finish(bit);
            setData(ModAttachments.ROA, history);
            setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.ledger(history));
        }

        void stand(Vec3 spot) { moveTo(spot); setOnGround(true); }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundSystemChatPacket chat && chat.overlay())
                prompts.add(chat.content().getString());
            if (packet instanceof ClientboundCustomPayloadPacket frame) received.add(frame.payload());
            if (packet instanceof ClientboundCustomPayloadPacket payload && payload.payload() instanceof NpcDialoguePayload turn
                    && turn.mode() == NpcDialoguePayload.Mode.TALK) turns.add(turn);
        }

        void send(NpcDialoguePayload turn, int choice) {
            NpcDialogues.answer(this, new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), choice));
        }

        void choose(String suffix) {
            var turn = turns.getLast();
            for (int i = 0; i < turn.choices().size(); i++) {
                if (DialogueChannelChecks.contains(turn.choices().get(i), DIALOGUE + suffix)) {
                    send(turn, i);
                    return;
                }
            }
            throw new AssertionError("Missing option " + suffix + " in " + turn);
        }

        int wands() { return getInventory().countItem(ModContent.TRAINING_STAFF.get()); }

        @Override public void close() {
            NpcDialogues.logout(new net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(this));
            serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
            getAdvancements().stopListening();
            channel.finishAndReleaseAll();
        }
    }

    private static final class Hall implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel world;
        final BlockPos city;
        final Vec3 start;
        final Guest owner;
        final RoaActor eris, guide;
        boolean present = true;
        int awards;
        boolean closed;

        Hall(GameTestHelper h) {
            this.h = h;
            world = h.getLevel();
            var entry = h.absolutePos(new BlockPos(7, 2, 7));
            city = entry.subtract(new BlockPos(78, 4, 32));
            start = Vec3.atBottomCenterOf(entry);
            owner = new Guest(world, start);
            eris = ModContent.ROA_ERIS.get().create(world);
            guide = ModContent.ROA_GHISLAINE.get().create(world);
            for (var a : List.of(eris, guide)) {
                a.moveTo(Vec3.atBottomCenterOf(SceneSite.HALL.mark(city, a.isEris())));
                a.setOnGround(true);
                h.assertTrue(world.addFreshEntity(a), "Both cast members are real");
            }
            owner.getInventory().setItem(0, new ItemStack(ModContent.TRAINING_STAFF.get()));
            owner.getInventory().setItem(1, new ItemStack(ModContent.TRAINING_STAFF.get()));
            h.assertTrue(Banquet.prepared(owner) && owner.wands() == 2, "Bring two, do not pre-pay");
        }

        void ask(RoaActor actor) {
            owner.stand(actor.position().add(0, 0, 2));
            GiftWands.offer(owner, actor, () -> present, () -> awards++);
        }

        NpcDialoguePayload confirm(RoaActor actor) {
            ask(actor);
            var first = owner.turns.getLast();
            owner.choose("event.next");
            var last = owner.turns.getLast();
            h.assertTrue(last.revision() > first.revision() && DialogueChannelChecks.hasPage(last, DIALOGUE + "event.reconfirm"),
                    "An independent second answer is required");
            return last;
        }

        void afterDance() { owner.setData(ModAttachments.ROA_STUDY, RoaStudy.read(owner).dance()); }

        void reload() {
            Tag raw = RoaStudy.SERIALIZER.write(RoaStudy.read(owner), world.registryAccess());
            var recovered = RoaStudy.SERIALIZER.read(owner, raw, world.registryAccess());
            h.assertValueEqual(recovered, RoaStudy.read(owner), "Reload preserves the two separate receipt bits");
            owner.setData(ModAttachments.ROA_STUDY, recovered);
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            eris.discard();
            guide.discard();
            owner.close();
        }
    }

    @GameTest(template = "empty", batch = "roaBallSteps", timeoutTicks = 350)
    public static void realPartnersMoveThroughBothScoresBeforeDanceCredit(GameTestHelper h) {
        var f = new Hall(h);
        var before = RoaStudy.read(f.owner);
        float hp = f.owner.getHealth(), erisHp = f.eris.getHealth();
        class Run implements Runnable {
            Dance dance = new Dance(false, false);
            boolean finale;
            int ticks;

            @Override public void run() {
                if (f.closed) return;
                try {
                    var beat = dance.steps.get(dance.completedSteps());
                    var goal = f.start.add(beat.x(), 0, beat.z());
                    var delta = goal.subtract(f.owner.position()).multiply(1, 0, 1);
                    if (delta.length() > .15) delta = delta.normalize().scale(.15);
                    f.owner.move(MoverType.PLAYER, delta.add(0, -.08, 0));
                    f.owner.connection.resetPosition();
                    var previous = f.eris.position();
                    var status = dance.tick(f.owner, f.eris, f.city, f.world.getGameTime());
                    ticks++;
                    h.assertTrue(f.eris.position().distanceToSqr(previous) <= .14 * .14
                            && f.world.noCollision(f.eris) && f.world.noCollision(f.owner), "Ordinary collision-checked steps");
                    h.assertTrue(h.getTick() < 330 && (status == Dance.Result.PLAY || status == Dance.Result.COMPLETE),
                            "Dance lost at step " + dance.completedSteps() + " status=" + status
                                    + " player=" + f.owner.position() + " Eris=" + f.eris.position());
                    if (status == Dance.Result.PLAY) {
                        h.assertTrue(dance.receipt(before) == before, "No partial result");
                        return;
                    }
                    h.assertTrue(ticks == dance.steps.stream().mapToInt(Banquet.Beat::ticks).sum()
                            && Dance.on(f.eris, SceneSite.HALL.mark(f.city, true)), "Keep the full rhythm and meet again");
                    h.assertTrue(f.owner.prompts.size() >= 2 && f.owner.prompts.getLast().isEmpty()
                            && !f.owner.prompts.get(f.owner.prompts.size() - 2).isEmpty(),
                            "The last beat must withdraw its hold cue before each closing line");
                    f.owner.prompts.clear();
                    if (!finale) {
                        h.assertTrue(dance.receipt(before) == before && dance.completedSteps() == 4, "The first dance is not enough");
                        dance = new Dance(true, false);
                        finale = true;
                        ticks = 0;
                        return;
                    }
                    var result = dance.receipt(before);
                    h.assertTrue(dance.completedSteps() == 8 && result.checkpoint() == RoaStudy.Checkpoint.DANCE
                            && !result.givenEris() && !result.givenGhislaine() && f.owner.wands() == 2
                            && f.owner.getHealth() == hp && f.eris.getHealth() == erisHp, "Only a dance receipt, no damage or gifts");
                    for (var pos : BlockPos.betweenClosed(f.city.offset(77, 3, 31), f.city.offset(81, 3, 33)))
                        h.assertTrue(f.world.getBlockState(pos).is(Blocks.STONE) && f.world.getBlockState(pos.above()).isAir(),
                                "Original floor and standing space remain intact");
                    f.close();
                    h.succeed();
                } catch (RuntimeException | Error failed) {
                    f.close();
                    throw failed;
                }
            }
        }
        h.onEachTick(new Run());
    }

    @GameTest(template = "empty", batch = "roaBallSafeguards")
    public static void missesCrouchingAndBlockedMarksCannotAwardTheFinalDance(GameTestHelper h) {
        try (var f = new Hall(h)) {
            var before = RoaStudy.read(f.owner);
            var dance = new Dance(true, false);
            Dance.Result status = Dance.Result.PLAY;
            for (int t = 1; t <= 27; ++t) status = dance.tick(f.owner, f.eris, f.city, t);
            h.assertTrue(status == Dance.Result.RETRY && dance.receipt(before) == before, "Missing a metered beat permits retry");
            h.assertTrue(f.owner.prompts.getLast().isEmpty(), "A missed beat must not cover the retry menu");
            var gentle = new Dance(true, true);
            for (int t = 1; t <= 75; ++t)
                h.assertTrue(gentle.tick(f.owner, f.eris, f.city, t) == Dance.Result.PLAY, "Time alone cannot lose gentle mode");
            f.owner.stand(f.start.add(1, 0, 0));
            gentle.tick(f.owner, f.eris, f.city, 76);
            h.assertTrue(gentle.completedSteps() == 1 && gentle.receipt(before) == before, "Order still matters in gentle mode");
            f.owner.setShiftKeyDown(true);
            for (int t = 77; t <= 91; ++t) status = gentle.tick(f.owner, f.eris, f.city, t);
            h.assertTrue(status == Dance.Result.RETRY && gentle.receipt(before) == before, "15 held ticks pause the dance");
            h.assertTrue(f.owner.prompts.getLast().isEmpty(), "A pause retires the previous step");
            f.owner.setShiftKeyDown(false);
            var wall = f.city.offset(79, 4, 32);
            f.owner.stand(f.start);
            var blocked = new Dance(true, false);
            blocked.tick(f.owner, f.eris, f.city, 0);
            h.assertFalse(f.owner.prompts.getLast().isEmpty(), "Active before the obstruction");
            int previous = f.owner.prompts.size();
            f.world.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
            var eris = f.eris.position();
            for (int t = 1; t <= 40; ++t) status = blocked.tick(f.owner, f.eris, f.city, t);
            h.assertTrue(f.owner.prompts.size() == previous + 1 && f.owner.prompts.getLast().isEmpty(),
                    "One clear covers the full obstruction, with no empty-message flood");
            h.assertTrue(status == Dance.Result.BLOCKED && blocked.receipt(before) == before
                    && f.eris.position().equals(eris) && f.world.getBlockState(wall).is(Blocks.STONE),
                    "Obstruction ends the attempt without moving the player build or awarding a dance");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaWands")
    public static void eitherOrderChargesOnePerConfirmationIncludingCreative(GameTestHelper h) {
        for (boolean creative : List.of(false, true)) try (var f = new Hall(h)) {
            var p = f.owner;
            p.getAbilities().instabuild = creative;
            for (int i = 2; i < 36; i++) p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            var first = creative ? f.guide : f.eris;
            var second = creative ? f.eris : f.guide;
            f.ask(first);
            h.assertTrue(p.turns.isEmpty() && p.wands() == 2, "Ledger alone is not permission");
            f.afterDance();
            var declined = f.confirm(first);
            p.choose("wands.confirm.no");
            p.send(declined, 1);
            h.assertTrue(p.wands() == 2 && f.awards == 0 && !RoaStudy.read(p).givenEris()
                    && !RoaStudy.read(p).givenGhislaine(), "Decline plus replay takes nothing");
            var pending = f.confirm(first);
            h.assertTrue(p.wands() == 2, "Opening both prompts cannot consume a wand");
            p.choose("wands.confirm.yes");
            p.send(pending, 1);
            f.reload();
            var one = RoaStudy.read(p);
            h.assertTrue(p.wands() == 1 && f.awards == 0 && one.givenEris() == first.isEris()
                    && one.givenGhislaine() != first.isEris(), "The first handover belongs to that person only");
            p.getInventory().selected = 1;
            f.ask(first);
            h.assertTrue(DialogueChannelChecks.hasPage(p.turns.getLast(), DIALOGUE + "wands.already_given")
                    && p.wands() == 1, "The first recipient cannot accept the second staff");
            var last = f.confirm(second);
            p.choose("wands.confirm.yes");
            p.send(last, 1);
            f.reload();
            h.assertTrue(p.wands() == 0 && f.awards == 1 && RoaStudy.read(p).readyToVote()
                    && p.getInventory().countItem(Items.STONE) == 34 * 64, "Both real gifts award once and spare all other items");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaWandAuthority")
    public static void recipientSlotStageAndConnectionAreRecheckedOnTheLastAnswer(GameTestHelper h) {
        try (var f = new Hall(h); var guest = new Guest(f.world, f.start.add(0, 0, 3))) {
            var p = f.owner;
            f.afterDance();
            var initial = RoaStudy.read(p);
            var stale = f.confirm(f.eris);
            guest.send(stale, 1);
            h.assertTrue(NpcDialogues.reading(p) && p.wands() == 2, "A different connection cannot confirm");
            p.getInventory().selected = 1;
            p.send(stale, 1);
            var swapped = f.confirm(f.eris);
            p.getInventory().setItem(1, new ItemStack(ModContent.TRAINING_STAFF.get()));
            p.send(swapped, 1);
            var distant = f.confirm(f.guide);
            p.stand(f.start.add(0, 0, 6));
            p.send(distant, 1);
            var busy = f.confirm(f.guide);
            f.present = false;
            p.send(busy, 1);
            f.present = true;
            h.assertTrue(p.wands() == 2 && f.awards == 0 && RoaStudy.read(p).equals(initial),
                    "An identical replacement, a changed slot, lost reach or expired event cannot pay");
            var old = f.confirm(f.eris);
            p.setData(ModAttachments.ROA_STUDY, initial.align());
            p.send(old, 1);
            h.assertTrue(p.wands() == 2 && f.awards == 0 && RoaStudy.read(p).afterJump()
                    && !RoaStudy.read(p).bothGiven(), "An old-era confirmation cannot charge after a jump");
        }
        h.succeed();
    }

    private BanquetGameTests() {}
}
