package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure decisions only. Never load client render classes on a dedicated server. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PracticeSwordHandsGameTests {
    private static final PracticeSwordHands.Owners VANILLA = main -> "minecraft";

    @GameTest(template = "empty")
    public static void practiceSwordRequiresBothOwnersAndThePlayersSetting(GameTestHelper h) {
        checkOwners();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void practiceSwordReequipAndLogoutInvalidateTheDecision(GameTestHelper h) {
        checkTransitions();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void practiceSwordDoesNotEchoAnimatedOrPredictedAttacks(GameTestHelper h) {
        checkSwings();
        h.succeed();
    }

    private static void require(boolean rule, String message) {
        if (!rule) throw new AssertionError(message);
    }

    private static void tick(PracticeSwordHands hands, PracticeSwordHands.Owners owners) {
        hands.update("self", 0, "practice", "empty", "right", true, true, true, true, owners);
    }

    static void checkOwners() {
        var hands = new PracticeSwordHands();
        for (int bits = 0; bits < 16; bits++) {
            hands.clear();
            for (int i = 0; i < 5; i++) {
                hands.update("self", 0, "main", "off", "left", (bits & 1) != 0, (bits & 2) != 0,
                        (bits & 4) != 0, (bits & 8) != 0, VANILLA);
            }
            require(hands.animated() == (bits == 15), "Item, empty second hand, view and setting: " + bits);
        }
        for (String primary : List.of("minecraft", "punchy", "unknown")) {
            for (String secondary : List.of("minecraft", "punchy", "unknown")) {
                var calls = new StringBuilder();
                PracticeSwordHands.Owners owners = main -> {
                    require(!hands.animated(), "Ownership lookup must see the conservative decision");
                    calls.append(main ? 'M' : 'O');
                    return main ? primary : secondary;
                };
                hands.clear();
                for (int i = 0; i < 4; i++) tick(hands, owners);
                boolean expected = primary.equals("minecraft") && secondary.equals("minecraft");
                for (int i = 0; i < 6; i++) require(hands.animated() == expected, "Both hand owners matter");
                require(calls.toString().equals("MO"), "Read both owners once, never from a compatibility read");
            }
        }
        for (var failure : List.<PracticeSwordHands.Owners>of(
                main -> null,
                main -> { throw new NoSuchMethodException(); },
                main -> { throw new NoClassDefFoundError(); },
                main -> { if (main) return "minecraft"; throw new IllegalStateException(); })) {
            tick(hands, VANILLA);
            require(hands.animated(), "Retry the next tick");
            tick(hands, failure);
            require(!hands.animated(), "Keep original hand control on owner failure");
        }
        tick(hands, null);
        require(!hands.animated(), "Missing API");
    }

    @GameTest(template = "empty")
    public static void practiceArmTracksTheCurrentVanillaHandWithoutTakingOverTheOtherHand(GameTestHelper h) {
        var hands = new PracticeSwordHands();
        var calls = new StringBuilder();
        PracticeSwordHands.Owners mainOnly = main -> {
            calls.append(main ? 'M' : 'O');
            return main ? "minecraft" : "punchy";
        };
        hands.update("self", 0, "practice", "shield", "left", true, false, true, false, mainOnly);
        for (int i = 0; i < 6; i++)
            require(hands.vanillaArm("self", 0, "practice", "shield", "left"), "Arm can rise with the sword");
        require(calls.toString().equals("M") && !hands.animated(), "Tick samples only the hand being drawn");
        require(!hands.vanillaArm("self", 1, "practice", "shield", "left")
                && !hands.vanillaArm("self", 0, "practice", "shield", "right")
                && !hands.vanillaArm("self", 0, "practice", "air", "left")
                && !hands.vanillaArm("other", 0, "practice", "shield", "left"),
                "No stale arm after a slot, side, shield or camera change");
        for (String owner : List.of("punchy", "off", "unknown")) {
            hands.update("self", 0, "practice", "shield", "left", true, false, true, false, main -> owner);
            require(!hands.vanillaArm("self", 0, "practice", "shield", "left"), "Respect " + owner);
        }
        hands.update("self", 0, "practice", "shield", "left", true, false, true, false, mainOnly);
        hands.update("self", 0, "practice", "shield", "left", true, false, true, false,
                main -> { throw new IllegalStateException("no owner"); });
        require(!hands.vanillaArm("self", 0, "practice", "shield", "left"), "Owner failure clears previous tick");
        for (int i = 0; i < 5; i++) tick(hands, VANILLA);
        require(hands.animated() && !hands.vanillaArm("self", 0, "practice", "empty", "right"),
                "An animated model already supplies the arm");
        hands.update("self", 0, "practice", "empty", "right", true, true, true, false, VANILLA);
        require(!hands.animated() && hands.vanillaArm("self", 0, "practice", "empty", "right"),
                "Vanilla skin selected on reload");
        hands.update("self", 0, "practice", "empty", "right", true, true, false, false, VANILLA);
        require(!hands.vanillaArm("self", 0, "practice", "empty", "right"), "No third-person arm");
        hands.clear();
        require(!hands.vanillaArm("self", 0, "practice", "empty", "right"), "Logout clears arm");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void practiceSwordKeepsItsRendererWithVanillaFirstPerson(GameTestHelper h) throws java.io.IOException {
        try (var data = PracticeSwordHandsGameTests.class.getResourceAsStream(
                "/assets/jobless_reincarnation/item_skins/practice_wooden_sword.json")) {
            require(data != null, "Practice sword skin is missing");
            var skin = com.google.gson.JsonParser.parseString(new String(data.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            require("jobless_reincarnation:practice_wooden_sword".equals(skin.get("renderer").getAsString()),
                    "Keep the third-person renderer");
            var first = skin.getAsJsonPrimitive("force_vanilla_first_person");
            require(first != null && first.isBoolean() && first.getAsBoolean(), "Do not lose the sword behind the camera");
        }
        h.succeed();
    }

    static void checkTransitions() {
        var hands = new PracticeSwordHands();
        for (int i = 0; i < 3; i++) {
            tick(hands, VANILLA);
            require(!hands.animated(), "Old item is lowering");
        }
        tick(hands, VANILLA);
        require(hands.animated() && hands.matches("self", 0, "practice", "empty", "right"), "Stable main hand");
        require(!hands.matches("self", 1, "practice", "empty", "right")
                && !hands.matches("self", 0, "iron", "empty", "right")
                && !hands.matches("self", 0, "practice", "shield", "right")
                && !hands.matches("self", 0, "practice", "practice", "right")
                && !hands.matches("self", 0, "practice", "empty", "left")
                && !hands.matches("other", 0, "practice", "empty", "right"), "Same-frame changes invalidate the sample");
        for (var other : List.of("shield", "practice", "iron", "staff")) {
            for (int i = 0; i < 5; i++)
                hands.update("self", 0, "practice", other, "right", true, false, true, true, VANILLA);
            require(!hands.animated(), "Keep the occupied offhand: " + other);
        }
        for (var item : List.of("iron", "staff", "aqua", "tome", "reader", "empty")) {
            for (int i = 0; i < 5; i++)
                hands.update("self", 1, item, "empty", "right", false, true, true, true, VANILLA);
            require(!hands.animated(), "Unrelated item: " + item);
        }
        for (int i = 0; i < 4; i++) tick(hands, VANILLA);
        hands.update(null, 0, null, null, null, false, true, false, false, null);
        require(!hands.animated(), "Missing player cannot retain a handover");
        for (int i = 0; i < 4; i++) tick(hands, VANILLA);
        hands.clear();
        require(!hands.animated() && !hands.matches("self", 0, "practice", "empty", "right"), "Logout drops references");
        tick(hands, VANILLA);
        require(!hands.animated(), "No stale ownership on reconnect");
    }

    static void checkSwings() {
        var hands = new PracticeSwordHands();
        tick(hands, VANILLA);
        require(hands.swing(100, true, true, false, null), "Fallback predicts the press");
        require(!hands.swing(101, true, false, false, "a"), "No echo on first clip");
        require(!hands.swing(109, false, false, false, "a"), "No repeated clip");
        require(hands.swing(110, false, false, false, "b"), "One fallback swing for the next clip");
        require(!hands.swing(111, false, false, true, "c"), "Do not swing while using an item");
        for (int i = 0; i < 4; i++) tick(hands, VANILLA);
        for (int i = 0; i < 3; i++)
            require(!hands.swing(120 + 10 * i, true, true, false, new Object()), "No vanilla swing during animated combo");
        tick(hands, main -> main ? "minecraft" : "punchy");
        require(!hands.swing(141, true, true, false, "held"), "No replay on return to fallback");
        require(!hands.swing(142, true, true, false, "held"), "Held key is not a fresh press");
        hands.swing(143, false, true, false, null);
        require(hands.swing(144, true, true, false, null), "Fresh press after handover");
        hands.update("self", 1, "iron", "empty", "right", false, true, true, true, VANILLA);
        require(hands.swing(145, false, false, false, "new"), "New slot must not inherit prediction suppression");
        hands.clear();
        require(hands.swing(1, true, true, false, null), "New session must not inherit a held key");
    }
}
