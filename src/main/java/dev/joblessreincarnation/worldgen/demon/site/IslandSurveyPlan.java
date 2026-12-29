package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;

final class IslandSurveyPlan {
    // Both lists use the same slot order: surface, coast, underground.
    private static final List<String> PRIMARY = List.of("bones", "wreck", "mine");
    private static final List<String> RESERVE = List.of("hunters", "salt_fall", "ruins");

    private IslandSurveyPlan() {}

    /**
     * Selects three sites from the server's fixed candidates. The caller resolves
     * generation and observation evidence separately before awarding completion.
     */
    static List<Site> choose(boolean structures, List<Site> fixed) {
        if (fixed == null || fixed.isEmpty()) return List.of();
        Site island = fixed.getFirst();
        if (island == null || island.layoutVersion() != DemonAtlas.VERSION
                || island.main() != (island.islandColumn() == 0 && island.islandRow() == 0)) return List.of();
        if (!structures && !island.main()) return List.of();

        var candidates = new HashMap<String, Site>();
        var origins = new HashSet<BlockPos>();
        for (Site site : fixed) {
            if (!belongsTo(site, island)) return List.of();
            String id = site.id();
            if (!PRIMARY.contains(id) && !RESERVE.contains(id)) continue;
            if (candidates.putIfAbsent(id, site) != null || !origins.add(site.origin())) return List.of();
        }

        if (!structures) {
            Site bones = candidates.get("bones");
            Site saltFall = candidates.get("salt_fall");
            Site ruins = candidates.get("ruins");
            if (bones == null || saltFall == null || ruins == null) return List.of();
            return List.of(bones, saltFall, ruins);
        }

        var slots = new Site[PRIMARY.size()];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = candidates.get(PRIMARY.get(i));
            if (slots[i] == null) slots[i] = candidates.remove(RESERVE.get(i));
        }
        // All same-category reserves have been assigned before any slot can borrow one.
        var unused = RESERVE.stream().map(candidates::get).filter(Objects::nonNull).iterator();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null) continue;
            if (!unused.hasNext()) return List.of();
            slots[i] = unused.next();
        }
        return List.of(slots);
    }

    private static boolean belongsTo(Site site, Site island) {
        return site != null && site.layoutVersion() == island.layoutVersion()
                && site.main() == island.main() && site.islandColumn() == island.islandColumn()
                && site.islandRow() == island.islandRow()
                && site.origin().getY() >= -64 && site.origin().getY() < 320;
    }
}
