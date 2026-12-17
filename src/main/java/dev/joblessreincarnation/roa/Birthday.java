package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** A personal invitation after the shared transition. The gift is a receipt, not a check for item ownership. */
final class Birthday extends RoaEvent {
    Birthday(ServerPlayer owner, BlockPos city, RoaActor eris, RoaActor guide) {
        super(owner, city, eris, guide);
    }

    static boolean graduated(ServerPlayer player) {
        var calendar = GraduationExamData.existing(player.serverLevel().getServer().overworld());
        return calendar != null && calendar.readable() && calendar.passed(player.getUUID());
    }

    @Override void open(RoaActor speaker) {
        if (!RoaEra.after(world.getServer())) { end(true); return; }
        if (!NpcDialogues.validSpeaker(player, guide)) {
            dialogue(speaker, List.of(msg("bday10.ghislaine.tail")),
                    option("event.next", () -> go(SceneSite.STUDY, () -> promise(true))), leave());
            return;
        }
        promise(false);
    }

    private void promise(boolean introduced) {
        if (!NpcDialogues.validSpeaker(player, guide)) { end(true); return; }
        var request = say("bday10.ghislaine.stall." + (graduated(player) ? "graduated" : "general"));
        var pages = introduced ? List.of(request) : List.of(msg("bday10.ghislaine.tail"), request);
        dialogue(guide, pages, option("bday10.ghislaine.choice_promise", () -> {
            travelling(guide, say("bday10.ghislaine.promised"));
            go(SceneSite.HALL, this::celebrate);
        }), leave());
    }

    private boolean present() {
        return live() && SceneSite.HALL.near(city, player.position(), 6)
                && SceneSite.HALL.near(city, eris.position(), 7)
                && SceneSite.HALL.near(city, guide.position(), 7);
    }

    private void celebrate() {
        if (!present() || !BoreasHost.meet(world, city, SceneSite.HALL)) {
            blockedBy(msg("banquet.venue_blocked"));
            return;
        }
        dialogue(eris, List.of(say("bday10.party.eris_surprise")), option("event.next", this::family), leave());
    }

    private void family() {
        var sauros = BoreasHost.find(world, false);
        var philip = BoreasHost.find(world, true);
        if (!present() || sauros == null || philip == null) { end(true); return; }
        sauros.getLookControl().setLookAt(player, 35, 30);
        NpcDialogues.narrate(player, sauros, List.of(say("bday10.party.sauros")));
        waitFor(140, () -> {
            if (!present() || !philip.isAlive() || philip.isRemoved()) { end(true); return; }
            philip.getLookControl().setLookAt(player, 35, 30);
            NpcDialogues.narrate(player, philip, List.of(say("bday10.party.philip")));
            waitFor(145, this::presentStaff);
        });
    }

    private boolean readyToPresent() {
        if (!present() || !NpcDialogues.validSpeaker(player, eris)) return false;
        var philip = BoreasHost.find(world, true);
        var sauros = BoreasHost.find(world, false);
        return philip != null && sauros != null && SceneSite.HALL.near(city, philip.position(), 9)
                && SceneSite.HALL.near(city, sauros.position(), 9);
    }

    private void presentStaff() {
        if (!readyToPresent()) {
            end(true);
            return;
        }
        eris.swing(InteractionHand.MAIN_HAND);
        dialogue(eris, List.of(say("bday10.party.eris_present")), option("bday10.party.choice_accept", () -> {
            if (!readyToPresent()) { end(true); return; }
            var before = RoaStudy.read(player);
            var birthday = before.birthday();
            if (birthday == before) { end(true); return; }
            // Commit the celebration before trying to give the item. A full inventory gets a claim, not a replay.
            player.setData(ModAttachments.ROA_STUDY, birthday);
            issue(player, eris);
            end(false);
        }), leave());
    }

    static void collect(ServerPlayer player, RoaActor actor) {
        var level = player.serverLevel();
        if (!RoaEra.after(level.getServer()) || RoaStory.world(level) == null || !RoaStory.eligible(player)
                || actor != RoaEstate.actor(level, true) || !NpcDialogues.validSpeaker(player, actor)
                || player.isPassenger() || player.isSleeping() || player.isUsingItem()
                || RoaEstate.leading(level) || RoaLessons.busy(actor)) return;
        issue(player, actor);
    }

    private static void issue(ServerPlayer player, RoaActor eris) {
        var before = RoaStudy.read(player);
        if (before.claimed() || before.checkpoint() != RoaStudy.Checkpoint.BIRTHDAY) return;
        var delivery = give(player, () -> RoaEra.recordStaff(player));
        if (delivery != Delivery.GIVEN) {
            String key = switch (delivery) {
                case FULL -> "bday10.staff_pending";
                case RECOVERED -> "bday10.staff_logged";
                default -> "timeskip.write_failed";
            };
            NpcDialogues.narrate(player, eris, List.of(msg(key)));
            return;
        }
        StoryAdvancements.onAquaHeartia(player);
        eris.swing(InteractionHand.MAIN_HAND);
        NpcDialogues.narrate(player, eris, List.of(say("bday10.party.eris_after"), msg("bday10.staff_received")));
    }

    enum Delivery { GIVEN, FULL, UNAVAILABLE, RECOVERED }

    /** A .dat_old fallback can roll an already delivered gift back to "pending". No new item is minted. */
    static boolean recover(ServerPlayer player, RoaEra era) {
        var before = RoaStudy.read(player);
        var after = before.claim();
        if (after == before || !before.usable(RoaStory.read(player)) || !era.hasStaff(player.getUUID())) return false;
        player.setData(ModAttachments.ROA_STUDY, after);
        return true;
    }

    static Delivery give(ServerPlayer player, java.util.function.Supplier<RoaEra.Receipt> checkpoint) {
        var before = RoaStudy.read(player);
        var history = RoaStory.read(player);
        if (!before.usable(history) || !history.tutor() || history.ride().isPresent()
                || player.containerMenu != player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty())
            return Delivery.UNAVAILABLE;
        var after = before.claim();
        if (after == before) return Delivery.UNAVAILABLE;
        int slot = player.getInventory().getFreeSlot();
        if (slot < 0) return Delivery.FULL;
        var receipt = checkpoint.get();
        if (receipt == RoaEra.Receipt.UNAVAILABLE) return Delivery.UNAVAILABLE;
        if (receipt == RoaEra.Receipt.EXISTING) {
            player.setData(ModAttachments.ROA_STUDY, after);
            return Delivery.RECOVERED;
        }
        // Inventory.add can report success in creative even if it discarded a full stack.
        player.getInventory().setItem(slot, new ItemStack(ModContent.AQUA_HEARTIA.get()));
        player.setData(ModAttachments.ROA_STUDY, after);
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
        return Delivery.GIVEN;
    }

    @Override void release() { BoreasHost.rest(world, city); }
}
