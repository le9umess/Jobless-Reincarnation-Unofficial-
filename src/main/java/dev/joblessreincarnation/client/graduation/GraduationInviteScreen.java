package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.client.CourseRecordsScreen;
import dev.joblessreincarnation.client.dialogue.NpcDialogueClient;
import dev.joblessreincarnation.npc.GraduationView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Deliver a journal invitation only to its intended parent and calendar revision. */
public final class GraduationInviteScreen {
    private static final GraduationInvitations inbox = new GraduationInvitations();

    public static void observe(LocalPlayer player, GraduationView view) {
        inbox.bind(player, player.level());
        inbox.observe(view.revision(), view.stage() == GraduationView.Stage.INVITED);
        switch (view.stage()) {
            case UNAVAILABLE, NO_TEACHER, CALENDAR_UNAVAILABLE, LOCKED -> inbox.unavailable();
        }
    }

    private static int requestedInvite(Minecraft client) {
        return client.screen instanceof CourseRecordsScreen records ? records.inviteRequestId() : 0;
    }

    public static void open(Player recipient, long revision, int requestId) {
        Minecraft client = Minecraft.getInstance();
        if (!(recipient instanceof LocalPlayer player) || client.player != player || client.level == null
                || client.level != player.level() || !player.isAlive() || player.isRemoved() || player.isSpectator()) return;
        inbox.bind(player, client.level);
        inbox.offer(revision, requestId, requestedInvite(client));
    }

    public static void poll(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || player.level() != client.level || !player.isAlive()
                || player.isRemoved() || player.isSpectator() || !player.connection.getConnection().isConnected()) {
            clear();
            return;
        }
        inbox.bind(player, client.level);
        var open = inbox.next(client.screen == null, client.getOverlay() != null, requestedInvite(client));
        if (open == null) return;
        var journal = client.screen instanceof CourseRecordsScreen records ? records : null;
        inbox.attempted(open, NpcDialogueClient.openInvitation(open.revision(), open.requestId(), journal));
    }

    public static void clear() { inbox.bind(null, null); }

    private GraduationInviteScreen() {}
}
