package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/** One traveller's transient roadside exchanges. No stage, shared counter or saved progress. */
final class RoadTalk {
    enum Leg {
        VILLAGE("camp_ruijerd.road_talk"),
        SCOUT("journey.road.scout"),
        CAMP("journey.road.camp"),
        PASS("journey.road.pass"),
        IN_VILLAGE("migurd.companion");

        final String prefix;

        Leg(String key) {
            prefix = "dialogue.jobless_reincarnation." + key + ".";
        }
    }

    private static final String CONTINUE = "dialogue.jobless_reincarnation.journey.road.choice.continue";
    private static final String STAY = "dialogue.jobless_reincarnation.journey.party.choice.stay";
    private final boolean[] erisSecond = new boolean[Leg.values().length];
    private final boolean[] guideSecond = new boolean[Leg.values().length];

    boolean open(ServerPlayer player, Mob speaker, Leg leg, BooleanSupplier valid) {
        boolean eris = speaker instanceof RoaActor actor && actor.isEris();
        if (!eris && !(speaker instanceof RuijerdActor)) return false;
        String who = eris ? "eris" : "ruijerd";
        String name = leg == Leg.VILLAGE ? "speaker.jobless_reincarnation.camp_ruijerd." + who
                : "entity.jobless_reincarnation." + (eris ? "eris_boreas" : "ruijerd_superdia");
        var second = eris ? erisSecond : guideSecond;
        int index = leg.ordinal();
        String key = leg.prefix + who + (second[index] ? ".2" : ".1");
        if (!NpcDialogues.namedScene(player, speaker, Component.translatable(name), valid,
                List.of(Component.translatable(key)),
                new NpcDialogues.Option(Component.translatable(leg == Leg.IN_VILLAGE ? STAY : CONTINUE), () -> {}))) return false;
        second[index] = !second[index];
        return true;
    }
}
