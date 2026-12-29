package dev.joblessreincarnation.client;

import net.minecraft.world.level.Level;

/**
 * Angles for looks that turn or pulse with a clock that only ever runs on: the world's ticks, the milliseconds since the game was
 * started, or an entity's number, which counts every entity made since then. {@link net.minecraft.util.Mth#sin} gives one and the
 * same answer for every angle past some 205,900 radians: fed such a clock as it is, a ball falls flat and a glow stops pulsing
 * within hours of play. So only what is left of the last turn is handed on. Add to it freely, but multiply it by whole numbers
 * only.
 */
public final class ClockAngle {
    private static final double TURN = 2.0 * Math.PI;

    /** Where something turning at {@code speed} radians a tick of the world stands now. */
    static float ofWorld(Level level, float partialTick, double speed) {
        return withinTurn((level.getGameTime() + (double) partialTick) * speed);
    }

    /** The same direction, less than a full turn from zero. Work {@code angle} out in doubles: a float is too coarse for one this large. */
    public static float withinTurn(double angle) {
        return (float) (angle % TURN);
    }

    private ClockAngle() {}
}
