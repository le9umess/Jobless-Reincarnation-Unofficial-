package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FarewellCurtainGameTests {
    private static NpcDialoguePayload cue(Mode mode, int id, Component line) {
        return new NpcDialoguePayload(mode, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                id, UUID.randomUUID(), Component.empty(), List.of(line), List.of());
    }

    @GameTest(template = "empty")
    public static void blackoutUsesOnlyThePrivateKnockoutCue(GameTestHelper h) {
        var key = PaulFarewell.KNOCKOUT_KEY;
        h.assertTrue(FarewellCurtain.knockout(cue(Mode.NARRATION, 1, Component.translatable(key))), "Knockout");
        h.assertFalse(FarewellCurtain.knockout(cue(Mode.TALK, 1, Component.translatable(key))), "Ordinary dialogue");
        h.assertFalse(FarewellCurtain.knockout(cue(Mode.NARRATION, -1, Component.translatable(key))), "No actor");
        h.assertFalse(FarewellCurtain.knockout(cue(Mode.NARRATION, 1, Component.literal(key))), "Untrusted literal");
        h.assertFalse(FarewellCurtain.knockout(cue(Mode.NARRATION, 1,
                Component.translatable("roa.jobless_reincarnation.farewell.surprise"))), "The first attack is audible");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oneOwnersBlackoutCoversBlindnessAndCannotFollowAReconnect(GameTestHelper h) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var replacement = h.makeMockPlayer(GameType.SURVIVAL);
        var curtain = new FarewellCurtain();
        var music = new MusicSchedule();
        for (int i = 0; i < 40; i++) music.step(MusicRegion.BUENA, false);
        h.assertValueEqual(music.step(MusicRegion.BUENA, false, true, SceneMusic.NORMAL).cue(),
                MusicSchedule.Cue.BATTLE, "Surprise attack");
        curtain.start(player, 70);
        for (int i = 0; i < 43; i++) {
            h.assertTrue(curtain.active(player, 70 + i), "Blindness " + i);
            var plan = music.step(MusicRegion.BUENA, false, i < 2, SceneMusic.BLACKOUT);
            h.assertTrue(plan.cue() == MusicSchedule.Cue.SILENCE && plan.fadeTicks() == 8 && !plan.prepareBattle(),
                    "The knockout overrides even a late battle flag");
        }
        h.assertFalse(curtain.active(player, 113), "Bounded by the actual blindness duration");
        // 8 ticks of fade plus 120 quiet ticks, counting the silence under the blackout only once.
        for (int i = 43; i < 128; i++) {
            h.assertValueEqual(music.step(MusicRegion.BUENA, false, false, SceneMusic.NORMAL).cue(),
                    MusicSchedule.Cue.REST, "After the knockout at " + i);
        }
        h.assertValueEqual(music.step(MusicRegion.BUENA, false, false, SceneMusic.NORMAL).cue(),
                MusicSchedule.Cue.BUENA, "Back to ordinary selection");
        curtain.start(player, 140);
        h.assertFalse(curtain.active(replacement, 141) || curtain.active(player, 142), "A clone retires the owner");
        curtain.start(player, 140);
        h.assertFalse(curtain.active(player, 139), "No stale clock after a world replacement");
        curtain.start(player, 140);
        curtain.clear();
        h.assertFalse(curtain.active(player, 141), "Immediate disconnect cleanup");
        h.succeed();
    }

    private FarewellCurtainGameTests() {}
}
