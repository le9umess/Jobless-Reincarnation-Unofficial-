package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandSurveyPlanGameTests {
    private static final List<String> TYPES = List.of("bones", "wreck", "mine", "hunters", "salt_fall", "ruins");

    @GameTest(template = "empty")
    public static void surveyPlanChecksEverySubsetAndInputOrder(GameTestHelper h) {
        h.assertValueEqual(verifyAllOrders(), 7828, "All orders for both island types and structure modes");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyPlanRejectsAmbiguousOrForeignSites(GameTestHelper h) {
        verifyInvalidCandidates();
        h.succeed();
    }

    static int verifyAllOrders() {
        int checked = 0;
        for (boolean main : List.of(true, false)) {
            var all = sites(main);
            var fixedWithoutStructures = List.of(all.get(0), all.get(4), all.get(5));
            for (int mask = 0; mask < (1 << all.size()); mask++) {
                var subset = new ArrayList<Site>();
                for (int i = 0; i < all.size(); i++) {
                    if ((mask & (1 << i)) != 0) subset.add(all.get(i));
                }
                var expectedOn = bestAssignment(subset);
                var expectedOff = main && subset.containsAll(fixedWithoutStructures)
                        ? fixedWithoutStructures : List.<Site>of();
                checked += checkOrders(subset, 0, expectedOn, expectedOff);
            }
        }
        return checked;
    }

    private static int checkOrders(List<Site> sites, int start, List<Site> expectedOn, List<Site> expectedOff) {
        if (start == sites.size()) {
            var inputs = List.copyOf(sites);
            expect(true, inputs, expectedOn, "generated structures");
            expect(false, inputs, expectedOff, "structures disabled");
            return 2;
        }
        int checked = 0;
        for (int i = start; i < sites.size(); i++) {
            Collections.swap(sites, start, i);
            checked += checkOrders(sites, start + 1, expectedOn, expectedOff);
            Collections.swap(sites, start, i);
        }
        return checked;
    }

    // Rank all distinct triples to check the selector independently of its two passes.
    private static List<Site> bestAssignment(List<Site> candidates) {
        List<Site> best = List.of();
        int bestRank = Integer.MIN_VALUE;
        for (Site surface : candidates) {
            for (Site coast : candidates) {
                for (Site underground : candidates) {
                    if (surface.equals(coast) || coast.equals(underground) || underground.equals(surface)) continue;
                    var triple = List.of(surface, coast, underground);
                    int rank = rank(triple);
                    if (rank > bestRank) {
                        bestRank = rank;
                        best = triple;
                    }
                }
            }
        }
        return best;
    }

    private static int rank(List<Site> triple) {
        int primary = 0;
        int sameCategory = 0;
        int slotOrder = 0;
        int orderRange = 1;
        for (int i = 0; i < triple.size(); i++) {
            int kind = TYPES.indexOf(triple.get(i).id());
            if (kind < triple.size() && kind != i) return Integer.MIN_VALUE;
            if (kind == i) primary++;
            if (kind == i + triple.size()) sameCategory++;
            slotOrder = slotOrder * TYPES.size() + kind;
            orderRange *= TYPES.size();
        }
        // One primary outranks any reserve assignment. Compare leftover types in slot order.
        return (primary * (triple.size() + 1) + sameCategory) * orderRange - slotOrder;
    }

    static int verifyInvalidCandidates() {
        var main = sites(true);
        var wild = sites(false);
        var bones = main.get(0);
        int version = DemonAtlas.VERSION;
        var den = new Site(version, true, 0, 0, "den", bones.origin().north());
        var extra = new Site(version, true, 0, 0, "future_scene", bones.origin().south());
        var cases = List.of(
                new Invalid("empty", List.of()),
                new Invalid("missing list", null),
                new Invalid("null element", append(main, null)),
                new Invalid("exact duplicate", append(main, bones)),
                new Invalid("ambiguous reserve", append(main, new Site(version, true, 0, 0,
                        "hunters", bones.origin().west()))),
                new Invalid("same origin claimed by different kinds", append(main.subList(1, main.size()),
                        new Site(version, true, 0, 0, "bones", main.get(1).origin()))),
                new Invalid("main and wild islands mixed", append(main, wild.get(0))),
                new Invalid("same column but different island row", append(wild, new Site(version, false,
                        wild.getFirst().islandColumn(), wild.getFirst().islandRow() + 1, "extra", extra.origin()))),
                new Invalid("foreign layout on an extra", append(main, new Site(version + 1, true, 0, 0,
                        extra.id(), extra.origin()))),
                new Invalid("uniform unsupported layout", main.stream().map(site ->
                        new Site(version + 1, site.main(), site.islandColumn(), site.islandRow(), site.id(), site.origin()))
                        .toList()),
                new Invalid("main flag with a wild island cell", main.stream().map(site ->
                        new Site(version, true, -1, 0, site.id(), site.origin())).toList()),
                new Invalid("wild flag with the main island cell", main.stream().map(site ->
                        new Site(version, false, 0, 0, site.id(), site.origin())).toList()),
                new Invalid("site outside the Overworld build height", append(main.subList(1, main.size()),
                        new Site(version, true, 0, 0, "bones", new BlockPos(8000, 320, -3100))))
        );
        for (boolean structures : List.of(true, false)) {
            for (Invalid input : cases) expect(structures, input.sites(), List.of(), input.reason());
            expect(structures, List.of(bones, main.get(4), den, extra), List.of(), "extras cannot fill a slot");
        }

        var withExtras = append(append(main, den), extra);
        expect(true, withExtras, main.subList(0, 3), "extras leave the three primaries intact");
        expect(false, withExtras, List.of(bones, main.get(4), main.get(5)), "extras leave the fixed main island trio intact");
        return 2 * cases.size() + 4;
    }

    private record Invalid(String reason, List<Site> sites) {}

    private static List<Site> sites(boolean main) {
        var sites = new ArrayList<Site>();
        for (int i = 0; i < TYPES.size(); i++) {
            BlockPos origin = main ? new BlockPos(8000 + 17 * i, 80, -3100)
                    : new BlockPos(-11000 + 17 * i, 85, 22000);
            sites.add(new Site(DemonAtlas.VERSION, main, main ? 0 : -1, main ? 0 : 2, TYPES.get(i), origin));
        }
        return List.copyOf(sites);
    }

    private static List<Site> append(List<Site> sites, Site extra) {
        var copy = new ArrayList<>(sites);
        copy.add(extra);
        return copy;
    }

    private static void expect(boolean structures, List<Site> sites, List<Site> expected, String reason) {
        var result = IslandSurveyPlan.choose(structures, sites);
        if (!result.equals(expected)) {
            throw new AssertionError(reason + " input " + sites + " expected " + expected + " got " + result);
        }
    }
}
