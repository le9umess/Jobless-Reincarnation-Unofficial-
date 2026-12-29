package dev.joblessreincarnation.worldgen.demon.portal;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-only. An offer never names a target player or accepts destination coordinates. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class NetherGate {
    private static final String PREFIX = "message.jobless_reincarnation.portal.";
    private static final String RETURN = "jr_nether_return";
    // A player or mount may be unloaded inside the portal when the world opens.
    // Persist only the requirement to step out. No privilege or offer survives a reload.
    private static final String EXIT = JoblessReincarnation.MOD_ID + ":nether_wait_for_exit";
    private static final Map<MinecraftServer, NetherGate> ACTIVE = new IdentityHashMap<>();

    private final Set<Entity> held = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ServerPlayer, Contact> visitors = new IdentityHashMap<>();

    private static final class Contact {
        final PortalRules.Visit visit = new PortalRules.Visit();
        final ServerGamePacketListenerImpl connection;
        final ServerLevel source;
        BlockPos gate;
        NetherReturn trip;

        Contact(ServerPlayer p) {
            connection = p.connection;
            source = p.serverLevel();
        }

        boolean current(ServerPlayer p) {
            return connection == p.connection && source == p.serverLevel() && online(p);
        }

        // The vanilla client closes chat inside the portal. Let the player step out to click.
        boolean nearGate(ServerPlayer p) {
            if (gate == null || source.dimension() != Level.NETHER || !gate.closerToCenterThan(p.position(), PortalRules.RETURN_RANGE)) return false;
            var chunk = source.getChunkSource().getChunkNow(gate.getX() >> 4, gate.getZ() >> 4);
            return chunk != null && chunk.getBlockState(gate).is(Blocks.NETHER_PORTAL);
        }
    }

    private NetherGate() {}

    private static boolean online(ServerPlayer player) {
        return !player.isFakePlayer() && player.isAlive() && !player.isRemoved()
                && player.connection != null && !player.hasDisconnected()
                && player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    public static boolean blocks(ServerLevel level, Entity entity, BlockPos pos, boolean contact) {
        MinecraftServer server = level.getServer();
        NetherGate gate = ACTIVE.get(server);
        boolean waiting = (gate != null && gate.held.contains(entity)) || entity.getTags().contains(EXIT);
        boolean sealed = DemonWorlds.portalSealed(level);
        boolean fromNether = level.dimension() == Level.NETHER;
        var action = PortalRules.decide(sealed, !sealed && fromNether && DemonWorlds.locked(level),
                fromNether, waiting, () -> safeSearch(level, entity));
        if (action == PortalRules.Gate.PASS) return false;

        if (entity.portalProcess != null && entity.portalProcess.isSamePortal((Portal) Blocks.NETHER_PORTAL)) {
            entity.portalProcess = null;
        }
        // A direct call to getPortalDestination cannot mint a confirmation.
        if (!contact || level != entity.level() || !entity.isAlive()) return true;
        if (gate == null) gate = ACTIVE.computeIfAbsent(server, ignored -> new NetherGate());
        if (gate.held.add(entity)) entity.addTag(EXIT);
        if (action == PortalRules.Gate.DENY) {
            if (entity instanceof ServerPlayer player) gate.notify(player, pos, fromNether);
            for (Entity rider : entity.getIndirectPassengers()) {
                if (rider instanceof ServerPlayer player) gate.notify(player, pos, fromNether);
            }
        }
        return true;
    }

    /** Conflict-only fallback. Match vanilla scaling and clamping before its first POI query. */
    private static boolean safeSearch(ServerLevel source, Entity entity) {
        ServerLevel target = source.getServer().overworld();
        double scale = DimensionType.getTeleportationScale(source.dimensionType(), target.dimensionType());
        BlockPos centre = target.getWorldBorder().clampToBounds(entity.getX() * scale, entity.getY(), entity.getZ() * scale);
        AABB group = entity.getBoundingBox();
        for (Entity rider : entity.getIndirectPassengers()) group = group.minmax(rider.getBoundingBox());
        double reach = Math.max(Math.max(entity.getX() - group.minX, group.maxX - entity.getX()),
                Math.max(entity.getZ() - group.minZ, group.maxZ - entity.getZ()));
        if (!Double.isFinite(reach) || reach < 0) return false;
        var search = PortalRules.Search.around(centre.getX(), centre.getZ(), reach);
        return DemonWorlds.permits(target, new AABB(search.minX(), centre.getY(), search.minZ(),
                search.maxX(), centre.getY()+1, search.maxZ()));
    }

    private void notify(ServerPlayer player, BlockPos pos, boolean inNether) {
        if (!online(player)) return;
        Contact contact = visitors.computeIfAbsent(player, Contact::new);
        if (!contact.current(player) || contact.trip != null
                || !contact.visit.notifyOnce(player.serverLevel().getGameTime(), inNether)) return;
        var message = Component.translatable(PREFIX + "temporarily_closed");
        if (inNether) {
            contact.gate = pos.immutable();
            if (mounted(player)) message.append(" ").append(Component.translatable(PREFIX + "return_dismount"));
            var click = new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/" + RETURN + " " + contact.visit.nonce());
            message.append(" ").append(Component.translatable(PREFIX + "return_confirm")
                    .withStyle(s -> s.withColor(ChatFormatting.GOLD).withUnderlined(true).withClickEvent(click)));
        }
        player.sendSystemMessage(message);
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(RETURN)
                .requires(source -> source.getPlayer() != null)
                .then(Commands.argument("request", UuidArgument.uuid()).executes(context -> {
                    var src = context.getSource();
                    ServerPlayer p = src.getPlayerOrException();
                    if (src.source != p || src.getLevel() != p.serverLevel() || !online(p)) return 0;
                    var gate = ACTIVE.get(src.getServer());
                    return gate == null ? reject(p, "return_expired") : gate.confirm(p, UuidArgument.getUuid(context, "request"));
                })));
    }

    private static int reject(ServerPlayer p, String key) {
        p.sendSystemMessage(Component.translatable(PREFIX + key));
        return 0;
    }

    private static boolean mounted(ServerPlayer p) {
        return p.isPassenger() || p.isVehicle();
    }

    private static boolean ready(ServerPlayer p) {
        return !p.isChangingDimension() && !p.wonGame && p.getCamera() == p && !p.isSleeping() && !p.isFallFlying();
    }

    private int confirm(ServerPlayer p, UUID nonce) {
        Contact entry = visitors.get(p);
        if (entry == null || entry.trip != null || !entry.current(p) || !ready(p)
                || !DemonWorlds.locked(entry.source) || !entry.nearGate(p)) return reject(p, "return_expired");
        if (mounted(p)) return reject(p, "return_dismount");
        if (!entry.visit.consume(nonce, entry.source.getGameTime())) return reject(p, "return_expired");
        entry.trip = new NetherReturn(p, nonce);
        return 1;
    }

    @SubscribeEvent public static void joined(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity().getTags().contains(EXIT)) {
            ACTIVE.computeIfAbsent(level.getServer(), ignored -> new NetherGate()).held.add(event.getEntity());
        }
    }

    private static boolean left(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level) || entity.isRemoved()) return true;
        AABB b = entity.getBoundingBox().deflate(1.0E-7);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(b.minX, b.minY, b.minZ),
                BlockPos.containing(b.maxX, b.maxY, b.maxZ))) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getBlockState(pos).is(Blocks.NETHER_PORTAL)) return false;
        }
        entity.removeTag(EXIT);
        return true;
    }

    @SubscribeEvent public static void afterTick(ServerTickEvent.Post event) {
        var gate = ACTIVE.get(event.getServer());
        if (gate == null) return;
        gate.held.removeIf(NetherGate::left);
        for (ServerPlayer p : List.copyOf(gate.visitors.keySet())) gate.update(p);
        if (gate.held.isEmpty() && gate.visitors.isEmpty()) ACTIVE.remove(event.getServer());
    }

    private void update(ServerPlayer p) {
        Contact entry = visitors.get(p);
        if (entry == null) return;
        if (!entry.current(p) || !DemonWorlds.locked(entry.source)) {
            forget(p);
            return;
        }
        if (!held.contains(p) && !held.contains(p.getRootVehicle())) entry.visit.leave();
        long now = entry.source.getGameTime();
        if (entry.trip == null) {
            if (entry.visit.finished(now)) forget(p);
            return;
        }
        boolean waiting = false;
        try {
            if (!entry.nearGate(p) || !ready(p) || mounted(p)) {
                reject(p, mounted(p) ? "return_dismount" : "return_expired");
                return;
            }
            NetherReturn.Result result = entry.trip.tick(p, now);
            waiting = result == NetherReturn.Result.WAITING;
            if (!waiting) p.sendSystemMessage(Component.translatable(PREFIX
                    + (result == NetherReturn.Result.HOME ? "return_safe" : "return_unavailable")));
        } finally {
            // A successful changeDimension may already have synchronously invalidated this entry.
            if (!waiting && entry.trip != null) {
                entry.trip.close();
                entry.trip = null;
            }
        }
    }

    private void forget(ServerPlayer player) {
        Contact entry = visitors.remove(player);
        if (entry != null && entry.trip != null) entry.trip.close();
    }

    @SubscribeEvent public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            var gate = ACTIVE.get(p.serverLevel().getServer());
            if (gate != null) gate.forget(p);
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            var gate = ACTIVE.get(p.serverLevel().getServer());
            if (gate != null) gate.forget(p);
        }
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        var gate = ACTIVE.remove(event.getServer());
        if (gate != null) for (ServerPlayer p : List.copyOf(gate.visitors.keySet())) gate.forget(p);
    }
}
