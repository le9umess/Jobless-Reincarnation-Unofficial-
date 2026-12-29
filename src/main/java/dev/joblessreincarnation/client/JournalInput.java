package dev.joblessreincarnation.client;

import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.network.OpenJournalPayload;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** The journal wins same-tick spell input and requires a real new use press after closing. */
public final class JournalInput {
    private static final JournalUseGate GATE = new JournalUseGate();
    public static boolean waitingForFreshUse() { return GATE.waitingForFreshUse(); }
    public static boolean acceptsFreshContextPress() { return GATE.acceptsFreshContextPress(); }

    /** Called before StaffInput consumes G/H or vanilla can release an item. */
    public static boolean beforeTick() {
        Minecraft minecraft = Minecraft.getInstance();
        boolean requested = false;
        while (SpellKeys.JOURNAL.consumeClick()) requested = true;
        boolean present = minecraft.player != null && minecraft.level != null;
        GATE.beforeTick(present, minecraft.screen instanceof JournalPage);
        if (!present) return false;
        if (requested && open()) return true;
        return minecraft.screen instanceof JournalPage;
    }
    /** Opens the journal at its first tab, the diary. */
    public static boolean open() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || !minecraft.player.isAlive()
                || minecraft.player.isSpectator() || minecraft.screen != null || minecraft.getOverlay() != null
                || minecraft.isPaused() || !minecraft.isWindowActive()) return false;
        while (SpellKeys.CYCLE.consumeClick()) {} // K has priority over simultaneous G.
        GATE.open();
        DismissInputState.cancelForJournal();
        PacketDistributor.sendToServer(OpenJournalPayload.INSTANCE);
        SpellCasting.openJournal(minecraft.player); // stopUsingItem, never releaseUsingItem.
        minecraft.setScreen(new dev.joblessreincarnation.client.diary.DiaryTabScreen());
        boolean opened = minecraft.screen instanceof JournalPage;
        // Another client mod may veto/rewrite ScreenEvent.Opening. Never leave a permanent input lock.
        if (!opened) closing();
        return opened;
    }
    /** Explicit boundary for a vetoed opening or a scene transition. Page exits are detected in beforeTick. */
    public static void closing() { GATE.closing(); }
    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_PRESS
                && Minecraft.getInstance().options.keyUse.matches(event.getKey(), event.getScanCode())) freshPress();
    }
    public static void onMouseInput(InputEvent.MouseButton.Post event) {
        if (event.getAction() == GLFW.GLFW_PRESS
                && Minecraft.getInstance().options.keyUse.matchesMouse(event.getButton())) freshPress();
    }
    private static void freshPress() {
        Minecraft minecraft = Minecraft.getInstance();
        GATE.press(minecraft.player != null && minecraft.level != null && minecraft.screen == null
                && minecraft.getOverlay() == null && !minecraft.isPaused() && minecraft.isWindowActive());
    }
    private JournalInput() {}
}


