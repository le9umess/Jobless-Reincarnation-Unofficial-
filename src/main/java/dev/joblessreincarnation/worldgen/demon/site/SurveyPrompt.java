package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.roa.CampCompanion;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.TurningPointScene;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.LoadedBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jetbrains.annotations.Nullable;

/** A hint only. Never simulates a click, loads terrain, or creates a personal survey entry. */
public final class SurveyPrompt {
    private static final String KEY = "message.jobless_reincarnation.island_discovery.prompt_inspect";
    private static final Map<ServerLevel, Window> WINDOWS = new WeakHashMap<>();
    private SurveyPrompt() {}

    /** Call once per server player tick. Check the live target before consulting any chart data. */
    public static void tick(ServerPlayer player) {
        var level = player.serverLevel();
        if (player.tickCount % 10 != 0 || !level.getServer().isSameThread()) return;
        UUID world = IslandDiscovery.openIdentity(level);
        if (world == null || !present(player)) return;
        long now = level.getGameTime();
        UUID owner = player.getUUID();
        var window = WINDOWS.get(level);
        if (window != null && window.quiet(owner, now)) return;

        var loaded = new LoadedBlocks(level);
        var hit = trace(player, loaded);
        if (hit == null) return;
        var pos = hit.getBlockPos();
        var stamp = loaded.receipt(new ChunkPos(pos));
        if (stamp == null || !stamp.hasUUID("world") || !world.equals(stamp.getUUID("world"))) return;
        var state = loaded.getBlockState(pos);
        if (state.is(DemonBlocks.get("charrock_bricks")) && stamp.contains("site_den",Tag.TAG_COMPOUND)
                && level.mayInteract(player,pos) && idle(player) && !occluded(player,hit)) {
            var den = dev.joblessreincarnation.worldgen.demon.reward.DenGround.at(level,pos);
            if (den != null && pos.equals(den.lookout())) {
                var key = new Site(dev.joblessreincarnation.worldgen.demon.DemonAtlas.VERSION,false,0,0,"den",pos);
                if ((window == null || window.ready(owner,key,now))
                        && dev.joblessreincarnation.encounter.coyote.DenBattles.canPrompt(player,den)) {
                    WINDOWS.computeIfAbsent(level, ignored -> new Window()).sent(owner,key,now);
                    player.displayClientMessage(Component.translatable("message.jobless_reincarnation.guard.prompt"),true);
                }
                return;
            }
        }
        boolean panel = state.is(DemonBlocks.get("spiral_wall_panel"));
        if (panel ? !stamp.contains("site_ruins", Tag.TAG_COMPOUND) : !IslandDiscovery.possibleTarget(stamp, state)) return;
        if (!level.mayInteract(player, pos) || occluded(player, hit) || !idle(player)) return;

        Site site = null;
        Half half = null;
        if (panel) {
            for (var fp : DemonWorlds.landmarks(level, pos.getX(), pos.getZ())) {
                if (fp.site().kind() != IslandSites.Kind.RUINS) continue;
                half = IslandDiscovery.reachableSeal(fp, pos, player.position(), loaded);
                if (half == null) continue;
                // A legacy or mixed ruin can tell its old story but cannot award a survey stamp.
                if (SurveyEvidence.origin(world, fp, loaded::receipt) != SurveyEvidence.Origin.CURRENT) return;
                site = Site.from(fp.site());
                break;
            }
        } else {
            site = IslandDiscovery.ordinary(level, world, pos, state, loaded);
        }
        if (site == null || (window != null && !window.ready(owner, site, now)) || !IslandChart.visible(player)) return;
        var data = IslandChart.data(player);
        if (data != null && !data.needsSurvey(world, owner, site, half)) return;
        WINDOWS.computeIfAbsent(level, ignored -> new Window()).sent(owner, site, now);
        player.displayClientMessage(Component.translatable(KEY), true);
    }

    private static boolean present(ServerPlayer p) {
        var level = p.serverLevel();
        return !(p instanceof FakePlayer) && !p.isFakePlayer() && !p.isRemoved() && p.isAlive() && !p.isSpectator()
                && p.connection != null && p.connection.player == p && !p.hasDisconnected()
                && p.connection.isAcceptingMessages() && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p
                && level.getEntity(p.getUUID()) == p && p.getCamera() == p && !p.wonGame && !p.isChangingDimension()
                && !p.isSleeping() && !p.isUsingItem() && p.containerMenu == p.inventoryMenu;
    }

    static boolean idle(ServerPlayer p) {
        // A camp lease also covers the active FirstFire conversation and its whole walking escort.
        return !TurningPointScene.occupied(p) && !VoyageService.hasTrip(p) && !CampCompanion.occupied(p)
                && RoaStory.read(p).ride().isEmpty() && PaulDuel.forPlayer(p) == null
                && GraduationExcursion.viewStage(p) == null && !NpcDialogues.reading(p);
    }

    /** Use the same outline and fluid mode as the click. Missing chunks are opaque in LoadedBlocks. */
    static @Nullable BlockHitResult trace(ServerPlayer player, BlockGetter blocks) {
        var eye = player.getEyePosition();
        double reach = player.blockInteractionRange();
        if (!(reach > 0) || !Double.isFinite(reach)) return null;
        // Server yaw/pitch from movement packets, not the interpolated head pose.
        var end = eye.add(player.getLookAngle().scale(reach));
        var hit = blocks.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK && eye.closerThan(hit.getLocation(), reach)
                && player.canInteractWithBlock(hit.getBlockPos(), 0) ? hit : null;
    }

    /** Like the vanilla crosshair, a nearer pickable entity wins even if outside attack range. */
    static boolean occluded(ServerPlayer player, BlockHitResult hit) {
        var eye = player.getEyePosition();
        var delta = hit.getLocation().subtract(eye);
        var area = player.getBoundingBox().expandTowards(delta).inflate(1);
        var nearer = ProjectileUtil.getEntityHitResult(player, eye, hit.getLocation(), area,
                entity -> !entity.isSpectator() && entity.isPickable(), delta.lengthSqr());
        return nearer != null && eye.distanceToSqr(nearer.getLocation()) < delta.lengthSqr();
    }

    /** Let the original click feedback occupy a full vanilla overlay lifetime, even across a target change. */
    static void protect(ServerPlayer player) {
        var level = player.serverLevel();
        WINDOWS.computeIfAbsent(level, ignored -> new Window()).protect(player.getUUID(), level.getGameTime());
    }

    // Retain no player or world in a value. Reconnecting within the same level does not bypass the timer.
    static final class Window {
        private record Key(UUID owner, @Nullable Site site) {}
        private final Map<Key, Long> until = new HashMap<>();
        private long pruneAt;

        boolean quiet(UUID owner, long now) {
            return now < until.getOrDefault(new Key(owner, null), Long.MIN_VALUE);
        }

        boolean ready(UUID owner, Site site, long now) {
            return !quiet(owner, now) && now >= until.getOrDefault(new Key(owner, site), Long.MIN_VALUE);
        }

        void protect(UUID owner, long now) {
            if (now >= pruneAt) {
                until.values().removeIf(t -> t <= now);
                pruneAt = now + 200;
            }
            until.put(new Key(owner, null), now + 60);
        }

        void sent(UUID owner, Site site, long now) {
            protect(owner, now);
            until.put(new Key(owner, site), now + 200);
        }
    }
}
