package dev.joblessreincarnation.client.graduation;

import java.util.HashSet;
import java.util.Set;

/** One selection per physical press, after the player has navigated to an answer. */
public final class InvitationKeys {
    private final Set<Integer> down = new HashSet<>(3);

    public boolean press(int key, boolean answerFocused) {
        return down.add(key) && answerFocused;
    }

    public void release(int key) { down.remove(key); }
}
