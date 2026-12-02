package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.GraduationAssistNotices;
import dev.joblessreincarnation.npc.GraduationView;
import java.util.LinkedHashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Private journal state for one local player in one client world. */
final class GraduationTreeNotice {
    private static final String TRIP = "message.jobless_reincarnation.graduation.trip.";
    private static final UUID NO_ENTITY = new UUID(0, 0);
    private final LinkedHashSet<UUID> seen = new LinkedHashSet<>();
    @Nullable private BlockPos tree;
    private long departureTick = -1, day;
    private boolean confirmed;

    boolean receive(NpcDialoguePayload message, long dayTime, long now) {
        if (message.pages().size() != 1) return false;
        var page = message.pages().getFirst();
        if (!page.getSiblings().isEmpty() || !(page.getContents() instanceof TranslatableContents text)) return false;
        if (GraduationAssistNotices.TREE.equals(text.getKey())) {
            if (message.mode() != NpcDialoguePayload.Mode.NARRATION || message.npcId() != -1
                    || !NO_ENTITY.equals(message.npcUuid()) || !Level.OVERWORLD.location().equals(message.dimension())) return false;
            var args = text.getArgs();
            if (args.length != 3) return false;
            Integer x = integer(args[0]), y = integer(args[1]), z = integer(args[2]);
            if (x == null || y == null || z == null || !firstNotice(message.sessionId())) return false;
            if (Math.floorMod(dayTime, 24000L) >= 12000L) return false;
            long today = Math.floorDiv(dayTime, 24000L);
            if (departureTick >= 0 && !inTime(dayTime, now)) return false;
            if (departureTick < 0) departureTick = now;
            day = today;
            tree = new BlockPos(x, y, z);
            confirmed = false;
            return true;
        }
        if ((TRIP + "depart").equals(text.getKey())) {
            boolean changed = forget();
            departureTick = now;
            day = Math.floorDiv(dayTime, 24000L);
            return changed;
        }
        if (GraduationAssistNotices.HOME.equals(text.getKey())) {
            return message.mode() == NpcDialoguePayload.Mode.NARRATION && message.npcId() == -1
                    && NO_ENTITY.equals(message.npcUuid()) && firstNotice(message.sessionId()) && forget();
        }
        return switch (text.getKey()) {
            case TRIP + "arrive", TRIP + "explain", TRIP + "ready_prompt", TRIP + "ready_remind",
                    TRIP + "aborted", TRIP + "blocked", TRIP + "field_blocked", TRIP + "no_site", TRIP + "exam_timeout",
                    TRIP + "returning", TRIP + "go_home", TRIP + "go_home_passed" -> forget();
            default -> false;
        };
    }

    private boolean firstNotice(UUID id) {
        if (!seen.add(id)) return false;
        if (seen.size() > 128) seen.removeFirst();
        return true;
    }

    private static @Nullable Integer integer(Object arg) {
        if (!(arg instanceof Byte || arg instanceof Short || arg instanceof Integer || arg instanceof Long)) return null;
        long value = ((Number)arg).longValue();
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (int)value : null;
    }

    private boolean inTime(long dayTime, long now) {
        return Math.floorDiv(dayTime, 24000L) == day && Math.floorMod(dayTime, 24000L) < 12000L
                && now >= departureTick && now - departureTick < 12000L;
    }

    boolean tick(long dayTime, long now) {
        return tree != null && !inTime(dayTime, now) && forget();
    }

    void observe(GraduationView view, long dayTime, long now) {
        if (tree == null) return;
        if (!waiting(view) || !inTime(dayTime, now)) forget();
        else confirmed = true;
    }

    private boolean waiting(GraduationView view) {
        return view.stage() == GraduationView.Stage.READY_TO_DEMO && !view.teacherReturning() && view.today() == day;
    }

    @Nullable BlockPos position(GraduationView view, long dayTime, long now) {
        return confirmed && waiting(view) && inTime(dayTime, now) ? tree : null;
    }

    private boolean forget() {
        boolean changed = tree != null;
        tree = null;
        confirmed = false;
        departureTick = -1;
        return changed;
    }

    void clear() {
        forget();
        seen.clear();
    }
}
