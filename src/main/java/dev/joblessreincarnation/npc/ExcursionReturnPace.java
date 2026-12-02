package dev.joblessreincarnation.npc;

/** Movement on the two recorded return tracks. The lead can stay attached while one actor
 * finishes its last few steps or the pair changes direction. */
enum ExcursionReturnPace {
    INDEPENDENT, WALK, WAIT_FOR_HORSE, WAIT_FOR_TEACHER;

    static boolean withinLead(double gapSquared) {
        return gapSquared <= 16 * 16;
    }

    static ExcursionReturnPace decide(double gapSquared, double forwardProjection, int teacherStep, int horseStep) {
        if (!Double.isFinite(gapSquared) || teacherStep < 0 || horseStep < 0) return INDEPENDENT;
        if (gapSquared > 5 * 5) return WAIT_FOR_HORSE;
        if (teacherStep > 0 && forwardProjection >= -2) return WAIT_FOR_TEACHER;
        return WALK;
    }
}
