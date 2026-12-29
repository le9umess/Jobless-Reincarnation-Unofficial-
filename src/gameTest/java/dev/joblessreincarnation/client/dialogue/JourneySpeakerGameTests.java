package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModContent;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneySpeakerGameTests {
    private static final String GUIDE = "ruijerd_superdia", ERIS = "eris_boreas";

    @GameTest(template = "empty", batch = "journeyLines")
    public static void guideBelowPassCannotBorrowTheNearCompanionsFace(GameTestHelper h) {
        var level = h.getLevel();
        var man = ModContent.RUIJERD.get().create(level);
        var child = ModContent.ROA_ERIS.get().create(level);
        var traveller = dev.joblessreincarnation.roa.CampLessonProbe.companion(level,
                h.absolutePos(new net.minecraft.core.BlockPos(5, 4, 5)).getBottomCenter());
        try {
            for (String key: java.util.List.of("journey.party.invite","journey.party.manage")) {
                check(h, man, GUIDE, DialogueSpeaker.RUIJERD, true, key);
                check(h, traveller, ERIS, DialogueSpeaker.ERIS_12, true, key);
                check(h, man, ERIS, DialogueSpeaker.ERIS_12, false, key);
            }
            check(h, traveller, GUIDE, DialogueSpeaker.RUIJERD, false, "journey.pass.ruijerd_rikarisu");
            check(h, traveller, ERIS, DialogueSpeaker.ERIS_12, true, "journey.pass.eris_awestruck");
            check(h, child, ERIS, DialogueSpeaker.ERIS_12, false, "journey.pass.eris_hook");
            check(h, man, ERIS, DialogueSpeaker.ERIS_12, false, "journey.treant.after_player_first");
            check(h, man, GUIDE, DialogueSpeaker.RUIJERD, true, "journey.treant.after_eris_first");
            check(h, man, GUIDE, DialogueSpeaker.RUIJERD, true,
                    "journey.camp.ruijerd_spear_1", "journey.camp.ruijerd_spear_2");
            check(h, man, GUIDE, DialogueSpeaker.COMMON, false,
                    "journey.camp.ruijerd_spear_1", "journey.camp.eris_meat");
            check(h, traveller, ERIS, DialogueSpeaker.COMMON, false, "journey.pass.ruijerd_wait");
            check(h, man, GUIDE, DialogueSpeaker.COMMON, false, "journey.treant.choice.player_first");
            check(h, man, "rikarisu_guard_snake", DialogueSpeaker.COMMON, false, "rikarisu.gate.snake_halt");
            check(h, traveller, "rikarisu_guard_boar", DialogueSpeaker.COMMON, false, "rikarisu.gate.boar_warn");
        } finally {
            traveller.discard();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void journeyCompanionRelayShowsLivePartnerWithoutMovingAnchor(GameTestHelper h) {
        var level = h.getLevel();
        var at = new net.minecraft.world.level.ChunkPos(h.absolutePos(new net.minecraft.core.BlockPos(2, 2, 2)))
                .getMiddleBlockPosition(level.getMaxBuildHeight() - 24);
        var man = ModContent.RUIJERD.get().create(level);
        var extraMan = ModContent.RUIJERD.get().create(level);
        var estateEris = dev.joblessreincarnation.roa.CampLessonProbe.companion(level, at.west(2).getBottomCenter());
        var eris = dev.joblessreincarnation.roa.CampLessonProbe.traveller(level, at.east(3).getBottomCenter());
        dev.joblessreincarnation.roa.RoaActor extraEris = null;
        h.assertTrue(man != null && extraMan != null, "Missing guide actors");
        try {
            man.moveTo(at.getBottomCenter());
            h.assertTrue(level.addFreshEntity(man), "Guide anchor");

            var scoutEris = packet(man, ERIS, "journey.treant.eris_eager");
            var erisRole = DialogueSpeaker.resolve(man, scoutEris);
            h.assertTrue(erisRole == DialogueSpeaker.ERIS_12 && !erisRole.matches(man)
                            && erisRole.relaysFrom(man) && erisRole.portraitActor(man) == eris
                            && scoutEris.npcId() == man.getId() && scoutEris.npcUuid().equals(man.getUUID()),
                    "Scout turn relays to the live travelling Eris without replacing Ruijerd as anchor");

            var passGuide = packet(eris, GUIDE, "journey.pass.ruijerd_rikarisu");
            var guideRole = DialogueSpeaker.resolve(eris, passGuide);
            man.moveTo(at.below(20).getBottomCenter());
            eris.moveTo(at.getBottomCenter());
            h.assertTrue(guideRole == DialogueSpeaker.RUIJERD && !guideRole.matches(eris)
                            && guideRole.relaysFrom(eris) && guideRole.portraitActor(eris) == man
                            && passGuide.npcId() == eris.getId() && passGuide.npcUuid().equals(eris.getUUID()),
                    "Pass turn relays to Ruijerd waiting below cover within 24 blocks");

            man.moveTo(at.below(25).getBottomCenter());
            h.assertTrue(guideRole.portraitActor(eris) == null, "Beyond 24 blocks stays blank");

            man.moveTo(at.getBottomCenter());
            h.assertTrue(!DialogueSpeaker.ROKUS.relaysFrom(man) && DialogueSpeaker.ROKUS.portraitActor(man) == null
                            && !DialogueSpeaker.RUIJERD.relaysFrom(estateEris)
                            && DialogueSpeaker.RUIJERD.portraitActor(estateEris) == null,
                    "Villagers and non-travelling estate actors never relay");

            extraMan.moveTo(at.south(2).getBottomCenter());
            h.assertTrue(level.addFreshEntity(extraMan) && guideRole.portraitActor(eris) == null,
                    "Two nearby guides are ambiguous");
            extraMan.discard();

            extraEris = dev.joblessreincarnation.roa.CampLessonProbe.traveller(level, at.north(3).getBottomCenter());
            h.assertTrue(erisRole.portraitActor(man) == null, "Two nearby travelling Erises are ambiguous");
            extraEris.discard();

            eris.discard();
            h.assertTrue(erisRole.portraitActor(man) == null,
                    "Discarded companion never falls back to a non-travelling estate Eris");
        } finally {
            man.discard();
            extraMan.discard();
            estateEris.discard();
            eris.discard();
            if (extraEris != null) extraEris.discard();
        }
        h.succeed();
    }

    private static NpcDialoguePayload packet(LivingEntity anchor, String speaker, String... keys) {
        var pages = Arrays.stream(keys).<Component>map(k -> Component.translatable("dialogue.jobless_reincarnation." + k)).toList();
        return new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                anchor.getId(), anchor.getUUID(), Component.translatable("entity.jobless_reincarnation." + speaker),
                pages, List.of());
    }

    private static void check(GameTestHelper h, LivingEntity anchor, String speaker, DialogueSpeaker expected,
                              boolean portrait, String... keys) {
        var actual = DialogueSpeaker.resolve(anchor, packet(anchor, speaker, keys));
        h.assertTrue(actual == expected && actual.matches(anchor) == portrait, "Wrong model for " + keys[0]);
    }

    private JourneySpeakerGameTests() {}
}
