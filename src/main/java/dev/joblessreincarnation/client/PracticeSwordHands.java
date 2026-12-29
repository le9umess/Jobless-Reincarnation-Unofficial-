package dev.joblessreincarnation.client;

/** Client-thread state only. Query the hand owners at tick end, never in a renderer or compatibility hook. */
final class PracticeSwordHands {
    // The vanilla hand renderer can lower the previous item over three tick steps (0.4 per step).
    private static final int REEQUIP_TICKS = 3;
    private static final int PREDICTION_TICKS = 8;
    private Object viewer, main, off, arm, lastAttack;
    private int slot, stableTicks;
    private boolean animated, vanillaMain, pressedBefore, baseline;
    private long predictedAt = -PREDICTION_TICKS;

    @FunctionalInterface
    interface Owners {
        Object owner(boolean mainHand) throws ReflectiveOperationException;
    }

    boolean animated() { return animated; }

    boolean vanillaArm(Object player, int selected, Object held, Object other, Object side) {
        return vanillaMain && !animated && matches(player, selected, held, other, side);
    }

    boolean matches(Object player, int selected, Object held, Object other, Object side) {
        return viewer == player && slot == selected && main == held && off == other && arm == side;
    }

    void clear() {
        viewer = main = off = arm = lastAttack = null;
        stableTicks = 0;
        vanillaMain = animated = pressedBefore = baseline = false;
        predictedAt = -PREDICTION_TICKS;
    }

    void update(Object player, int selected, Object held, Object other, Object side,
                boolean practice, boolean offEmpty, boolean firstPerson, boolean modelEnabled, Owners owners) {
        if (player == null) {
            clear();
            return;
        }
        boolean prior = animated && viewer == player;
        vanillaMain = animated = false; // An ownership query that reads the hook sees the original suppression.
        if (!matches(player, selected, held, other, side)) {
            // A new stack must not inherit the old item's prediction window. Preserve only
            // the key/clip edge on an ordinary slot change, so a fresh press is not swallowed.
            boolean swap = viewer == player;
            boolean heldPress = swap && pressedBefore;
            Object continuing = swap ? lastAttack : null;
            clear();
            viewer = player;
            slot = selected;
            main = held;
            off = other;
            arm = side;
            pressedBefore = heldPress;
            lastAttack = continuing;
        }
        boolean stable = stableTicks >= REEQUIP_TICKS;
        if (!stable) stableTicks++;
        // The arm may rise with the sword before a full animated model would be safe.
        // Cache the public owner at tick end. Never ask the renderer who owns this pass.
        boolean wholeModel = offEmpty && modelEnabled;
        if (practice && firstPerson && owners != null && (!wholeModel || stable)) {
            try {
                vanillaMain = "minecraft".equals(owners.owner(true));
                if (wholeModel) {
                    Object secondary = owners.owner(false);
                    animated = vanillaMain && "minecraft".equals(secondary);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                vanillaMain = animated = false;
            }
        }
        if (prior && !animated) baseline = true;
    }

    /** Retire the current press and clip on handover instead of starting them twice. */
    boolean swing(int tick, boolean pressed, boolean canStart, boolean using, Object clip) {
        if (animated || baseline) {
            predictedAt = -PREDICTION_TICKS;
            lastAttack = animated ? null : clip;
            pressedBefore = !animated && pressed;
            baseline = false;
            return false;
        }
        boolean predict = pressed && !pressedBefore && !using && canStart;
        if (predict) predictedAt = tick;
        boolean follow = clip != null && clip != lastAttack && !using && tick - predictedAt > PREDICTION_TICKS;
        pressedBefore = pressed;
        lastAttack = clip;
        return predict || follow;
    }
}
