package dev.joblessreincarnation.network;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.CastingData;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationRecallGameTests {
    @GameTest(template = "empty")
    public static void fullRemappedBarLendsOnlyTheLearnedIceSlot(GameTestHelper h) {
        var owner = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "TrialRecall"));
        owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
        for (SpellCatalog spell : SpellCatalog.values()) {
            if (spell != SpellCatalog.CUMULONIMBUS) owner.getData(ModAttachments.KNOWLEDGE).learn(spell.id());
        }
        SpellCatalog.normalizeSelection(owner);
        var data = owner.getData(ModAttachments.CASTING);
        h.assertTrue(SpellCasting.moveSlot(owner, SpellCatalog.ICICLE_FIELD.id(), 1, data.revision()), "Move ice to key 2");
        h.assertTrue(SpellCasting.moveSlot(owner, SpellCatalog.FIRE_BALL.id(), 7, data.revision()), "Move fire to key 8");
        h.assertTrue(SpellCasting.moveSlot(owner, SpellCatalog.AIR_BURST.id(), 0, data.revision()), "Move wind to key 1");
        data.select(SpellCatalog.FIRE_BALL.id());
        data.select(SpellCatalog.AIR_BURST.id());
        var saved = CastingData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        int revision = data.revision();
        int trialSlot = GraduationRecallSlots.trialSlot(owner);
        ResourceLocation storm = GraduationRecallSlots.TRIAL_SPELL;
        h.assertValueEqual(trialSlot, 1, "The trial follows the learned ice binding");
        for (int i = 0; i < CastingData.SLOT_COUNT; i++) {
            var ordinary = data.spellAt(owner, i);
            h.assertTrue(ordinary != null, "Every assigned key is occupied");
            h.assertValueEqual(GraduationRecallSlots.spellAt(owner, trialSlot, i), i == trialSlot ? storm : ordinary.id(),
                    "The private bar displaces only ice at key " + (i + 1));
            h.assertValueEqual(GraduationRecallSlots.spellAt(owner, -1, i), ordinary.id(), "Removing the overlay restores every key");
        }
        h.assertValueEqual(GraduationRecallSlots.previousOrNext(owner, trialSlot, storm, data.selectedSpell()),
                SpellCatalog.AIR_BURST.id(), "First tap recalls the spell equipped on entry");
        h.assertValueEqual(GraduationRecallSlots.previousOrNext(owner, trialSlot, SpellCatalog.FIRE_BALL.id(), storm),
                storm, "A tap after picking fire can return directly to the trial");
        h.assertValueEqual(GraduationRecallSlots.previousOrNext(owner, trialSlot, storm, SpellCatalog.ICICLE_FIELD.id()),
                SpellCatalog.WATER_BOLT.id(), "A displaced ice ID falls back in the ordinary catalog order");
        h.assertTrue(GraduationRecallSlots.spellAt(owner, trialSlot, -1) == null
                && GraduationRecallSlots.spellAt(owner, trialSlot, CastingData.SLOT_COUNT) == null, "Slot lookup rejects invalid indices");
        h.assertValueEqual(data.revision(), revision, "Reading trial targets never advances the saved revision");
        h.assertValueEqual(CastingData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow(), saved,
                "Reading trial targets preserves saved current, previous and all nine bindings");
        h.assertTrue(SpellCatalog.byId(storm) == SpellCatalog.CUMULONIMBUS && !owner.getData(ModAttachments.KNOWLEDGE).knows(storm),
                "The trial borrows the registered field spell ID without teaching the ungraduated student");
        h.assertFalse(SpellCasting.select(owner, storm) || SpellCasting.moveSlot(owner, storm, trialSlot, revision),
                "The borrowed spell cannot be permanently selected or assigned to a key");
        h.assertValueEqual(data.revision(), revision, "Denied permanent selections preserve the student's bindings");

        var peer = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "TrialPeer"));
        h.assertValueEqual(GraduationRecallSlots.trialSlot(peer), -1, "An unlearned observer has no ice binding");
        h.assertTrue(GraduationRecallSlots.spellAt(peer, trialSlot, trialSlot) == null && !peer.hasData(ModAttachments.CASTING),
                "Another student's slot number cannot create a spell or attachment");
        peer.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
        SpellCatalog.normalizeSelection(peer);
        int peerSlot = GraduationRecallSlots.trialSlot(peer);
        h.assertValueEqual(GraduationRecallSlots.spellAt(peer, -1, peerSlot), SpellCatalog.ICICLE_FIELD.id(),
                "An observer with ice still sees ordinary ice");
        h.assertTrue(GraduationRecallSlots.previousOrNext(peer, peerSlot, storm, null) == null,
                "A student who only knows ice cannot recall a nonexistent second spell");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void graduationRecallAckBindsToExactSessionRevisionAndRequest(GameTestHelper h) {
        UUID session = UUID.randomUUID();
        long revision = 0x1_0000_0021L;
        var request = new GraduationRecallPayload(session, revision, -1, GraduationRecallSlots.TRIAL_SPELL, 13);
        var ack = new GraduationRecallPayload.Ack(session, revision, revision + 1, 13);
        var retired = new GraduationRecallPayload.Ack(session, revision, -1, 13);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            GraduationRecallPayload.STREAM_CODEC.encode(buf, request);
            h.assertValueEqual(GraduationRecallPayload.STREAM_CODEC.decode(buf), request, "G carries its expected target and original scope");
            GraduationRecallPayload.Ack.STREAM_CODEC.encode(buf, ack);
            var decoded = GraduationRecallPayload.Ack.STREAM_CODEC.decode(buf);
            h.assertValueEqual(decoded, ack, "Acceptance carries the server's confirmed selection revision");
            h.assertTrue(decoded.answers(session, revision, 13), "Matching request is acknowledged");
            h.assertFalse(decoded.answers(UUID.randomUUID(), revision, 13), "Old round cannot resolve the next round");
            h.assertFalse(decoded.answers(session, revision + 1, 13), "Old request revision cannot clear the next selection");
            h.assertFalse(decoded.answers(session, revision, 14), "Other requests in the same round are independent");
            GraduationRecallPayload.Ack.STREAM_CODEC.encode(buf, retired);
            h.assertValueEqual(GraduationRecallPayload.Ack.STREAM_CODEC.decode(buf), retired, "A retired round returns an explicit refusal");
            h.assertFalse(buf.isReadable(), "All wire fields consumed");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oldVanillaUseCannotBeginTheSavedSpellBeforeTheEndReceipt(GameTestHelper h) {
        var profile = new GameProfile(UUID.randomUUID(), "EndReceipt");
        var owner = new FakePlayer(h.getLevel(), profile);
        var otherConnection = new FakePlayer(h.getLevel(), profile);
        var staff = ModContent.TRAINING_STAFF.get();
        owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.WATER_BOLT.id());
        SpellCatalog.normalizeSelection(owner);
        owner.setData(ModAttachments.MANA, ManaData.full(100));
        owner.setItemInHand(InteractionHand.MAIN_HAND, staff.getDefaultInstance());
        UUID session = UUID.randomUUID();
        var end = new GraduationRecallPayload.Retired(session);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            GraduationRecallPayload.retiring(owner, session);
            h.assertFalse(GraduationRecallPayload.blocksOrdinaryUse(otherConnection), "A separate connection with the same profile is independent");
            h.assertFalse(end.accept(otherConnection), "Another connection cannot confirm the owner's END");
            h.assertFalse(new GraduationRecallPayload.Retired(UUID.randomUUID()).accept(owner), "A different round cannot lift the barrier");
            staff.use(owner.level(), owner, InteractionHand.MAIN_HAND);
            h.assertFalse(owner.isUsingItem(), "Already-queued vanilla use cannot start the pre-exam water spell");
            h.assertTrue(SpellCatalog.active(owner) == null, "Rejected use records no active ordinary cast");
            owner.setItemInHand(InteractionHand.MAIN_HAND, Items.SPYGLASS.getDefaultInstance());
            Items.SPYGLASS.use(owner.level(), owner, InteractionHand.MAIN_HAND);
            h.assertTrue(owner.isUsingItem() && owner.getUseItem().is(Items.SPYGLASS), "Other held items work before END is confirmed");
            owner.stopUsingItem();

            GraduationRecallPayload.Retired.STREAM_CODEC.encode(buf, end);
            var received = GraduationRecallPayload.Retired.STREAM_CODEC.decode(buf);
            h.assertTrue(received.equals(end) && !buf.isReadable() && received.accept(owner), "The decoded receipt releases its exact owner and round");
            h.assertFalse(received.accept(owner), "A duplicate receipt consumes nothing");
            owner.setItemInHand(InteractionHand.MAIN_HAND, staff.getDefaultInstance());
            staff.use(owner.level(), owner, InteractionHand.MAIN_HAND);
            h.assertTrue(owner.isUsingItem() && SpellCatalog.active(owner) == SpellCatalog.WATER_BOLT,
                    "A fresh use after END confirms the ordinary saved spell");
        } finally {
            buf.release();
            owner.stopUsingItem();
            GraduationRecallPayload.opened(owner);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void retirementFollowsItsConnectionAcrossLevelsAndEndsOnLogoutOrNewTurn(GameTestHelper h) {
        var owner = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "EndTransfer"));
        var nether = h.getLevel().getServer().getLevel(Level.NETHER);
        h.assertTrue(nether != null && nether != h.getLevel(), "The fixture supplies a second real dimension");
        UUID first = UUID.randomUUID(), next = UUID.randomUUID();
        try {
            GraduationRecallPayload.retiring(owner, first);
            owner.setServerLevel(nether);
            h.assertTrue(GraduationRecallPayload.blocksOrdinaryUse(owner), "Changing dimension never lets an old use overtake END");
            h.assertTrue(new GraduationRecallPayload.Retired(first).accept(owner), "The new dimension can acknowledge the old view");
            GraduationRecallPayload.retiring(owner, first);
            GraduationRecallPayload.opened(owner);
            h.assertFalse(GraduationRecallPayload.blocksOrdinaryUse(owner), "Opening the next authoritative turn supersedes the previous retirement");
            GraduationRecallPayload.retiring(owner, next);
            h.assertFalse(new GraduationRecallPayload.Retired(first).accept(owner), "A delayed earlier END cannot release a later retirement");
            GraduationRecallPayload.loggedOut(new PlayerEvent.PlayerLoggedOutEvent(owner));
            h.assertFalse(GraduationRecallPayload.blocksOrdinaryUse(owner), "Disconnect discards an unconfirmed END");
        } finally {
            owner.setServerLevel(h.getLevel());
            GraduationRecallPayload.opened(owner);
        }
        h.succeed();
    }

    private GraduationRecallGameTests() {}
}
