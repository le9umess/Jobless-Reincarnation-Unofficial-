package dev.joblessreincarnation.roa;

import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.RoaProgress.Line;
import dev.joblessreincarnation.roa.RoaProgress.Ride;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaDirectionsGameTests {
    @GameTest(template = "empty", batch = "roaProgress")
    public static void repeatDirectionsOnlyBetweenAdmissionAndAppointment(GameTestHelper h) {
        var escort = new Ride(UUID.randomUUID(), Line.ESCORT);
        var ride = RoaProgress.EMPTY.depart().board(escort);
        var read = ride.readLetter(escort.id());
        var atGate = read.arrive(escort.id());
        var admitted = atGate.admit();
        var challenge = admitted.challenge();
        var shown = challenge.showMagic();
        var tutor = shown.appoint();
        for (var stage : List.of(RoaProgress.EMPTY, RoaProgress.EMPTY.visit(), ride, read, atGate, tutor, tutor.finish(1))) {
            h.assertFalse(RoaEstate.canAskDirections(stage), "Keep the usual interaction at " + stage.stage());
        }
        for (var stage : List.of(admitted, challenge, shown)) {
            var tag = RoaProgress.CODEC.encodeStart(NbtOps.INSTANCE, stage).getOrThrow();
            var restored = RoaProgress.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
            h.assertTrue(RoaEstate.canAskDirections(stage) && RoaEstate.canAskDirections(restored),
                    "The classroom remains discoverable after reload at " + stage.stage());
            var ticket = new Ride(UUID.randomUUID(), Line.TO_BUENA);
            var travelling = restored.board(ticket);
            h.assertFalse(RoaEstate.canAskDirections(travelling), "A live passenger cannot enter a second interaction");
            h.assertTrue(RoaEstate.canAskDirections(travelling.arrive(ticket.id())), "A public ride preserves admission");
            h.assertValueEqual(restored, stage, "Directions must not change the visitor's story");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaProgress")
    public static void realMansionSlotAndTranslatedClassroomCoordinates(GameTestHelper h) throws Exception {
        var roster = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa/v1/residents.json");
        int guards = 0;
        try (var reader = h.getLevel().getServer().getResourceManager().openAsReader(roster)) {
            for (var element : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("slots")) {
                var row = element.getAsJsonObject();
                if (!(row.get("tile").getAsString() + "/" + row.get("slot").getAsString()).equals(RoaEstate.GUARD_SLOT))
                    continue;
                h.assertTrue(row.get("slot").getAsString().equals("mansion_01")
                        && row.get("role").getAsString().equals("guard_traveler")
                        && row.get("variant").getAsString().equals("b"), "Only the mansion guard gives directions");
                guards++;
            }
        }
        h.assertValueEqual(guards, 1, "Exactly one guard slot matches the estate entrance");
        for (var origin : List.of(new BlockPos(177, 72, -651), new BlockPos(-500, 36, 200))) {
            var first = RoaEstate.roomDirections(origin);
            h.assertValueEqual(RoaEstate.roomDirections(origin), first, "Repeating the question keeps the same destination");
            h.assertTrue(first.getContents() instanceof TranslatableContents text
                    && text.getKey().equals("message.jobless_reincarnation.roa_tutor.room")
                    && java.util.Arrays.equals(text.getArgs(), new Object[] {
                            origin.getX() + 60, origin.getY() + 4, origin.getZ() + 56
                    }), "The meeting point follows this city's origin on all three axes");
        }
        h.succeed();
    }

    private RoaDirectionsGameTests() {}
}
