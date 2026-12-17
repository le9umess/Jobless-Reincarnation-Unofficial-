package dev.joblessreincarnation.client.omen;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.OmenGesturePayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.OmenGesture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

/** Local render state only. The borrowed stack is a model argument, never an equipped or owned item. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class OmenGestureClient {
    private record Scene(Connection connection, LocalPlayer owner, ClientLevel world, int started,
                         ItemStack borrowedModel) {}

    private static @Nullable Scene scene;

    public static void receive(Connection source, Player recipient, OmenGesturePayload cue) {
        Minecraft game = Minecraft.getInstance();
        var listener = game.getConnection();
        LocalPlayer owner = game.player;
        if (listener == null || listener.getConnection() != source || !source.isConnected()
                || owner == null || recipient != owner) return;
        if (cue.mode() == OmenGesturePayload.Mode.YEARS) {
            if (game.level != null && owner.level() == game.level && owner.isAlive() && !owner.isRemoved()) {
                dev.joblessreincarnation.client.dialogue.NpcDialogueClient.finishRoaVote();
                RoaYearsClient.start();
            }
            return;
        }
        if (cue.mode() == OmenGesturePayload.Mode.STOP || game.level == null || owner.level() != game.level
                || game.level.dimension() != Level.OVERWORLD || !owner.isAlive() || owner.isSpectator()) {
            scene = null;
            return;
        }
        boolean borrowed = cue.mode() == OmenGesturePayload.Mode.BORROWED;
        if (!borrowed && !owner.getMainHandItem().is(ModContent.AQUA_HEARTIA.get())) {
            scene = null;
            return;
        }
        ItemStack model = borrowed ? ModContent.AQUA_HEARTIA.get().getDefaultInstance() : ItemStack.EMPTY;
        scene = new Scene(source, owner, game.level, owner.tickCount, model);
    }

    private static @Nullable Scene active(LivingEntity actor) {
        Scene current = scene;
        if (current == null || current.owner() != actor) return null;
        Minecraft game = Minecraft.getInstance();
        LocalPlayer owner = current.owner();
        var connection = game.getConnection();
        int elapsed = owner.tickCount - current.started();
        if (game.player != owner || game.level != current.world() || owner.level() != current.world()
                || connection == null || connection.getConnection() != current.connection()
                || !current.connection().isConnected() || !owner.isAlive() || owner.isRemoved()
                || owner.isSpectator()
                || elapsed < 0 || elapsed >= OmenGesture.DURATION_TICKS
                || (current.borrowedModel().isEmpty() && !owner.getMainHandItem().is(ModContent.AQUA_HEARTIA.get()))) {
            scene = null;
            return null;
        }
        return current;
    }

    public static boolean isActive(LivingEntity owner) {
        return active(owner) != null;
    }

    public static ItemStack renderedMainHand(LivingEntity owner, ItemStack real) {
        var current = active(owner);
        return current != null && !current.borrowedModel().isEmpty() ? current.borrowedModel() : real;
    }

    public static float lift(LivingEntity owner, float partialTick) {
        var current = active(owner);
        return current == null ? 0.0F : OmenGesture.liftAt(current.owner().tickCount - current.started() + partialTick);
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var current = scene;
        if (current != null) active(current.owner());
    }

    @SubscribeEvent
    private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (scene != null && scene.connection() == event.getConnection()) scene = null;
    }

    @SubscribeEvent
    private static void clonePlayer(ClientPlayerNetworkEvent.Clone event) {
        scene = null;
    }

    private OmenGestureClient() {}
}
