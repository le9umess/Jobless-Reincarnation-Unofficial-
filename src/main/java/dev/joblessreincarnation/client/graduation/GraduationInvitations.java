package dev.joblessreincarnation.client.graduation;

/** Holds one private OPEN until its intended screen is available. Used only on the client main thread. */
final class GraduationInvitations {
    record Open(long revision, int requestId) {}

    private Object owner, world;
    private long handledThrough = -1;
    private Open pending;
    private int retryIn;

    void bind(Object player, Object level) {
        // Local players in different worlds can compare equal by numerical entity ID.
        if (player == owner && level == world) return;
        owner = player;
        world = level;
        handledThrough = -1;
        pending = null;
        retryIn = 0;
    }

    void observe(long revision, boolean invited) {
        // The INVITED snapshot may arrive before the UI can show its matching OPEN.
        handledThrough = Math.max(handledThrough, invited ? revision - 1 : revision);
        if (pending != null && pending.revision() <= handledThrough) pending = null;
    }

    void offer(long revision, int requestId, int activeRequest) {
        if (revision <= handledThrough) return;
        if (requestId != 0 && requestId != activeRequest) {
            // Retire strictly older queued invitations; a foreign request ID cannot consume a matching reply.
            observe(revision, true);
            return;
        }
        if (pending == null || revision > pending.revision()) {
            pending = new Open(revision, requestId);
            retryIn = 0;
        }
    }

    void unavailable() {
        if (pending != null) observe(pending.revision(), false);
    }

    Open next(boolean screenFree, boolean hasOverlay, int activeRequest) {
        if (pending == null) return null;
        if (pending.requestId() != 0 && pending.requestId() != activeRequest) {
            observe(pending.revision(), false);
            return null;
        }
        if (hasOverlay || pending.requestId() == 0 && !screenFree) return null;
        if (retryIn > 0) {
            retryIn--;
            return null;
        }
        return pending;
    }

    void attempted(Open open, boolean shown) {
        if (open != pending) return;
        if (shown) observe(open.revision(), false);
        else retryIn = 10; // Another mod can veto a screen transition. Keep the invitation and yield briefly.
    }
}
