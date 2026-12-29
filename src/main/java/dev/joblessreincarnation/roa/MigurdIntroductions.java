package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/** Evidence for one visitor's answers. The scene owns admission and rechecks the selected answer. */
public final class MigurdIntroductions {
    private MigurdIntroductions() {}

    public static List<Introduction> available(ServerPlayer p) {
        return available(p, GraduationExamData.existing(p.serverLevel()));
    }

    public static boolean allowed(ServerPlayer p, @Nullable Introduction answer) {
        return answer != null && answer != Introduction.NONE && available(p).contains(answer);
    }

    static List<Introduction> available(ServerPlayer p, @Nullable GraduationExamData calendar) {
        var who = p.getUUID();
        boolean recorded = calendar != null && calendar.readable();
        boolean graduated = recorded && calendar.passed(who);
        // The old item has no owner component. A traded charm alone proves nothing.
        if (graduated && carryingAmulet(p))
            return List.of(Introduction.AMULET, Introduction.TEACHER, Introduction.GUARANTOR);
        // Stage one is written after the ice demonstration, never just for reading a tome.
        if (graduated || (recorded && calendar.demonstrationSeen(who)) || IcicleLesson.progress(p).stage() >= 1)
            return List.of(Introduction.TEACHER, Introduction.GUARANTOR);
        return List.of(Introduction.GUARANTOR);
    }

    private static boolean carryingAmulet(ServerPlayer p) {
        var item = ModContent.MIGURD_AMULET.get();
        return p.getOffhandItem().is(item) || p.getInventory().items.stream().anyMatch(stack -> stack.is(item));
    }
}
