package dev.joblessreincarnation.client;

/**
 * Standalone JDK 21 checks. No bootstrapping, world, renderer, packets or window.
 * Pass camera, water, stone or reset to exercise just one group.
 */
public final class CastVisibilityChecks {
    private record Caster(int id) {}

    public static void main(String[] args) {
        if (args.length == 0) args = new String[] {"camera", "water", "stone", "reset"};
        for (String test : args) {
            switch (test) {
                case "camera" -> camera();
                case "water", "stone" -> handoff(test);
                case "reset" -> reset();
                default -> throw new IllegalArgumentException(test);
            }
            System.out.println("Cast visibility: " + test + " passed");
        }
    }

    private static void camera() {
        var self = new Caster(23);
        var other = new Caster(24);
        check(CastVisibility.hideWater(self, self, self, false, 0.1), "owner first frame at eye - 0.1");
        check(CastVisibility.hideWater(self, self, self, false, Math.nextDown(2.6)), "near edge");
        check(!CastVisibility.hideWater(self, self, self, false, 2.6), "exactly 2.6 is visible");
        check(!CastVisibility.hideWater(self, self, self, false, 3.1), "past camera");
        check(!CastVisibility.hideWater(self, self, self, true, 0.1), "F5 close to a wall");
        check(!CastVisibility.hideWater(other, other, self, false, 0.1), "observer close to the shot");
        check(!CastVisibility.hideWater(other, self, self, false, 0.1), "observer following shooter");
        check(!CastVisibility.hideWater(self, other, self, false, 0.1), "different camera");
        check(!CastVisibility.hideWater(self, self, null, false, 0.1), "unknown owner");
        check(!CastVisibility.hideWater(null, null, null, false, 0.1), "no client");
    }

    private static void handoff(String spell) {
        var water = new CastVisibility<Caster>();
        var stone = new CastVisibility<Caster>();
        var chosen = spell.equals("water") ? water : stone;
        var other = chosen == water ? stone : water;
        var a = new Caster(23);
        var b = new Caster(24);
        var early = chosen.gather(a, 50);
        var queued = chosen.gather(a, 52);
        var secondPlayer = chosen.gather(b, 52);
        var secondSpell = other.gather(a, 52);
        var missing = chosen.gather(null, 52);
        chosen.release(null, 52);
        check(!early.released() && !queued.released(), "without spawn only the natural timer applies");
        chosen.release(a, 52);
        check(early.released() && queued.released(), "older and queued cores suppressed before another tick");
        check(!secondPlayer.released() && !secondSpell.released() && !missing.released(), "no collateral removal");
        for (int tick = 52; tick <= 54; tick++) {
            check(chosen.gather(a, tick).released(), "late focus for same caster and spell");
        }
        var fresh = chosen.gather(a, 55);
        check(!fresh.released() && queued.released(), "new focus never revives queued cores");
        chosen.release(a, 70);
        check(fresh.released() && !secondPlayer.released(), "second shot");
        var c = new Caster(25);
        chosen.release(c, 77);
        check(chosen.gather(c, 78).released(), "spawn arrived before any focus");
        check(!chosen.gather(c, 80).released(), "late window bounded");
    }

    private static void reset() {
        var state = new CastVisibility<Caster>();
        var departing = new Caster(23);
        var replacement = new Caster(23);
        state.release(departing, 7);
        var live = state.gather(replacement, 7);
        check(!live.released(), "equal numeric ids cannot alias player instances");
        state.forget(departing);
        check(!live.released(), "late leave cannot affect replacement");
        state.forget(replacement);
        check(live.released(), "despawn");
        var queued = state.gather(replacement, 7);
        state.release(departing, 7);
        state.clear();
        check(queued.released(), "close or level unload retires existing cores");
        check(!state.gather(departing, 7).released(), "no late window carried between levels");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private CastVisibilityChecks() {}
}
