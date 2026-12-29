package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandSurveyBook.Award;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

final class SurveyRewards {
    private static final String PREFIX = "message.jobless_reincarnation.island_discovery.";
    enum Delivery { GIVEN, FULL, UNAVAILABLE, NONE }

    private SurveyRewards() {}

    private static void notice(ServerPlayer player, String key, boolean overlay) {
        player.displayClientMessage(Component.translatable(PREFIX + key), overlay);
    }

    /** Only invoked after the current, loaded site was identified and actually examined. */
    static void afterSurvey(ServerPlayer player, UUID world, IslandDiscoveryData data, Site point) {
        var owner = player.getUUID();
        if (!data.observed(world, owner, point)) return;
        var level = player.serverLevel();
        if (!(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return;
        var state = level.getChunkSource().randomState();
        var surface = fixed.islands(state);
        var atlas = DemonWorlds.active(state);
        if (surface == null || atlas == null || surface.atlas() != atlas || atlas.seed() != level.getSeed()) return;
        var island = point.main() ? atlas.main() : atlas.wild(point.islandColumn(), point.islandRow()).orElse(null);
        if (island == null) return;
        var fixedSites = surface.chartPlan(world, island).sites();
        if (!fixedSites.contains(point)) return;
        data.chart().inspected(world,owner,island);
        var prior = data.rewards().forIsland(world, owner, island);
        int previousMark = data.selected(world, owner);
        if (prior == null) {
            var core = IslandSurveyPlan.choose(surface.structuresEnabled(), fixedSites);
            if (!data.recordSurvey(world, owner, island, core)) return;
        } else {
            data.rewards().revisit(world, owner, island);
        }
        var award = data.rewards().forIsland(world, owner, island);
        if (award == null) return;
        boolean selected = previousMark != award.mark();
        if (SurveyClaims.read(player).status(award) != SurveyClaims.Status.PAID)
            issue(player, world, data, award, prior == null);
        else if (selected) notice(player, "selected", true);
        if (prior == null || selected) RuinWorkbench.syncBook(player);
        if (prior == null && IslandChart.completion(player,world,data,surface,island))
            notice(player,"next_island",false);
    }

    static boolean atHearth(ServerPlayer player, UUID world, IslandDiscoveryData data) {
        var earliest = data.rewards().oldest(world, player.getUUID(), SurveyClaims.read(player));
        if (earliest == null) return false;
        issue(player, world, data, earliest, false);
        return true;
    }

    static boolean wall(ServerPlayer player, UUID world, IslandDiscoveryData data, int mark) {
        var atlas = DemonWorlds.active(player.serverLevel().getChunkSource().randomState());
        if (!data.rewards().select(world, player.getUUID(), mark, a -> IslandSurveyBook.matchesAtlas(atlas, a))) return false;
        RuinWorkbench.syncBook(player);
        notice(player, "selected", true);
        return true;
    }

    private static void issue(ServerPlayer player, UUID world, IslandDiscoveryData data, Award award, boolean fresh) {
        var claims = SurveyClaims.read(player);
        boolean bonus = claims.firstGift(award);
        var result = deliver(player, world, data, award);
        switch (result) {
            case GIVEN -> {
                if (fresh) notice(player, bonus ? "first_completed" : "completed", false);
                else notice(player, "claimed", true);
            }
            case FULL -> {
                notice(player, "pending_short", true);
                if (claims.status(award) != SurveyClaims.Status.NOTIFIED) notice(player, "pending", false);
            }
            case UNAVAILABLE -> notice(player, "unavailable", true);
            case NONE -> {}
        }
    }

    /** Stage all items against copies. Creative Inventory.add can report success after discarding. */
    static Delivery deliver(ServerPlayer player, UUID world, IslandDiscoveryData data, @Nullable Award award) {
        if (award == null) return Delivery.NONE;
        var level = player.serverLevel();
        var owner = player.getUUID();
        if (!level.getServer().isSameThread() || !player.isAlive() || player.isRemoved()
                || player.isFakePlayer() || player.isSpectator() || player.connection == null
                || player.connection.player != player || !player.connection.isAcceptingMessages() || player.hasDisconnected()
                || level.getServer().getPlayerList().getPlayer(owner) != player || level.getEntity(owner) != player
                || player.containerMenu != player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()
                || !CoastMark.valid(award.mark()) || DemonWorlds.identity(level).filter(world::equals).isEmpty())
            return Delivery.UNAVAILABLE;
        // A stale claim can look like a legitimate full-pack retry after its first payment filled the last slots.
        if (!data.rewards().current(world, owner, award)
                || !IslandSurveyBook.matchesAtlas(DemonWorlds.active(level.getChunkSource().randomState()), award))
            return Delivery.UNAVAILABLE;
        var claims = SurveyClaims.read(player);
        var status = claims.status(award);
        if (status == SurveyClaims.Status.PAID || status == SurveyClaims.Status.INVALID) return Delivery.UNAVAILABLE;
        var inventory = player.getInventory();
        var stage = new SimpleContainer(inventory.items.stream().map(ItemStack::copy).toArray(ItemStack[]::new));
        boolean fits = stage.addItem(Keepsakes.relief(award.mark())).isEmpty()
                && (!claims.firstGift(award) || stage.addItem(Keepsakes.lamp(award.mark())).isEmpty()
                    && stage.addItem(new ItemStack(DemonSupplies.get("packed_rations"))).isEmpty());
        if (!fits && status == SurveyClaims.Status.NOTIFIED) return Delivery.FULL;
        var changed = claims.record(award, fits);
        if (changed == claims) return Delivery.UNAVAILABLE;
        // No world save in between. Inventory and private receipt both live in this player's tag.
        player.setData(ModAttachments.SURVEY_CLAIMS, changed);
        if (!fits) return Delivery.FULL;
        for (int i = 0; i < stage.getContainerSize(); i++) {
            var after = stage.getItem(i);
            if (!ItemStack.matches(inventory.getItem(i), after)) inventory.setItem(i, after);
        }
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
        return Delivery.GIVEN;
    }
}
