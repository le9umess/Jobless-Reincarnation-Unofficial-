package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

/** Every invitation, diary shortcut and legacy command reaches the same in-world chapter. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class VoyageVote {
    private static final String ASK = "dialogue.jobless_reincarnation.voyage_open.";
    private static final String MSG = "message.jobless_reincarnation.voyage_open.";

    enum Route { LEGACY, INVALID, UNREADY, DENIED, INTRO, BALLOT, FORCE, JOURNEY, ALREADY }

    static Route route(Phase phase, boolean after, boolean validHistory, boolean witnessed,
                       boolean authority, boolean force, boolean solo) {
        if (phase == Phase.LEGACY) return Route.LEGACY;
        if (phase == Phase.INVALID || !validHistory) return Route.INVALID;
        if (!after) return Route.UNREADY;
        if (phase == Phase.OPEN) return force ? Route.ALREADY : Route.JOURNEY;
        if (!witnessed) return Route.UNREADY;
        if (force && !authority) return Route.DENIED;
        return solo ? Route.INTRO : force ? Route.FORCE : Route.BALLOT;
    }

    private static Option option(String key, Runnable action) {
        return new Option(Component.translatable(ASK+key),action);
    }

    static @Nullable Option invitation(ServerPlayer p, RoaActor speaker) {
        var phase = DemonWorlds.phase(p.serverLevel());
        if (phase != Phase.OPEN && phase != Phase.SEALED) return null;
        return option(phase == Phase.OPEN ? "return_choice" : "choice", () -> {
            var world = p.serverLevel();
            var server = world.getServer();
            // Let the selected estate turn close before offer() tries to open a personal turn.
            server.tell(new TickTask(server.getTickCount(), () -> {
                if (p.serverLevel() != world || !RoaStory.eligible(p) || NpcDialogues.reading(p)
                        || !NpcDialogues.validSpeaker(p,speaker) || speaker.inCoach() || RoaLessons.busy(speaker)
                        || RoaEstate.actor(world,speaker.isEris()) != speaker || DemonWorlds.phase(world) != phase
                        || !LegacyOmenNotice.completed(RoaStory.read(p),RoaStudy.read(p))) return;
                request(p,false);
            }));
        });
    }

    @SubscribeEvent public static void diaryUse(PlayerInteractEvent.RightClickItem e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !p.isShiftKeyDown() || p.isFakePlayer()
                || !p.getItemInHand(e.getHand()).is(ModContent.DIARY.get())) return;
        var phase = DemonWorlds.phase(p.serverLevel());
        if (phase != Phase.OPEN && (phase != Phase.SEALED
                || !LegacyOmenNotice.completed(RoaStory.read(p),RoaStudy.read(p)))) return;
        e.setCancellationResult(InteractionResult.CONSUME);
        e.setCanceled(true);
        request(p,false);
    }

    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("jr_voyage")
                .requires(source -> source.getEntity() instanceof ServerPlayer)
                .executes(c -> command(c.getSource().getPlayerOrException(),false))
                .then(Commands.literal("force")
                        .requires(source -> source.getEntity() instanceof ServerPlayer p && RoaVote.mayForce(p))
                        .executes(c -> command(c.getSource().getPlayerOrException(),true))));
    }

    private static int command(ServerPlayer player, boolean force) {
        return request(player, force) ? 1 : 0;
    }

    static boolean request(ServerPlayer p, boolean force) {
        var level = p.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || p.isFakePlayer() || p.connection == null || p.hasDisconnected()
                || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        var phase = DemonWorlds.phase(level);
        if (phase == Phase.LEGACY) return false;
        var story = RoaStory.read(p);
        var study = RoaStudy.read(p);
        var city = RoaStory.world(server.overworld());
        var next = route(phase, city != null && RoaEra.after(server),
                RoaEra.available(server) && study.usable(story), LegacyOmenNotice.completed(story, study),
                RoaVote.mayForce(p), force, TurningPointScene.solo(p));
        if (TurningPointScene.occupied(p) || ChapterVote.active(server) || NpcDialogues.reading(p))
            return notice(p, MSG + "busy");
        return switch (next) {
            case LEGACY, DENIED -> false;
            case INVALID -> notice(p, "message.jobless_reincarnation.voyage.record_invalid");
            case UNREADY -> notice(p, MSG + "nobody_ready");
            case ALREADY -> notice(p, MSG + "already");
            case JOURNEY -> VoyageService.offer(p);
            case INTRO, BALLOT, FORCE -> TurningPointScene.request(p, next == Route.FORCE);
        };
    }

    private static boolean notice(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(key));
        return false;
    }

    private VoyageVote() {}
}
