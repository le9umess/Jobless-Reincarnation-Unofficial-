package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.diary.WildNotes;
import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.coyote.DenRound.Phase;
import dev.joblessreincarnation.music.MusicRegions;
import dev.joblessreincarnation.network.DenRingPayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import dev.joblessreincarnation.worldgen.demon.reward.DenGround;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Server owns location, enrollment and victory. Client messages are purely presentational. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class DenBattles {
    private DenBattles() {}
    private static final String PREFIX = "message.jobless_reincarnation.guard.";
    private static final Map<ServerLevel,World> WORLDS = new HashMap<>();
    // Protocol 50 carries at most 200 ticks per ring. Renew the same ring without
    // refreshing the original click or extending the 600-tick confirmation window.
    record Preview(DenGround den, long tick) {
        private static final int DURATION = 600;
        boolean active(long now) { return now >= tick && now-tick < DURATION; }
        boolean matches(DenGround site,long now) { return den.equals(site) && active(now); }
        int lease(long now) {
            return active(now) && (now-tick)%150==0 ? (int)Math.min(200,DURATION-(now-tick)) : 0;
        }
    }

    private record Marker(UUID id,BlockPos target,long end,boolean shown) {
        Marker show(ServerPlayer p) {
            // A contributor may still be on the death screen. The client discards beams on respawn.
            if (shown || !p.isAlive() || p.isRemoved() || p.connection==null || p.connection.player!=p
                    || p.hasDisconnected() || !p.connection.isAcceptingMessages()) return this;
            PacketDistributor.sendToPlayer(p,new RoaWaypointPayload(id,1,Level.OVERWORLD.location(),
                    target,Component.empty(),false,RoaWaypointPayload.Kind.STEP));
            return new Marker(id,target,end,true);
        }
    }
    private static final class World {
        final Map<UUID,Preview> previews = new HashMap<>();
        final Map<BlockPos,Fight> fights = new HashMap<>();
        final Map<UUID,Fight> players = new HashMap<>();
        final Map<UUID,Marker> markers = new HashMap<>();
        final Map<UUID,Fight> invitations = new HashMap<>();
        final Map<UUID,Long> warned = new HashMap<>();
    }

    private static final class Fight {
        final UUID id = UUID.randomUUID();
        final DenGround ground;
        final DenRound round;
        final DenBout bout;
        final Set<UUID> outside = new HashSet<>();
        final Set<UUID> down = new HashSet<>();
        boolean settled;

        Fight(ServerLevel level,DenGround ground,UUID leader,long now,boolean nearby) {
            this.ground=ground;
            round=new DenRound(leader,now,nearby);
            bout=new DenBout(level,DenBout.at(level,ground),round);
        }
    }

    /** Presentation only. Neither an invitation nor a frozen roster proves current membership. */
    public static boolean fighting(ServerPlayer player) {
        var level = player.serverLevel();
        if (!level.getServer().isSameThread()) return false;
        var world = WORLDS.get(level);
        var id = player.getUUID();
        var fight = world == null ? null : world.players.get(id);
        if (fight == null || world.fights.get(fight.ground.centre()) != fight
                || !fight.round.fighting(id, level.getGameTime())) return false;
        var state = DenBout.state(level, fight.ground.centre(), player);
        return state == DenRound.PlayerState.INSIDE || state == DenRound.PlayerState.OUTSIDE;
    }

    public static boolean mayAffect(@Nullable Entity source, Entity target) {
        return !(target instanceof PaxCoyoteEntity wolf) || wolf.watch()==null || wolf.watch().allows(wolf,source);
    }

    public static void controlled(@Nullable Entity source, Entity target) {
        if (target instanceof PaxCoyoteEntity wolf && wolf.watch()!=null && wolf.isAlive())
            wolf.watch().credit(wolf,source);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void melee(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getTarget() instanceof PaxCoyoteEntity wolf
                && wolf.watch()!=null && !mayAffect(p,wolf)) {
            denied(p,wolf);
            event.setCanceled(true);
        }
    }

    // Only explicit attempts call this. Searching for targets must not produce a chat notification.
    public static void denied(@Nullable Entity source,Entity target) {
        if (!(target instanceof PaxCoyoteEntity wolf) || wolf.watch()==null
                || !(source instanceof ServerPlayer p) || !p.isAlive() || p.isFakePlayer() || p.isSpectator()
                || p.level()!=wolf.level() || p.hasDisconnected() || !wolf.watch().live(wolf)) return;
        World world=WORLDS.get(p.serverLevel());
        if (world==null || !world.fights.containsKey(wolf.watch().centre())) return;
        Fight joined=world.players.get(p.getUUID());
        if (joined!=null && joined.bout==wolf.watch()) return;
        long now=p.serverLevel().getGameTime();
        if (now<world.warned.getOrDefault(p.getUUID(),0L)) return;
        world.warned.put(p.getUUID(),now+60);
        notice(p,"not_enrolled",true);
    }

    static Component materials(List<ItemStack> received) {
        var list=Component.empty();
        boolean first=true;
        for (var stack:received) {
            if (stack.isEmpty()) continue;
            if (!first) list.append(Component.translatable(PREFIX+"reward_separator"));
            list.append(Component.translatable(PREFIX+"reward_entry",stack.getHoverName(),stack.getCount()));
            first=false;
        }
        return list;
    }

    private static void notice(ServerPlayer player,String id,boolean action,Object... args) {
        player.displayClientMessage(Component.translatable(PREFIX+id,args),action);
    }

    private static void ring(ServerPlayer player,BlockPos centre,int ticks) {
        if (player.connection != null && player.connection.isAcceptingMessages() && !player.hasDisconnected())
            PacketDistributor.sendToPlayer(player,new DenRingPayload(centre,ticks));
    }

    private static void beacon(ServerPlayer p,World world,BlockPos target) {
        // STEP uses the existing 400-tick foot-tile beam and intentionally has no top HUD.
        var marker=new Marker(UUID.randomUUID(),target.immutable(),p.serverLevel().getGameTime()+400,false);
        world.markers.put(p.getUUID(),marker.show(p));
    }

    /** A temporary personal marker takes precedence over general journey directions. */
    public static boolean showingMarker(ServerPlayer p) {
        var world=WORLDS.get(p.serverLevel());
        var marker=world==null ? null : world.markers.get(p.getUUID());
        return marker!=null && marker.shown() && p.serverLevel().getGameTime()<marker.end();
    }

    private static void clearBeacon(ServerPlayer p,World world) {
        var marker = world.markers.remove(p.getUUID());
        if (marker != null && marker.shown() && p.connection!=null && p.connection.player==p
                && !p.hasDisconnected() && p.connection.isAcceptingMessages())
            PacketDistributor.sendToPlayer(p,new RoaWaypointPayload(marker.id(),2,
                Level.OVERWORLD.location(),BlockPos.ZERO,Component.empty(),true,RoaWaypointPayload.Kind.STEP));
    }

    static boolean validInteraction(ServerPlayer p, BlockPos target) {
        var level=p.serverLevel();
        return level.getServer().isSameThread() && level.dimension()==Level.OVERWORLD
                && p.isAlive() && !p.isSpectator() && !p.isFakePlayer() && !p.isRemoved()
                && p.connection!=null && p.connection.player==p && !p.hasDisconnected()
                && p.connection.isAcceptingMessages() && p.getCamera()==p && !p.isChangingDimension()
                && level.getEntity(p.getUUID())==p && level.getServer().getPlayerList().getPlayer(p.getUUID())==p
                && p.containerMenu==p.inventoryMenu && p.canInteractWithBlock(target,0) && level.mayInteract(p,target);
    }

    /** Invoked only after server-side outline and reach checks at an original box. */
    public static void chest(ServerPlayer p,DenGround den) {
        var level=p.serverLevel();
        if (!validInteraction(p,den.chest()) || !den.authentic(level)) return;
        WildNotes.inspectedChest(p);
        var grant=DenRewards.collect(p,den);
        switch (grant.result()) {
            case FULL -> notice(p,"full",false);
            case UNAVAILABLE -> notice(p,"record_unavailable",false);
            case RECEIVED -> {
                den.releaseClasp(level,true);
                World world=WORLDS.get(level);
                if (world!=null) clearBeacon(p,world);
                notice(p,"received",false,materials(grant.contents()));
            }
            case EMPTY -> {
                if (!DenRewards.won(level,p.getUUID(),den.chest())) {
                    beacon(p,WORLDS.computeIfAbsent(level,k -> new World()),den.lookout().above());
                    notice(p,"challenge_required",false);
                } else {
                    den.releaseClasp(level,false);
                    notice(p,"empty",true);
                }
            }
        }
    }

    /** Suppress the discovery hint as soon as the player has more specific guidance. Read-only. */
    public static boolean canPrompt(ServerPlayer p,DenGround den) {
        var level=p.serverLevel();
        if (!level.getServer().isSameThread() || level.getDifficulty()==Difficulty.PEACEFUL
                || !StoneTreantSpawns.traveler(p)) return false;
        var world=WORLDS.get(level);
        if (world!=null) {
            var id=p.getUUID();
            if (world.players.containsKey(id) || world.invitations.containsKey(id)
                    || world.fights.containsKey(den.centre())) return false;
            var shown=world.previews.get(id);
            if (shown!=null && shown.matches(den,level.getGameTime()))
                return false;
        }
        return DenRewards.canPrompt(level,den);
    }

    private static void invite(ServerPlayer host,World world,Fight fight,long now) {
        var den=fight.ground;
        for (var other:host.serverLevel().players()) {
            var id=other.getUUID();
            if (host==other || world.players.containsKey(id) || world.invitations.containsKey(id)
                    || !DenRound.withinGatherRange(other.distanceToSqr(den.lookout().getCenter()))
                    || !StoneTreantSpawns.traveler(other)) continue;
            world.previews.remove(id);
            world.invitations.put(id,fight);
            int ticks=(int)(fight.round.deadline()-now);
            notice(other,"invited",false,host.getDisplayName(),(ticks+19)/20);
            ring(other,den.centre(),ticks);
            beacon(other,world,den.lookout().above());
        }
    }

    private static void retireInvites(ServerLevel level,World world,Fight fight) {
        for (UUID id:List.copyOf(world.invitations.keySet())) {
            if (!world.invitations.remove(id,fight)) continue;
            var other=find(level,id);
            if (other==null || other.serverLevel()!=level) continue;
            ring(other,fight.ground.centre(),0);
            var marker=world.markers.get(id);
            if (marker!=null && marker.target().equals(fight.ground.lookout().above())) clearBeacon(other,world);
        }
    }

    public static void inspect(ServerPlayer p, DenGround den) {
        var level=p.serverLevel();
        if (!p.getMainHandItem().isEmpty() || !validInteraction(p,den.lookout()) || !den.authentic(level)) return;
        var world=WORLDS.computeIfAbsent(level,k -> new World());
        var owner=p.getUUID();
        var centre=den.centre();
        long now=level.getGameTime();
        clearBeacon(p,world);
        var enrolled=world.players.get(owner);
        if (p.isShiftKeyDown()) {
            world.previews.remove(owner);
            world.invitations.remove(owner);
            if (enrolled!=null && !enrolled.ground.equals(den)) { notice(p,"busy",true); return; }
            if (enrolled!=null) {
                leave(p,world);
                notice(p,"withdrawn",true);
            } else ring(p,centre,0);
            return;
        }
        if (level.getDifficulty()==Difficulty.PEACEFUL) { notice(p,"peaceful",false); return; }
        if (!StoneTreantSpawns.traveler(p)) { notice(p,"ineligible",true); return; }
        var existing=world.fights.get(centre);
        if (enrolled!=null && enrolled!=existing) { notice(p,"busy",true); return; }
        if (existing!=null && existing.round.phase()!=Phase.GATHERING) { notice(p,"running",true); return; }
        int minutes=DenRewards.cooldown(level,den);
        if (minutes < 0) { notice(p,"record_unavailable",false); return; }
        if (minutes > 0) { notice(p,"cooldown",true,minutes); return; }
        if (enrolled!=null) { countdown(p,enrolled,now); return; }
        enrollOrPreview(p,den,world,existing,now);
    }

    private static void enrollOrPreview(ServerPlayer p,DenGround den,World world,@Nullable Fight existing,long now) {
        var level=p.serverLevel();
        var owner=p.getUUID();
        var centre=den.centre();
        var shown=world.previews.get(owner);
        boolean invited = existing!=null && world.invitations.get(owner)==existing && now<existing.round.deadline();
        if (!invited) {
            if (shown==null || !shown.matches(den,now)) {
                var preview=new Preview(den,now);
                world.previews.put(owner,preview);
                ring(p,centre,preview.lease(now));
                notice(p,"preview",false);
                return;
            }
            if (now-shown.tick()<4) return;
        }
        world.previews.remove(owner);
        boolean nearby=level.players().stream().anyMatch(other->other!=p && other.isAlive()
                && !other.isRemoved() && !other.isFakePlayer()
                && DenRound.withinGatherRange(other.distanceToSqr(den.lookout().getCenter())));
        var fight=existing==null ? new Fight(level,den,owner,now,nearby) : existing;
        if (!fight.ground.equals(den) || !fight.round.confirm(owner,now,DenBout.state(level,centre,p))) {
            notice(p,"unavailable",true);
            return;
        }
        world.fights.put(centre,fight);
        world.invitations.remove(owner);
        world.players.put(owner,fight);
        if (existing==null && nearby) invite(p,world,fight,now);
        ring(p,centre,60);
        notice(p,"joined",false);
        countdown(p,fight,now);
    }

    private static void countdown(ServerPlayer p, Fight fight,long now) {
        long remaining=fight.round.deadline()-now;
        if (remaining>0) notice(p,"gathering",true,(remaining+19)/20,fight.round.participants().size());
    }

    private static @Nullable ServerPlayer find(ServerLevel level, UUID id) {
        return level.getServer().getPlayerList().getPlayer(id);
    }

    private static void leave(ServerPlayer p,World world) {
        UUID id=p.getUUID();
        world.previews.remove(id);
        var invited=world.invitations.remove(id);
        if (invited!=null && p.level().dimension()==Level.OVERWORLD && !p.hasDisconnected()) {
            ring(p,invited.ground.centre(),0);
            clearBeacon(p,world);
        }
        world.markers.remove(id);
        var fight=world.players.remove(id);
        if (fight==null) return;
        fight.round.withdraw(id);
        fight.outside.remove(id);
        MusicRegions.battleChanged(p);
        ring(p,fight.ground.centre(),0);
        if (fight.round.phase()==Phase.GATHERING && fight.round.participants().isEmpty()) fight.round.abort();
    }

    private static void detach(Entity entity) {
        if (!(entity instanceof ServerPlayer p)) return;
        World world=WORLDS.get(p.serverLevel().getServer().overworld());
        if (world!=null) leave(p,world);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { detach(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { detach(e.getEntity()); }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) {
        if (!e.isCanceled() && (e.getNewGameMode()==GameType.CREATIVE || e.getNewGameMode()==GameType.SPECTATOR))
            detach(e.getEntity());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void died(LivingDeathEvent e) {
        if (e.isCanceled() || !(e.getEntity() instanceof ServerPlayer p)) return;
        var world=WORLDS.get(p.serverLevel());
        if (world==null) return;
        UUID id=p.getUUID();
        world.previews.remove(id);
        world.invitations.remove(id);
        world.markers.remove(id);
        var fight=world.players.get(id);
        if (fight==null) return;
        var gathering=fight.round.phase()==Phase.GATHERING;
        boolean eliminated=fight.round.playerDied(id,p.serverLevel().getGameTime());
        MusicRegions.battleChanged(p);
        if (!eliminated) return;
        ring(p,fight.ground.centre(),0);
        if (gathering) world.players.remove(id);
        else {
            fight.down.add(id);
            notice(p,"eliminated",false);
        }
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        var world=WORLDS.remove(level);
        if (world==null) return;
        for (var id : world.players.keySet()) {
            var player=find(level,id);
            if (player!=null && player.serverLevel()==level) MusicRegions.battleChanged(player);
        }
        for (var fight : world.fights.values()) fight.bout.close();
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        var world=WORLDS.get(level);
        if (world==null) return;
        long now=level.getGameTime();
        if (!world.previews.isEmpty()) refreshPreviews(level,world,now);
        if (now%40==0) world.warned.values().removeIf(end -> now>=end);
        for (UUID id:List.copyOf(world.markers.keySet())) {
            var marker=world.markers.get(id);
            if (marker==null || (marker.shown() && now<marker.end())) continue;
            var p=find(level,id);
            if (p==null || p.serverLevel()!=level) world.markers.remove(id);
            else if (now>=marker.end()) clearBeacon(p,world);
            else world.markers.put(id,marker.show(p));
        }
        for (var fight : List.copyOf(world.fights.values())) {
            try { progress(level,world,fight,now); }
            catch (RuntimeException failure) {
                JoblessReincarnation.LOGGER.error("Aborted coyote den {} after encounter error",fight.id,failure);
                finish(level,world,fight);
            }
        }
        if (world.fights.isEmpty() && world.markers.isEmpty() && world.previews.isEmpty()
                && world.warned.isEmpty()) WORLDS.remove(level);
    }

    private static void refreshPreviews(ServerLevel level,World world,long now) {
        var it=world.previews.entrySet().iterator();
        while (it.hasNext()) {
            var entry=it.next();
            var preview=entry.getValue();
            if (!preview.active(now)) { it.remove(); continue; }
            int ticks=preview.lease(now);
            if (ticks==0 || now==preview.tick()) continue;
            var id=entry.getKey();
            var den=preview.den();
            var p=find(level,id);
            // Preview is for walking around the ring. A refresh need not be within
            // right-click range; inspect() still requires actual reach and the original tile.
            if (p==null || p.serverLevel()!=level || world.players.containsKey(id) || world.invitations.containsKey(id)
                    || world.fights.containsKey(den.centre()) || level.getDifficulty()==Difficulty.PEACEFUL
                    || !StoneTreantSpawns.traveler(p) || !DenRound.withinGatherRange(p.distanceToSqr(den.lookout().getCenter()))
                    || !den.authentic(level) || !DenRewards.canPrompt(level,den)) {
                it.remove();
                continue;
            }
            ring(p,den.centre(),ticks);
        }
    }

    private static void progress(ServerLevel level,World world,Fight fight,long now) {
        var round=fight.round;
        var previous=round.phase();
        var actions=fight.bout.step(now);
        var phase=round.phase();
        if (previous==Phase.GATHERING && phase!=Phase.GATHERING) retireInvites(level,world,fight);
        for (var id : actions.warnOutside()) {
            fight.outside.add(id);
            var p=find(level,id);
            if (p!=null) notice(p,"outside",false);
        }
        for (var id : actions.exited()) {
            var p=find(level,id);
            if (world.players.remove(id,fight) && p!=null) {
                MusicRegions.battleChanged(p);
                ring(p,fight.ground.centre(),0);
                notice(p,"forfeit",true);
            }
        }
        // The lock can drop players who left between confirmation and the actual spawn.
        for (var id : List.copyOf(world.players.keySet())) {
            if (world.players.get(id)!=fight) continue;
            var p=find(level,id);
            if (!round.participants().contains(id)) {
                world.players.remove(id,fight);
                if (p!=null) { ring(p,fight.ground.centre(),0); notice(p,"forfeit",true); }
                continue;
            }
            if (p==null || fight.down.contains(id)) continue;
            if (fight.outside.contains(id) && fight.bout.participant(p)) {
                fight.outside.remove(id);
                notice(p,"returned",true);
            }
            if (actions.warnUnreachable()) notice(p,"stranded",false);
            if (phase==Phase.FIGHTING && (previous==Phase.GATHERING || !p.isAlive()))
                MusicRegions.battleChanged(p);
            if (phase==Phase.FIGHTING && previous==Phase.GATHERING) notice(p,"started",false,round.wolfCount());
            if (now%20==0) {
                if (phase==Phase.GATHERING) countdown(p,fight,now);
                if (phase==Phase.GATHERING || phase==Phase.FIGHTING) ring(p,fight.ground.centre(),60);
            }
        }
        if (phase==Phase.FIGHTING || phase==Phase.GATHERING) return;
        if (phase==Phase.WON && !fight.settled) {
            fight.settled=true;
            var winners=round.winners();
            var first=DenRewards.win(level,fight.ground,fight.id,winners);
            if (first!=null && !winners.isEmpty() && fight.ground.releaseClasp(level,false))
                level.playSound(null,fight.ground.chest(),net.minecraft.sounds.SoundEvents.IRON_TRAPDOOR_OPEN,
                        net.minecraft.sounds.SoundSource.BLOCKS,.65F,1.25F);
            for (UUID id : round.participants()) {
                if (world.players.get(id)!=fight) continue;
                var p=find(level,id);
                if (p==null) continue;
                if (first==null) notice(p,"record_unavailable",false);
                else if (!winners.contains(id)) notice(p,"no_credit",false);
                else {
                    if (first.contains(id) && p.isAlive()) RuinWorkbench.syncBook(p);
                    notice(p,first.contains(id) ? "first_win":"repeat_win",false);
                    beacon(p,world,fight.ground.chest().above());
                    if (p.isAlive()) PlayerDiary.chartChanged(p);
                }
            }
        } else for (var id : round.participants()) {
            var p=find(level,id);
            if (world.players.get(id)==fight && p!=null)
                notice(p,previous==Phase.GATHERING ? "unavailable" : "failed",false);
        }
        finish(level,world,fight);
    }

    private static void finish(ServerLevel level,World world,Fight fight) {
        world.fights.remove(fight.ground.centre(),fight);
        retireInvites(level,world,fight);
        fight.bout.close();
        for (var id : List.copyOf(world.players.keySet())) {
            if (!world.players.remove(id,fight)) continue;
            var player=find(level,id);
            if (player!=null) {
                MusicRegions.battleChanged(player);
                ring(player,fight.ground.centre(),0);
            }
        }
    }
}
