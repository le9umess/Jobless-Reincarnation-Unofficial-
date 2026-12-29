package dev.joblessreincarnation.worldgen.demon.portal;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Pure rules shared by direct contacts and the last check before vanilla's portal search. */
final class PortalRules {
    static final int SEARCH_MARGIN = 176;
    static final int MESSAGE_DELAY = 60;
    static final int CONFIRM_TICKS = 600;
    static final int RETURN_RANGE = 8;
    static final int LOAD_TICKS = 120;

    enum Gate { PASS, DENY, WAIT_FOR_EXIT }

    static Gate decide(boolean sealed, boolean locked, boolean fromNether, boolean alreadyInside,
                       BooleanSupplier searchAllowed) {
        if (sealed || (locked && fromNether && !searchAllowed.getAsBoolean())) return Gate.DENY;
        return alreadyInside ? Gate.WAIT_FOR_EXIT : Gate.PASS;
    }

    /** Block-aligned with vanilla's clamped target. Include riders protruding past the centre. */
    record Search(double minX, double minZ, double maxX, double maxZ) {
        static Search around(int x, int z, double reach) {
            double span = SEARCH_MARGIN + reach;
            return new Search(x - span, z - span, x + 1.0 + span, z + 1.0 + span);
        }
    }

    /** One visit, independent of how many portal block callbacks an entity receives per tick. */
    static final class Visit {
        private boolean notified;
        private long nextNotice;
        private UUID nonce;
        private long expires;

        boolean notifyOnce(long now, boolean inNether) {
            if (notified || now < nextNotice) return false;
            notified = true;
            nextNotice = now + MESSAGE_DELAY;
            nonce = inNether ? UUID.randomUUID() : null;
            expires = now + CONFIRM_TICKS;
            return true;
        }

        UUID nonce() { return nonce; }

        boolean consume(UUID supplied, long now) {
            if (now >= expires || nonce == null || !nonce.equals(supplied)) return false;
            nonce = null;
            return true;
        }

        void leave() { notified = false; }

        boolean finished(long now) {
            return !notified && now >= nextNotice && (nonce == null || now >= expires);
        }
    }

    private PortalRules() {}
}
