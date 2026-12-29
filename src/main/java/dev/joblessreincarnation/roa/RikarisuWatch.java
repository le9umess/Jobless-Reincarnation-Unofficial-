package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import dev.joblessreincarnation.worldgen.demon.terrain.RikarisuPlacement;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Optional sentries at the closed gate. They own no quest, ticket, drops, or saved entities. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RikarisuWatch {
    private static final Map<ServerLevel,RikarisuWatch> WATCHES = new IdentityHashMap<>();
    private static final Map<DemonAtlas,CompletableFuture<List<JourneyRoute.Sight>>> SITES = new WeakHashMap<>();
    private static final Map<ServerLevel,Long> BACKOFF = new IdentityHashMap<>();
    private final ServerLevel level;
    private final BlockPos pass;
    private final Post left, right;
    private final BooleanSupplier gate;
    private final Map<ServerPlayer,Integer> spoken = new WeakHashMap<>();
    private @Nullable RikarisuGuard serpent, boar;

    private record Post(UUID id, Vec3 feet, boolean snake) {}

    RikarisuWatch(ServerLevel level, UUID world, BlockPos pass, Vec3 serpent, Vec3 boar, BooleanSupplier gate) {
        this.level=level;
        this.pass=pass.immutable();
        this.gate=gate;
        left=post(world,serpent,true);
        right=post(world,boar,false);
    }

    private Post post(UUID world, Vec3 feet, boolean snake) {
        var name = JoblessReincarnation.MOD_ID + ":rikarisu/gate/v1/" + world + "/" + pass.asLong()
                + (snake ? "/serpent" : "/boar");
        return new Post(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),feet,snake);
    }

    /** Never create a layout during an old-save tick. Background input is terrain data only. */
    private static synchronized List<JourneyRoute.Sight> sites(DemonAtlas atlas, JourneyRoute route) {
        var request = SITES.get(atlas);
        if (request==null) {
            try {
                request=CompletableFuture.supplyAsync(() -> route.sentries(atlas), Util.backgroundExecutor());
                SITES.put(atlas,request);
            } catch (RejectedExecutionException stopping) {
                return List.of();
            }
        }
        return request.isCompletedExceptionally() ? List.of() : request.getNow(List.of());
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        var level=event.getServer().overworld();
        remove(level);
        BACKOFF.remove(level);
    }

    private static void remove(ServerLevel level) {
        var current=WATCHES.remove(level);
        if (current!=null) current.dismiss();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var level=event.getServer().overworld();
        long now=level.getGameTime();
        if (now%10!=0 || now<BACKOFF.getOrDefault(level,0L)) return;
        try {
            var atlas=DemonWorlds.active(level.getChunkSource().randomState());
            var world=DemonWorlds.identity(level).orElse(null);
            if (atlas==null || world==null || !atlas.hasRoom() || level.getSeed()!=atlas.seed()
                    || !nearby(level,atlas.marks().get(4))) {
                remove(level);
                return;
            }
            var route=JourneyRoute.resolve(level);
            if (route==null) {
                remove(level);
                return;
            }
            var current=WATCHES.get(level);
            if (current!=null) {
                if (!current.live() || !current.gate.getAsBoolean()) remove(level);
                return;
            }
            var positions=sites(atlas,route);
            if (positions.size()!=2) return;
            var watch=new RikarisuWatch(level, world, route.pass(), positions.getFirst().guard(),
                    positions.getLast().guard(), () -> DemonWorlds.identity(level).filter(world::equals).isPresent()
                            && DemonWorlds.active(level.getChunkSource().randomState())==atlas
                            && RikarisuPlacement.gateReady(level));
            if (watch.admit()) WATCHES.put(level,watch);
            else BACKOFF.put(level,now+20);
        } catch (RuntimeException failure) {
            remove(level);
            BACKOFF.put(level,now+200);
            JoblessReincarnation.LOGGER.warn("Pausing the optional gate sentries",failure);
        }
    }

    private static boolean nearby(ServerLevel level, DemonAtlas.Point p) {
        for (var player : level.players()) {
            double dx=player.getX()-p.x()-.5, dz=player.getZ()-p.z()-.5;
            if (dx*dx+dz*dz <= 96*96 && RoaStory.eligible(player) && !player.hasDisconnected()) return true;
        }
        return false;
    }

    private boolean safe(RikarisuGuard actor, Post post, boolean spawning) {
        var feet=BlockPos.containing(post.feet);
        var box=actor.getBoundingBox();
        if (actor.snake()!=post.snake || !actor.position().closerThan(post.feet,.03)
                || actor.isPassenger() || !actor.isAlive() || actor.isRemoved() || actor.level()!=level
                || !actor.getUUID().equals(post.id) || !level.isInWorldBounds(feet)
                || !level.getWorldBorder().isWithinBounds(box) || !level.isPositionEntityTicking(feet)
                || !NpcLoadedChunks.ready(level,box) || !level.noCollision(actor,box)
                || level.containsAnyLiquid(box)) return false;
        var base=feet.below();
        var floor=level.getBlockState(base);
        if (floor.hasBlockEntity() || !floor.getFluidState().isEmpty()
                || !floor.isFaceSturdy(level,base,Direction.UP)) return false;
        if (!spawning) return level.getEntity(post.id)==actor;
        return level.getEntity(post.id)==null && level.getEntities(actor,box,
                e -> e.isAlive() && !e.isSpectator() && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }

    private boolean live() {
        return serpent!=null && boar!=null && safe(serpent,left,false) && safe(boar,right,false);
    }

    /** Recheck the second site after the first join event. Roll back only these exact instances. */
    boolean admit() {
        if (!level.getServer().isSameThread() || serpent!=null || boar!=null || !gate.getAsBoolean()
                || level.getEntity(left.id)!=null || level.getEntity(right.id)!=null) return false;
        var a=ModContent.RIKARISU_GUARD_SNAKE.get().create(level);
        var b=ModContent.RIKARISU_GUARD_BOAR.get().create(level);
        if (a==null || b==null || a.shouldBeSaved() || b.shouldBeSaved()) return false;
        a.setUUID(left.id);
        b.setUUID(right.id);
        a.stand(left.feet,pass);
        b.stand(right.feet,pass);
        if (!safe(a,left,true) || !safe(b,right,true)) return false;
        boolean admitted=false;
        try {
            if (!level.addFreshEntity(a)) return false;
            serpent=a;
            if (!safe(b,right,true) || !level.addFreshEntity(b)) return false;
            boar=b;
            admitted=live() && gate.getAsBoolean();
            return admitted;
        } finally {
            if (!admitted) dismiss();
        }
    }

    private boolean available(ServerPlayer player, RikarisuGuard actor) {
        return player.level()==level && level.getServer().isSameThread()
                && WATCHES.get(level)==this && (actor==serpent || actor==boar)
                && RoaStory.eligible(player) && live() && gate.getAsBoolean();
    }

    static void talk(ServerPlayer player, RikarisuGuard actor) {
        var watch=WATCHES.get(player.serverLevel());
        if (watch==null || !watch.available(player,actor)
                || !NpcDialogues.validSpeaker(player,actor) || NpcDialogues.reading(player)) return;
        int bit=actor.snake() ? 1 : 2;
        int read=watch.spoken.getOrDefault(player,0);
        if (JourneyLines.guard(player,actor,() -> watch.available(player,actor),actor.snake(),(read&bit)!=0))
            watch.spoken.put(player,read|bit);
    }

    void dismiss() {
        var a=serpent;
        var b=boar;
        serpent=boar=null;
        spoken.clear();
        if (a!=null) FirstFireParty.release(level,a,left.id);
        if (b!=null) FirstFireParty.release(level,b,right.id);
    }
}
