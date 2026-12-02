package dev.joblessreincarnation.client;

import dev.joblessreincarnation.client.graduation.GraduationStudentClient;
import dev.joblessreincarnation.magic.CastingData;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.GraduationRecallPayload;
import dev.joblessreincarnation.network.GraduationRecallSlots;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.RecallSpellPayload;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** One outstanding combat selection per local player. This bridge never queues a use input. */
public final class RecallSelectionRequests {
    private record Pending(LocalPlayer owner, Level world, @Nullable UUID session, long revision, int id) {}

    private static int nextId;
    @Nullable private static Pending waiting;
    private static long awaitSnapshot = -1;

    static @Nullable GraduationStudentPayload student(Player player) {
        Minecraft client = Minecraft.getInstance();
        return client.player == player && client.level == player.level() && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() ? GraduationStudentClient.current() : null;
    }

    /** Used on the client side of staff prediction. A request in flight never changes this answer. */
    public static @Nullable ResourceLocation confirmedSelection(Player player) {
        var trial = student(player);
        return trial == null ? null : trial.selected();
    }

    public static void installExamPrediction() {
        GraduationStormCasting.setClientPrediction(player -> {
            var trial = student(player);
            return trial == null ? null : new GraduationStormCasting.Prediction(trial.selected(), trial.openingCost(),
                    resumable(trial, player.level().getGameTime()));
        });
    }

    static boolean resumable(GraduationStudentPayload trial, long now) {
        return trial.phase() == GraduationStudentPayload.Phase.GRACE && now < trial.graceUntil();
    }

    static ResourceLocation selected(LocalPlayer player) {
        ResourceLocation confirmed = confirmedSelection(player);
        return confirmed == null ? SpellCatalog.selected(player).id() : confirmed;
    }

    public static boolean pending() {
        if (waiting == null) return false;
        Minecraft client = Minecraft.getInstance();
        var trial = student(waiting.owner());
        if (waiting.owner() != client.player || waiting.world() != client.level || !waiting.owner().isAlive()
                || waiting.owner().isRemoved() || waiting.owner().isSpectator()
                || !Objects.equals(waiting.session(), trial == null ? null : trial.session())
                || trial != null && awaitSnapshot >= 0 && trial.selectionRevision() >= awaitSnapshot) clear();
        return waiting != null;
    }
    public static void clear() {
        waiting = null;
        awaitSnapshot = -1;
    }
    public static void acknowledge(int id) {
        if (waiting != null && waiting.session() == null && waiting.id() == id) clear();
    }
    public static void acknowledge(GraduationRecallPayload.Ack ack) {
        if (!pending() || !ack.answers(waiting.session(), waiting.revision(), waiting.id())) return;
        if (ack.confirmedRevision() < 0) clear();
        else awaitSnapshot = ack.confirmedRevision();
    }

    public static boolean selectSlot(LocalPlayer player, int slot) {
        if (slot < 0 || slot >= CastingData.SLOT_COUNT) return false;
        return send(player, slot);
    }
    public static boolean previous(LocalPlayer player) { return send(player, -1); }

    private static boolean send(LocalPlayer player, int slot) {
        if (pending() || Minecraft.getInstance().player != player || !player.isAlive() || player.isRemoved()
                || player.isSpectator() || !player.hasData(ModAttachments.CASTING)
                || !player.getMainHandItem().is(ModContent.TRAINING_STAFF.get())) return false;
        CastingData data = player.getData(ModAttachments.CASTING);
        var trial = student(player);
        ResourceLocation target;
        if (trial == null) {
            SpellCatalog spell = slot == -1 ? data.previousOrNext(player) : data.spellAt(player, slot);
            target = spell == null ? null : spell.id();
        } else {
            target = slot == -1
                    ? GraduationRecallSlots.previousOrNext(player, trial.trialSlot(), trial.selected(), trial.previous())
                    : GraduationRecallSlots.spellAt(player, trial.trialSlot(), slot);
        }
        if (target == null || target.equals(selected(player))) {
            if (slot == -1 && target == null)
                player.displayClientMessage(Component.translatable("message.jobless_reincarnation.no_other_spell"), true);
            return false;
        }
        int id = ++nextId;
        if (trial == null) {
            waiting = new Pending(player, player.level(), null, data.revision(), id);
            PacketDistributor.sendToServer(new RecallSpellPayload(slot, target, data.revision(), id));
        } else {
            waiting = new Pending(player, player.level(), trial.session(), trial.selectionRevision(), id);
            PacketDistributor.sendToServer(new GraduationRecallPayload(trial.session(), trial.selectionRevision(), slot, target, id));
        }
        return true;
    }
    private RecallSelectionRequests() {}
}
// Source provenance: Le9umess / JR-0.1.0 / recall-selection.
