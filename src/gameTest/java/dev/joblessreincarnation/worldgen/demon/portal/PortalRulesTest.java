package dev.joblessreincarnation.worldgen.demon.portal;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.util.UUID;

import static dev.joblessreincarnation.worldgen.demon.portal.PortalRules.Gate.*;

/** Plain Java 21 unit checks. No game, registries, or live save required. */
public final class PortalRulesTest {
    public static void main(String[] args) {
        portalPolicyAndRelease();
        projectedSearchIncludesTheFarLip();
        privateOfferIsSingleUse();
        System.out.println("PASS PortalRulesTest: world policy, release, atlas margin, private confirmation");
    }

    private static void portalPolicyAndRelease() {
        var never = (java.util.function.BooleanSupplier) () -> { throw new AssertionError("unexpected portal search"); };
        for (boolean fromNether : new boolean[]{false, true}) {
            check(PortalRules.decide(false, false, fromNether, false, never) == PASS, "ordinary / old / opened");
            check(PortalRules.decide(true, true, fromNether, false, never) == DENY, "sealed");
            check(PortalRules.decide(true, true, fromNether, true, never) == DENY, "still sealed");
            check(PortalRules.decide(false, false, fromNether, true, never) == WAIT_FOR_EXIT, "no surprise transfer");
            check(PortalRules.decide(false, false, fromNether, false, never) == PASS, "reentered");
        }
        check(PortalRules.decide(false, true, false, false, never) == PASS, "conflict still allows Nether");
        check(PortalRules.decide(false, true, true, false, () -> true) == PASS, "safe return in conflict");
        check(PortalRules.decide(false, true, true, false, () -> false) == DENY, "protected return in conflict");
    }

    private static void projectedSearchIncludesTheFarLip() {
        for (long seed : new long[]{0, 42, -42, 945601272413284209L, Long.MIN_VALUE, Long.MAX_VALUE}) {
            var atlas = new DemonAtlas(seed);
            var main = atlas.main();
            int east = main.x() + main.gate();
            int west = main.x() - main.gate();
            check(!atlas.intersects(east + 121, main.z(), east + 122, main.z() + 1), "point outside");
            check(touches(atlas, east + 121, main.z(), 0), "search crosses the line");
            check(touches(atlas, east + 176, main.z(), 0), "east tangency");
            check(touches(atlas, west - 177, main.z(), 0), "west tangency");
            check(!touches(atlas, east + 178, main.z(), .3), "clear player");
            check(touches(atlas, east + 178, main.z(), 2.5), "wide passenger");
        }
    }

    private static boolean touches(DemonAtlas atlas, int x, int z, double reach) {
        var area = PortalRules.Search.around(x, z, reach);
        return atlas.intersects(area.minX(), area.minZ(), area.maxX(), area.maxZ());
    }

    private static void privateOfferIsSingleUse() {
        var a = new PortalRules.Visit();
        var c = new PortalRules.Visit();
        check(a.notifyOnce(0, false) && a.nonce() == null, "no offer outside the Nether");
        check(!a.notifyOnce(100, false), "remaining inside never repeats");
        a.leave();
        check(a.notifyOnce(120, true) && c.notifyOnce(120, true), "two independent offers");
        UUID first = a.nonce();
        check(!c.consume(first, 121) && !a.consume(c.nonce(), 121), "cross-player rejection");
        a.leave();
        check(!a.notifyOnce(179, true), "cooldown");
        check(a.consume(first, 179), "step out to click");
        check(!a.consume(first, 179), "replay");
        check(a.notifyOnce(180, true), "renewed after leaving");
        check(!a.consume(first, 181), "previous entry");
        check(!a.consume(a.nonce(), 780), "expiry");
        a.leave();
        check(a.finished(780), "retirement");
        check(!new PortalRules.Visit().consume(c.nonce(), 121), "reconnection does not restore a ticket");
        check(c.consume(c.nonce(), 121), "peer still eligible");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
