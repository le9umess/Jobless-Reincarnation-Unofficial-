package dev.joblessreincarnation.network;

import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.magic.EarthWallDismantling;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.TurningPointScene;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class ModNetworking {
    // 45 keeps the 0.6.0 sparring and waypoint protocol and adds the private music region byte.
    // 46 adds bounded personal chapter cues and responses. Clients cannot choose where to travel.
    // 50 extends the private diary with a personal chart and an empty refresh request.
    private static final String PROTOCOL_VERSION = "50";

    public static void register(RegisterPayloadHandlersEvent event) {
        // PayloadRegistrar defaults to the logical main thread.
        // Public 0.1.x uses 31; 0.2.0 with Icicle Field uses 32.
        // G01 used 33 for invitations, 34 for the pre-dawn snapshot, and 35 adds the delayed journey stage.
        // 36 adds the field demonstration and distinguishes a past meeting from today's right to depart.
        // 37 adds weather-only sky snapshots for observers beyond the actors' viewing radius.
        // 38 adds a ready phase and synchronizes the longer demonstration with its countdown.
        // 39 adds private NPC dialogue pages and replies to a specific offered turn.
        // 40 separates the student's private casting state from nearby and distant storm visuals.
        // 41 adds the private absence notice, diary snapshots and field storm visuals.
        var registrar = event.registrar(PROTOCOL_VERSION);
        var teaser = event.registrar(PROTOCOL_VERSION);
        // 42 adds a passenger's request to open their own carriage conversation.
        registrar.playToServer(CoachUsePayload.TYPE, CoachUsePayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer p)
                dev.joblessreincarnation.roa.RoaTravel.passengerUse(p, payload.coach());
        });
        registrar.playToClient(DenRingPayload.TYPE, DenRingPayload.CODEC, (ring, context) -> {
            if (context.connection().isConnected() && context.player().level().dimension() == net.minecraft.world.level.Level.OVERWORLD)
                dev.joblessreincarnation.client.monster.DenRingRenderer.receive(ring.centre(),18F,ring.ticks());
        });
        DiaryNetworking.register(teaser);
        FieldStormNetworking.register(teaser);
        // 43 adds the private Roa sky omen, independent of the public storm channels.
        registrar.playToClient(OmenGesturePayload.TYPE, OmenGesturePayload.STREAM_CODEC,
                (payload, context) -> dev.joblessreincarnation.client.omen.OmenGestureClient.receive(
                        context.connection(), context.player(), payload));
        registrar.playToClient(TurningPointOmenPayload.TYPE, TurningPointOmenPayload.STREAM_CODEC,
                (payload, context) -> dev.joblessreincarnation.client.omen.TurningPointOmenClient.receive(
                        context.connection(), payload));
        registrar.playToClient(TurningPointCountdownPayload.TYPE, TurningPointCountdownPayload.STREAM_CODEC,
                (payload, context) -> dev.joblessreincarnation.client.turn.TurningPointCountdown.receive(
                        context.connection(), payload));
        registrar.playToClient(TurningPointPayload.TYPE, TurningPointPayload.STREAM_CODEC,
                (payload, context) -> dev.joblessreincarnation.client.turn.TurningPointClient.receive(
                        context.connection(), payload));
        registrar.playToServer(TurningPointActionPayload.TYPE, TurningPointActionPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer p)
                        dev.joblessreincarnation.roa.TurningPointScene.answer(p, payload);
                });
        // 44 replaces repeated travel notices with one private destination for the active leg.
        registrar.playToClient(RoaWaypointPayload.TYPE, RoaWaypointPayload.STREAM_CODEC,
                (payload, context) -> dev.joblessreincarnation.client.roa.RoaWaypointClient.receive(
                        context.connection(), payload));
        GraduationRecallPayload.register(registrar);
        registrar.playToClient(GraduationStudentPayload.TYPE, GraduationStudentPayload.STREAM_CODEC, (payload, context) -> {
            if (!context.connection().isConnected()) return;
            // The original connection may still need its receipt after the player has left this dimension.
            if (payload.phase() == GraduationStudentPayload.Phase.END)
                context.reply(new GraduationRecallPayload.Retired(payload.session()));
            if (dev.joblessreincarnation.client.graduation.GraduationStudentClient.isCurrentConnection(context.connection()))
                dev.joblessreincarnation.client.graduation.GraduationStudentClient.receive(payload);
        });
        registrar.playToClient(GraduationWetPayload.TYPE, GraduationWetPayload.STREAM_CODEC, (payload, context) -> {
            if (dev.joblessreincarnation.client.graduation.GraduationStudentClient.isCurrentConnection(context.connection()))
                dev.joblessreincarnation.client.graduation.GraduationStudentClient.receiveWet(payload);
        });
        registrar.playToClient(NpcDialoguePayload.TYPE, NpcDialoguePayload.STREAM_CODEC, (payload, context) -> {
            dev.joblessreincarnation.client.music.RegionMusicClient.narration(context.connection(), payload);
            payload.applyClient();
        });
        registrar.playToServer(NpcDialogueChoicePayload.TYPE, NpcDialogueChoicePayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player)
                dev.joblessreincarnation.npc.NpcDialogues.answer(player, payload);
        });
        registrar.playToClient(GraduationScenePayload.TYPE, GraduationScenePayload.STREAM_CODEC,
                (payload, context) -> payload.applyClient());
        registrar.playToClient(GraduationSkyPayload.TYPE, GraduationSkyPayload.STREAM_CODEC,
                (payload, context) -> payload.applyClient());
        registrar.playToServer(GraduationAnswerPayload.TYPE, GraduationAnswerPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player)
                dev.joblessreincarnation.npc.GraduationExam.answer(player, payload);
        });
        registrar.playToClient(OpenGraduationInvitePayload.TYPE, OpenGraduationInvitePayload.STREAM_CODEC, (payload, context) ->
                dev.joblessreincarnation.client.graduation.GraduationInviteScreen.open(context.player(), payload.revision(), payload.requestId()));
        registrar.playToClient(BossBarPayload.TYPE, BossBarPayload.STREAM_CODEC, (payload, context) -> payload.applyClient());
        registrar.playToClient(RemoveBossBarPayload.TYPE, RemoveBossBarPayload.STREAM_CODEC, (payload, context) -> payload.applyClient());
        registrar.playToServer(NamingAnswerPayload.TYPE, NamingAnswerPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player)
                dev.joblessreincarnation.naming.Naming.answer(player, payload.later() ? null : payload.choice());
        });
        registrar.playToServer(OpenJournalPayload.TYPE, OpenJournalPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !TurningPointScene.busy(player)) {
                SpellCasting.openJournal(player);
                dev.joblessreincarnation.diary.PlayerDiary.sync(player);
            }
        });
        registrar.playToServer(SelectSpellPayload.TYPE, SelectSpellPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !dev.joblessreincarnation.magic.GraduationStormCasting.active(player)
                    && !TurningPointScene.busy(player) && player.getData(ModAttachments.CASTING).revision() == payload.revision())
                SpellCasting.select(player, payload.spell());
        });
        registrar.playToServer(RecallSpellPayload.TYPE, RecallSpellPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                if (!TurningPointScene.busy(player) && !dev.joblessreincarnation.magic.GraduationStormCasting.active(player))
                    SpellCasting.recall(player, payload.slot(), payload.spell(), payload.revision());
                // Selected attachment updates are sent before this acknowledgement, also unblock rejected requests.
                PacketDistributor.sendToPlayer(player, new RecallAckPayload(payload.requestId()));
            }
        });
        registrar.playToClient(RecallAckPayload.TYPE, RecallAckPayload.STREAM_CODEC, (payload, context) ->
                dev.joblessreincarnation.client.RecallSelectionRequests.acknowledge(payload.requestId()));
        registrar.playToServer(MoveSpellSlotPayload.TYPE, MoveSpellSlotPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !TurningPointScene.busy(player)
                    && !dev.joblessreincarnation.magic.GraduationStormCasting.active(player))
                SpellCasting.moveSlot(player, payload.spell(), payload.slot(), payload.revision());
        });
        registrar.playToServer(DismissPayload.TYPE, DismissPayload.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && (payload.action() == DismissPayload.CANCEL || !TurningPointScene.busy(player)))
                EarthWallDismantling.handle(player, payload);
        });
        registrar.playToServer(CourseRecordsRequestPayload.TYPE, CourseRecordsRequestPayload.STREAM_CODEC, (payload, context) -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !player.isAlive() || player.isRemoved() || player.isSpectator()) return;
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    CourseRecordsResponsePayload.fromPlayer(payload.nonce(), player));
        });
        registrar.playToClient(DismissStatusPayload.TYPE, DismissStatusPayload.STREAM_CODEC, (payload, context) ->
                dev.joblessreincarnation.client.DismissInputState.receive(payload));
        registrar.playToClient(CourseRecordsResponsePayload.TYPE, CourseRecordsResponsePayload.STREAM_CODEC, (payload, context) ->
                dev.joblessreincarnation.client.CourseRecordsScreen.receive(payload));
    }
    private ModNetworking() {}
}
