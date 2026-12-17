package dev.joblessreincarnation.roa;

import static dev.joblessreincarnation.roa.RoaEvent.*;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Two personal, independently confirmed handovers. No ownership of the actors between gifts. */
final class GiftWands {
    private GiftWands() {}

    static void offer(ServerPlayer player, RoaActor recipient) {
        var world = player.serverLevel();
        offer(player, recipient, () -> player.serverLevel() == world && RoaStory.world(world) != null
                && !RoaEra.after(world.getServer()) && RoaEstate.actor(world, recipient.isEris()) == recipient,
                () -> StoryAdvancements.onRoaBanquet(player));
    }

    private static boolean free(RoaActor actor) {
        return actor.level() instanceof ServerLevel w
                && !RoaEstate.leading(w) && !reserved(w) && !RoaLessons.busy(actor);
    }

    private static boolean eligible(ServerPlayer p, RoaActor recipient, RoaStudy before, BooleanSupplier present) {
        var story = RoaStory.read(p);
        return RoaStory.eligible(p) && p.connection != null && p.connection.getConnection().isConnected()
                && !p.hasDisconnected() && !p.isPassenger() && !p.isSleeping()
                && !p.isUsingItem() && p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && !recipient.inCoach() && NpcDialogues.validSpeaker(p, recipient) && story.tutor()
                && story.ride().isEmpty() && before.checkpoint() == RoaStudy.Checkpoint.DANCE
                && before.usable(story) && before.equals(RoaStudy.read(p)) && present.getAsBoolean()
                && PaulDuel.forPlayer(p) == null && GraduationExcursion.viewStage(p) == null;
    }

    // The native tests bind the same transactions to an isolated pair in the empty test world.
    static void offer(ServerPlayer p, RoaActor recipient, BooleanSupplier present, Runnable bothGiven) {
        var before = RoaStudy.read(p);
        if (!eligible(p, recipient, before, present)) return;
        if (!free(recipient)) {
            NpcDialogues.say(p, recipient, msg("banquet.busy"));
            return;
        }
        if (recipient.isEris() ? before.givenEris() : before.givenGhislaine()) {
            NpcDialogues.say(p, recipient, say("wands.already_given", recipient.getName()));
            return;
        }
        ItemStack hand = p.getMainHandItem();
        if (!hand.is(ModContent.TRAINING_STAFF.get())) {
            NpcDialogues.say(p, recipient, say("wands.need_wand"));
            return;
        }
        var transaction = new Gift(p, recipient, present, bothGiven, before, p.getInventory().selected, hand, hand.copy());
        transaction.ask(false);
    }

    private record Gift(ServerPlayer player, RoaActor recipient, BooleanSupplier present, Runnable bothGiven,
                        RoaStudy before, int slot, ItemStack hand, ItemStack snapshot) {
        private boolean valid() {
            return eligible(player, recipient, before, present) && free(recipient)
                    && !(recipient.isEris() ? before.givenEris() : before.givenGhislaine())
                    && player.getInventory().selected == slot
                    && player.getMainHandItem() == hand && hand.is(ModContent.TRAINING_STAFF.get())
                    && ItemStack.matches(snapshot, hand);
        }

        void ask(boolean finalTurn) {
            var line = say("wands.confirm", recipient.getName());
            var no = option("wands.confirm.no", () -> {});
            if (!finalTurn) {
                NpcDialogues.scene(player, recipient, this::valid, List.of(line),
                        option("event.next", () -> ask(true)), no);
            } else {
                NpcDialogues.scene(player, recipient, this::valid, List.of(line, say("event.reconfirm")),
                        no, option("wands.confirm.yes", this::commit));
            }
        }

        private void commit() {
            if (!valid()) return;
            boolean eris = recipient.isEris();
            var next = before.give(eris);
            if (next == before) return;
            // Explicit gift in either game mode. Mutate the exact selected stack before any notice or award.
            hand.shrink(1);
            if (hand.isEmpty()) player.getInventory().setItem(slot, ItemStack.EMPTY);
            player.getInventory().setChanged();
            player.setData(ModAttachments.ROA_STUDY, next);
            player.inventoryMenu.broadcastChanges();
            if (next.bothGiven()) bothGiven.run();
            recipient.getLookControl().setLookAt(player, 35, 30);
            recipient.swing(InteractionHand.MAIN_HAND);
            NpcDialogues.say(player, recipient, say(eris ? "wands.eris.receive" : "wands.ghislaine.receive"));
            var gesture = msg(eris ? "wands.eris.bow" : "wands.ghislaine.kneel");
            NpcDialogues.narrate(player, recipient,
                    next.bothGiven() ? List.of(gesture, msg("wands.all_done")) : List.of(gesture));
        }
    }
}
