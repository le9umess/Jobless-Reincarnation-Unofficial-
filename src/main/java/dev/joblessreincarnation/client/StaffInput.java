package dev.joblessreincarnation.client;

import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.magic.TrainingStaffItem;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import org.jetbrains.annotations.Nullable;

/** Selection precedes vanilla release; H settles only after vanilla updates slots and movement. */
public final class StaffInput {
    private static boolean awaitUseRelease;
    @Nullable private static LocalPlayer trialUser;
    private static ItemStack trialStaff = ItemStack.EMPTY;
    private static int trialStaffSlot;
    public static boolean waitingForRelease() { return awaitUseRelease || JournalInput.waitingForFreshUse(); }
    public static void requireUseRelease() {
        if (Minecraft.getInstance().options.keyUse.isDown()) awaitUseRelease = true;
    }

    private static void trackTrialUse(@Nullable LocalPlayer player) {
        boolean usingStaff = player != null && player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && player.getUseItem().is(ModContent.TRAINING_STAFF.get());
        if (trialUser != null && (player != trialUser || !usingStaff || player.getMainHandItem() != trialStaff
                || player.getUseItem() != trialStaff || player.getInventory().selected != trialStaffSlot)) {
            if (usingStaff && player == trialUser) player.stopUsingItem();
            trialUser = null;
            trialStaff = ItemStack.EMPTY;
            requireUseRelease();
            return;
        }
        if (trialUser == null && usingStaff && RecallSelectionRequests.confirmedSelection(player) != null) {
            trialUser = player;
            trialStaff = player.getUseItem();
            trialStaffSlot = player.getInventory().selected;
        }
    }

    /** Invalidate the previous gameplay press. Do not release a held cast as a spell. */
    public static void sceneBoundary(boolean entering) {
        var game = Minecraft.getInstance();
        if (entering && game.player != null && game.getConnection() != null) {
            DismissInputState.cancelForJournal();
            if (game.player.isUsingItem() && SpellCasting.isMagicUse(game.player.getUseItem()))
                game.player.stopUsingItem();
        }
        trialUser = null;
        trialStaff = ItemStack.EMPTY;
        SpellRecall.drop();
        RecallSelectionRequests.clear();
        TutorInput.invalidateContext();
        JournalInput.closing();
        requireUseRelease();
    }

    public static void beforeClientTick(ClientTickEvent.Pre event) {
        if (dev.joblessreincarnation.client.turn.TurningPointClient.busy()) return;
        Minecraft minecraft = Minecraft.getInstance();
        var player = minecraft.player;
        boolean journal = JournalInput.beforeTick();
        trackTrialUse(player);
        if (!minecraft.options.keyUse.isDown()) awaitUseRelease = false;
        if (journal) {
            SpellRecall.drop();
            DismissInputState.beforeTick(false);
            return;
        }
        if (player == null) {
            SpellRecall.drop();
            DismissInputState.beforeTick(false); return;
        }
        // Combat view: the player's look follows the crosshair before anything this tick reads it.
        dev.joblessreincarnation.client.combat.StaffAim.beforeTick(minecraft, player);
        boolean eligible = eligible(minecraft, player);
        DismissInputState.beforeTick(SpellRecall.beforeTick(minecraft, player, eligible));
        boolean usingStaff = player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && TrainingStaffItem.isWand(player.getUseItem());
        boolean crouchingNow = minecraft.options.keyShift.isDown();
        // Vanilla releases later in this tick: crouch first, then the whole look, then vanilla's own release. In the combat
        // view the look travels in this tick's movement packet and vanilla's release is held until right after it.
        for (var step : dev.joblessreincarnation.combat.ReleaseSync.plan(eligible, minecraft.options.keyUse.isDown(), usingStaff, crouchingNow,
                player.isShiftKeyDown(), dev.joblessreincarnation.client.combat.StaffAim.canSync(minecraft, player))) {
            switch (step) {
                case SNEAK -> player.connection.send(new ServerboundPlayerCommandPacket(player, crouchingNow
                        ? ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY : ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
                case ROTATION -> dev.joblessreincarnation.client.combat.StaffAim.prepareRelease(minecraft, player);
            }
        }
    }
    /** With the staff in hand, in the game itself, with nothing in the way: the spell key and its hotbar keys are ours. */
    static boolean eligible(Minecraft minecraft, LocalPlayer player) {
        return !dev.joblessreincarnation.client.turn.TurningPointClient.busy()
                && player.isAlive() && !player.isSpectator() && !minecraft.isPaused() && minecraft.isWindowActive()
                && minecraft.screen == null && minecraft.getOverlay() == null
                && SpellCasting.canUseWand(player, player.getMainHandItem());
    }
    public static void afterClientTick(ClientTickEvent.Post event) {
        if (dev.joblessreincarnation.client.turn.TurningPointClient.busy()) return;
        DismissInputState.afterTick();
        LocalPlayer player = Minecraft.getInstance().player;
        trackTrialUse(player);
        if (player == null) return;
        SpellRecall.afterTick(player);
        OvercastCue.afterTick(player);
        dev.joblessreincarnation.client.aura.AuraCues.afterTick(Minecraft.getInstance());
    }
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.isUseItem() && minecraft.player != null
                && dev.joblessreincarnation.client.omen.OmenGestureClient.isActive(minecraft.player)) {
            // Never predict an ordinary release while the private staff prop is still raised.
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (event.isUseItem()) trackTrialUse(minecraft.player);
        if (event.isUseItem() && minecraft.player != null
                && ((JournalInput.waitingForFreshUse() && SpellCasting.isMagicUse(minecraft.player.getMainHandItem()))
                || ((awaitUseRelease || DismissInputState.blocksUse())
                && TrainingStaffItem.isWand(minecraft.player.getMainHandItem())))) {
            event.setCanceled(true);
            event.setSwingHand(false);
        } else if (event.isUseItem() && minecraft.player != null && TrainingStaffItem.isWand(minecraft.player.getMainHandItem())
                && SpellRecall.holdsBackUse(minecraft.player)) {
            event.setCanceled(true);
            event.setSwingHand(false);
        } else if (event.isUseItem() && event.getHand() == InteractionHand.MAIN_HAND && minecraft.player != null) {
            // Combat view: face the crosshair before vanilla builds the use packet, which carries the look itself.
            dev.joblessreincarnation.client.combat.StaffAim.beforeUse(minecraft, minecraft.player);
        }
    }
    private StaffInput() {}
}
