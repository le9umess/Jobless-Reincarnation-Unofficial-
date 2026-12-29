package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.VoyageVote.Route;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VoyageVoteGameTests {
    @GameTest(template = "empty")
    public static void voyageRouteRejectsLegacyInvalidAndEarlyWorldsBeforeStartingAnything(GameTestHelper h) {
        for (boolean force : new boolean[]{false, true}) {
            for (boolean solo : new boolean[]{false, true}) {
                h.assertValueEqual(VoyageVote.route(Phase.LEGACY, false, false, false, false, force, solo),
                        Route.LEGACY, "Legacy precedes history and eligibility checks");
                h.assertValueEqual(VoyageVote.route(Phase.INVALID, true, true, true, true, force, solo),
                        Route.INVALID, "A qualified initiator cannot bypass invalid world data");
                for (var phase : new Phase[]{Phase.SEALED, Phase.OPEN}) {
                    h.assertValueEqual(VoyageVote.route(phase, false, false, false, false, force, solo),
                            Route.INVALID, "Invalid history takes precedence over a missing era");
                    h.assertValueEqual(VoyageVote.route(phase, false, true, true, true, force, solo),
                            Route.UNREADY, "Neither opening nor travel runs before the world era");
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void openVoyageRoutesToTravelWithoutRequiringAnOmenOrStartingAnotherChapter(GameTestHelper h) {
        for (boolean witnessed : new boolean[]{false, true}) {
            for (boolean authority : new boolean[]{false, true}) {
                for (boolean solo : new boolean[]{false, true}) {
                    h.assertValueEqual(VoyageVote.route(Phase.OPEN, true, true, witnessed, authority, false, solo),
                            Route.JOURNEY, "An open world permits revisits and late arrivals without a witnessed omen");
                    h.assertValueEqual(VoyageVote.route(Phase.OPEN, true, true, witnessed, authority, true, solo),
                            Route.ALREADY, "The force route cannot start a second chapter in an open world");
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void sealedVoyageUsesOnlyTheInitiatorsWitnessAndAuthorityForItsEntryRoute(GameTestHelper h) {
        for (boolean authority : new boolean[]{false, true}) {
            for (boolean force : new boolean[]{false, true}) {
                for (boolean solo : new boolean[]{false, true}) {
                    h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, false, authority, force, solo),
                            Route.UNREADY, "Even a force-capable initiator must have a real personal omen");
                }
            }
        }
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, false, true, false),
                Route.DENIED, "Witnessing the omen is not force authority");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, false, true, true),
                Route.DENIED, "The solo branch cannot bypass a denied force request");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, false, false, true),
                Route.INTRO, "Private single-player still uses its own confirmation");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, true, true, true),
                Route.INTRO, "Even an authorized single-player force request uses the intro");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, true, false, false),
                Route.BALLOT, "An operator who chooses a normal vote does not force");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, false, false, false),
                Route.BALLOT, "A real witness may open the ordinary vote without operator rights");
        h.assertValueEqual(VoyageVote.route(Phase.SEALED, true, true, true, true, true, false),
                Route.FORCE, "Only a qualified initiator with authority gets the force proposal");
        h.succeed();
    }

    private VoyageVoteGameTests() {}
}
