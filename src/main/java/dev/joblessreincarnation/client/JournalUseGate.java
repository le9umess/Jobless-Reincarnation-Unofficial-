package dev.joblessreincarnation.client;

/** Client-tick timing for a fresh gameplay press. No screen, player or input devices are retained. */
public final class JournalUseGate {
    private boolean freshUseRequired;
    private long clientTicks, acceptPressAfterTick;

    public boolean waitingForFreshUse() { return freshUseRequired; }
    public boolean acceptsFreshContextPress() { return clientTicks > acceptPressAfterTick; }

    public void beforeTick(boolean playerAndLevelPresent, boolean journalPage) {
        clientTicks++;
        if (!playerAndLevelPresent) {
            freshUseRequired = false;
            acceptPressAfterTick = clientTicks - 1;
        } else if (acceptPressAfterTick == Long.MAX_VALUE && !journalPage) {
            // removed() still sees the old page. Observe the replacement once it has settled.
            // A press during this first tick outside the journal is still too early.
            acceptPressAfterTick = clientTicks;
        }
    }

    public void open() {
        freshUseRequired = true;
        acceptPressAfterTick = Long.MAX_VALUE;
    }

    /** Explicit boundary for an opening veto or a scene transition between ticks. */
    public void closing() {
        freshUseRequired = true;
        acceptPressAfterTick = clientTicks + 1;
    }

    /** Only an actual press event can release the latch, never a logical key release or repeat. */
    public void press(boolean gameplayContext) {
        if (gameplayContext && acceptsFreshContextPress()) freshUseRequired = false;
    }
}
