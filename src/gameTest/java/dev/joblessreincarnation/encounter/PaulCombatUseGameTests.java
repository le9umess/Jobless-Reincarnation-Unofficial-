package dev.joblessreincarnation.encounter;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the actual client-side policy with synced entity fields, without loading a client or changing global hooks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PaulCombatUseGameTests {
    @GameTest(template = "empty")
    public static void syncedDuelOwnerAloneCannotUseCombatItemsDuringDialogue(GameTestHelper h) {
        var level = h.getLevel();
        var paul = ModContent.PAUL_GREYRAT.get().create(level);
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "PaulOwner"));
        var peer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "PaulPeer"));
        h.assertTrue(paul != null, "Paul must exist");
        paul.setDuelUser(owner.getUUID(), false);
        h.assertFalse(PaulDuel.clientCanFight(owner, paul, p -> false),
                "Ownership on approach, intro and intermission is not yet combat permission");
        h.assertTrue(PaulDuel.clientCanFight(owner, paul, p -> p == owner),
                "An active sword round allows the participant to guard");
        h.assertFalse(PaulDuel.clientCanFight(peer, paul, p -> true),
                "Another player's live bar cannot bypass Paul's dialogue");
        paul.setDuelUser(owner.getUUID(), true);
        h.assertTrue(PaulDuel.clientCanFight(owner, paul, p -> false),
                "An active unscored farewell is playable without any score bar");
        h.assertFalse(PaulDuel.clientCanFight(peer, paul, p -> true), "Magic permission belongs to the owner only");
        paul.setDuelUser(null, false);
        h.assertFalse(PaulDuel.clientCanFight(owner, paul, p -> true), "A stale active bar cannot extend a finished duel");
        h.succeed();
    }

    private PaulCombatUseGameTests() {}
}
