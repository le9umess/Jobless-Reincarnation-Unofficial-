package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OmenWarningGameTests {
    private static final String EYE = "message.jobless_reincarnation.roa_omen.ghislaine_eye";
    private static final String WARN = "dialogue.jobless_reincarnation.roa_omen.ghislaine_warn";
    private static final String SHOCK = "dialogue.jobless_reincarnation.roa_omen.eris_shock";
    private static final String SKY = "message.jobless_reincarnation.roa_omen.sky_changed";

    @GameTest(template = "empty")
    public static void quickLookUpKeepsTheWarningBehindBothQueuedAndVisibleShock(GameTestHelper h) {
        var warning = line(Mode.TALK, 2, EYE, WARN);
        var sky = line(Mode.NARRATION, -1, SKY);
        var shock = line(Mode.NARRATION, 1, SHOCK);
        // S07 quick: sky strip started at 3233. Shock received at 3228, warning at 3352.
        // Model the remaining visible ticks without the old modal pause.
        int skyEnds = 3233 + 126;
        for (int tick = 3352; tick < skyEnds + 84; tick++) {
            boolean queued = tick < skyEnds;
            h.assertTrue(NarrationRules.defersWarning(warning, queued ? sky : shock,
                    queued ? Stream.of(shock) : Stream.empty()), "Do not cover Eris at " + tick);
        }
        h.assertFalse(NarrationRules.defersWarning(warning, null, Stream.empty()), "Release after the last page");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void slowLookUpAndOtherConversationsKeepTheirTiming(GameTestHelper h) {
        var warning = line(Mode.TALK, 2, EYE, WARN);
        var shock = line(Mode.NARRATION, 1, SHOCK);
        var sky = line(Mode.NARRATION, -1, SKY);
        // S07 readFirst: Eris finished at 2800, before the warning at 2813.
        h.assertFalse(NarrationRules.defersWarning(warning, null, Stream.empty()), "No fixed delay for slow readers");
        h.assertFalse(NarrationRules.defersWarning(warning, sky, Stream.of(sky)), "Unrelated narration is not a gate");
        h.assertFalse(NarrationRules.defersWarning(line(Mode.TALK, 2, EYE), shock, Stream.of(shock)),
                "Never hold an unrelated conversation");
        h.assertFalse(NarrationRules.defersWarning(warning, line(Mode.NARRATION, -1, SHOCK), Stream.empty()),
                "Require actual NPC speech");
        h.assertFalse(NarrationRules.defersWarning(line(Mode.CLOSE, 2), shock, Stream.empty()), "Never hold CLOSE");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void returnHomeAndQueueLossNeverLeaveAWaitBehind(GameTestHelper h) {
        var warning = line(Mode.TALK, 2, EYE, WARN);
        var shock = line(Mode.NARRATION, 1, SHOCK);
        h.assertTrue(NarrationRules.nearby(63 * 63) && NarrationRules.nearby(64 * 64), "Include the boundary");
        h.assertFalse(NarrationRules.nearby(Math.nextUp(4096.0)), "Beyond the boundary");
        for (double gap : List.of(66.6601, 71.9088)) {
            h.assertFalse(NarrationRules.nearby(gap * gap), "S07 return home invalidates a nearby source");
        }
        h.assertTrue(NarrationRules.defersWarning(warning, null, Stream.of(shock)), "Queued before activation");
        h.assertFalse(NarrationRules.defersWarning(warning, null, Stream.empty()), "Cleared or other viewer's queue");
        h.assertTrue(NarrationRules.defersWarning(warning, shock, Stream.empty()), "Still on the first viewer's HUD");
        h.succeed();
    }

    private static NpcDialoguePayload line(Mode mode, int actor, String... keys) {
        List<Component> pages = Stream.of(keys).<Component>map(Component::translatable).toList();
        return new NpcDialoguePayload(mode, UUID.randomUUID(), 1, Level.OVERWORLD.location(), actor,
                UUID.randomUUID(), Component.literal("NPC"), pages, List.of());
    }
}
