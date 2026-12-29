package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.HudConfig;
import dev.joblessreincarnation.client.boss.ClientBossBars;
import dev.joblessreincarnation.client.music.MusicSchedule.Cue;
import dev.joblessreincarnation.client.music.MusicSchedule.Plan;
import dev.joblessreincarnation.client.turn.TurningPointClient;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModAttachments;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.Connection;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.SelectMusicEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;
import net.neoforged.neoforge.client.event.sound.SoundEngineLoadEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

/** One listener per game, driven by the unpaused vanilla music selector. Never stop a whole sound category. */
public final class RegionMusicClient {
    private static final RegionMusicClient INSTANCE = new RegionMusicClient();
    private final VanillaMusicFade fade = new VanillaMusicFade();
    private final EnumSet<Cue> unavailable = EnumSet.noneOf(Cue.class);
    private final Set<SoundInstance> records = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean reloaded;
    private MusicSchedule schedule = new MusicSchedule();
    private @Nullable LocalPlayer listener;
    private @Nullable MusicTrack playing;
    private @Nullable MusicTrack queued;
    // Solo can wait at the question with a normal area decode already in flight.
    private @Nullable MusicTrack battle;
    private final FarewellCurtain farewell = new FarewellCurtain();
    private @Nullable SoundInstance fading;
    private float vanillaGain = 1;
    private boolean owns;
    private boolean discInterlude;
    private Cue retryCue = Cue.VANILLA;
    private int retryTicks;

    private RegionMusicClient() {}

    public static void register(IEventBus bus) {
        bus.addListener(INSTANCE::onEngineLoad);
        var events = NeoForge.EVENT_BUS;
        events.addListener(EventPriority.LOWEST, true, INSTANCE::select);
        events.addListener(EventPriority.LOWEST, INSTANCE::record);
        events.addListener(RegionMusicClient::channelStarted);
        events.addListener(INSTANCE::unload);
        events.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> INSTANCE.reset(Minecraft.getInstance(), true));
        events.addListener((ClientPlayerNetworkEvent.Clone event) -> INSTANCE.reset(Minecraft.getInstance(), false));
    }

    private void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide() && listener != null && event.getLevel() == listener.level()) {
            reset(Minecraft.getInstance(), true);
        }
    }

    public static void narration(Connection source, NpcDialoguePayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != source || !source.isConnected()
                || mc.player == null || mc.level == null || mc.level != mc.player.level()
                || !mc.level.dimension().location().equals(packet.dimension())) return;
        if (FarewellCurtain.knockout(packet)) INSTANCE.farewell.start(mc.player, mc.level.getGameTime());
    }

    private void onEngineLoad(SoundEngineLoadEvent event) {
        fade.onEngineLoad(event);
        reloaded = true;
    }

    // The sound executor can fire this after a cancellation. Touch only that specific instance.
    private static void channelStarted(PlayStreamingSourceEvent event) {
        if (event.getSound() instanceof MusicTrack track) {
            track.started = true;
            if (track.retired() || track.isStopped()) event.getChannel().stop();
        }
    }

    private void record(PlaySoundEvent event) {
        var sound = event.getSound();
        if (sound != null && sound.getSource() == SoundSource.RECORDS && Minecraft.getInstance().isSameThread()) {
            records.add(sound);
        }
    }

    private boolean audibleDisc(Minecraft mc) {
        if (records.isEmpty()) return false;
        if (mc.options.getSoundSourceVolume(SoundSource.RECORDS) <= 0) records.clear();
        records.removeIf(song -> !mc.getSoundManager().isActive(song) || fade.missingChannel(song));
        for (var song : records) {
            var resolved = song.getSound();
            if (resolved == null) continue;
            double range = Math.max(1, song.getVolume()) * resolved.getAttenuationDistance();
            if (song.isRelative() || mc.player.distanceToSqr(song.getX(), song.getY(), song.getZ()) < range * range) return true;
        }
        return false;
    }

    private void select(SelectMusicEvent event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (reloaded) {
            reloaded = false;
            unavailable.clear();
            // A resource reload changes channels, not the timeline of a live blackout.
            yieldToVanilla(mc);
            records.clear();
            discInterlude = false;
            retryTicks = 0;
            schedule = new MusicSchedule();
        }
        if (player == null || mc.level == null || mc.level.dimension() != Level.OVERWORLD
                || mc.getConnection() == null || !player.isAlive() || player.isRemoved() || player.isSpectator()) {
            if (listener != null || owns) reset(mc, mc.level == null || mc.level.dimension() != Level.OVERWORLD);
            else farewell.clear();
            return;
        }
        if (listener != player) {
            if (listener != null) reset(mc, listener.level() != player.level());
            listener = player;
        }

        // Discard ended/muted records even while the player's mod setting is off.
        boolean disc = audibleDisc(mc);
        Byte hint = player.getExistingDataOrNull(ModAttachments.MUSIC_REGION);
        boolean fighting = hint != null && MusicRegion.battle(hint);
        var scene = TurningPointClient.music();
        if (farewell.active(player, mc.level.getGameTime()) && scene == SceneMusic.NORMAL) scene = SceneMusic.BLACKOUT;
        boolean presenting = scene.mode() != SceneMusic.Mode.NORMAL && scene.mode() != SceneMusic.Mode.PRELOAD;
        var selected = event.getOriginalMusic().getEvent().value().getLocation();
        boolean ordinary = !event.isCanceled() && event.getMusic() == event.getOriginalMusic()
                && (presenting || fighting ? VanillaMusicFade.duringScene(selected) : VanillaMusicFade.ordinary(selected));
        boolean enabled = ordinary && HudConfig.BACKGROUND_MUSIC.get()
                && mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0
                && mc.options.getSoundSourceVolume(SoundSource.MUSIC) > 0;
        if (!enabled || disc && !presenting) {
            // Do not stop a record, an existing vanilla song or a different mod's selection.
            discInterlude = enabled && disc && (owns || discInterlude) && event.getPlayingMusic() == null;
            if (discInterlude) event.setMusic(null);
            yieldToVanilla(mc);
            schedule.suspend();
            return;
        }
        discInterlude = false;
        var region = hint == null ? MusicRegion.NONE : MusicRegion.area(hint);
        Plan plan = schedule.step(region, ClientBossBars.localPractice(player), fighting, scene);
        if (retryTicks > 0) --retryTicks;
        if (plan.exclusive()) {
            present(mc, event, plan, scene.mode() == SceneMusic.Mode.OUTSIDE, disc);
            return;
        }
        prefetch(mc, plan.prepareBattle());
        Cue wanted = plan.cue();
        var manager = mc.getSoundManager();
        if (playing != null) {
            if (playing.failure != null) {
                fail(playing);
                yieldToVanilla(mc);
                return;
            }
            if (fade.missingChannel(playing) && manager.isActive(playing)) {
                // A muted category can leave just a stale delete timestamp. It never finished the song.
                stopPlaying(manager);
            } else if (!manager.isActive(playing)) {
                if (playing.started && playing.cue != Cue.DUEL && playing.cue != Cue.BATTLE) {
                    schedule.completed(playing.cue);
                    if (wanted == playing.cue) wanted = Cue.REST;
                } else if (wanted == playing.cue) {
                    defer(wanted);
                }
                stopPlaying(manager);
            }
        }
        if (retryTicks > 0 && wanted == retryCue) wanted = Cue.VANILLA;
        if (unavailable.contains(wanted)) wanted = Cue.VANILLA;
        if (queued != null && queued.cue != wanted) discardQueue();

        var current = event.getPlayingMusic();
        // Replacing a confirmed orphan is safe only after our own track has been decoded.
        boolean orphan = current != null && wanted.isTrack() && fade.staleMusic(current);
        if (current != null && !orphan && (!wanted.isTrack() || !fade.allows(current))) {
            // A solo question can keep its prepared attack while ordinary music continues.
            releaseFade(true);
            stopPlaying(manager);
            discardQueue();
            owns = false;
            return;
        }
        if (current == null && fading != null) releaseFade(false);

        // Ending a real battle is independent of how long a replacement area stream takes to decode.
        boolean leavingBattle = playing != null && playing.cue == Cue.BATTLE;
        if (leavingBattle && !playing.advance(wanted)) stopPlaying(manager);
        if (wanted.isTrack() && (playing == null || playing.cue != wanted)) {
            if (queued == null) queued = prepare(mc, wanted);
            if (queued == null) {
                wanted = Cue.VANILLA;
            } else if (!queued.ready()) {
                if (queued.failure != null) {
                    fail(queued);
                    discardQueue();
                    wanted = Cue.VANILLA;
                } else {
                    if (owns && current == null) event.setMusic(null);
                    return;
                }
            }
        }

        if (current != null) {
            if (!wanted.isTrack()) {
                releaseFade(true);
                return;
            }
            if (!orphan && !fadeVanilla(current, Cue.VANILLA.fadeOutTo(wanted))) return;
        }
        if (playing != null) {
            if (leavingBattle || playing.advance(wanted)) {
                event.setMusic(null);
                return;
            }
            stopPlaying(manager);
        }
        if (queued != null) {
            playing = queued;
            queued = null;
            manager.play(playing);
            if (!manager.isActive(playing)) {
                // A channel shortage or PlaySoundEvent veto is temporary, unlike a corrupt resource.
                defer(wanted);
                yieldToVanilla(mc);
                return;
            }
            owns = true;
        } else if (wanted == Cue.VANILLA && !schedule.settling()) {
            owns = false;
        }
        if (owns) {
            releaseFade(false);
            event.setMusic(null);
        }
    }

    /** Unlike area handoffs, a cinematic owns the rests even if a resource pack removed the battle cue. */
    private void present(Minecraft mc, SelectMusicEvent event, Plan plan, boolean timed, boolean disc) {
        discardQueue();
        var manager = mc.getSoundManager();
        var current = event.getPlayingMusic();
        if (current != null && !VanillaMusicFade.ordinary(current)) {
            yieldToVanilla(mc);
            return;
        }

        if (playing != null && (playing.failure != null || !manager.isActive(playing) || fade.missingChannel(playing))) {
            if (playing.failure != null) fail(playing);
            else if (playing.cue == Cue.BATTLE && !manager.isActive(playing)) defer(Cue.BATTLE);
            stopPlaying(manager);
        }
        boolean play = plan.cue() == Cue.BATTLE && !disc;
        boolean keep = play && playing != null && playing.cue == Cue.BATTLE;
        boolean ready = prefetch(mc, !disc && plan.prepareBattle() && !keep);
        if (playing != null && !keep && !playing.fadeOut(plan.fadeTicks())) stopPlaying(manager);
        if (current != null && !fade.staleMusic(current) && fade.allows(current)
                && !fadeVanilla(current, plan.fadeTicks())) return;

        // Setting null silences exactly MusicManager's instance, not the entire MUSIC bus.
        event.setMusic(null);
        releaseFade(false);
        owns = true;
        if (!play) return;
        if (keep) {
            if (timed) playing.sceneGain(plan.gain());
            else playing.advance(Cue.BATTLE);
        } else if (playing == null && ready) {
            playing = battle;
            battle = null;
            if (timed) playing.sceneGain(plan.gain());
            manager.play(playing);
            if (!manager.isActive(playing)) {
                defer(Cue.BATTLE);
                stopPlaying(manager);
            }
        }
    }

    private boolean prefetch(Minecraft mc, boolean wanted) {
        if (!wanted || unavailable.contains(Cue.BATTLE) || retryTicks > 0 && retryCue == Cue.BATTLE) {
            discardBattle();
            return false;
        }
        if (battle == null) battle = prepare(mc, Cue.BATTLE);
        if (battle == null) return false;
        if (battle.ready()) return true;
        if (battle.failure != null) {
            fail(battle);
            discardBattle();
        }
        return false;
    }

    private void discardBattle() {
        if (battle != null) battle.retire();
        battle = null;
    }

    private boolean fadeVanilla(SoundInstance current, int ticks) {
        fading = current;
        vanillaGain = Math.max(0, vanillaGain - 1.0F / ticks);
        if (vanillaGain < 0.00001F) vanillaGain = 0;
        if (!fade.apply(current, vanillaGain)) {
            releaseFade(true);
            return false;
        }
        return vanillaGain == 0;
    }

    private @Nullable MusicTrack prepare(Minecraft mc, Cue cue) {
        var track = new MusicTrack(cue);
        var event = track.resolve(mc.getSoundManager());
        if (event == null || event.getWeight() <= 0 || track.getSound() == SoundManager.EMPTY_SOUND
                || track.getSound() == SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            if (unavailable.add(cue)) JoblessReincarnation.LOGGER.debug("No music supplied for {}", track.getLocation());
            return null;
        }
        if (!track.getSound().shouldStream()) {
            if (unavailable.add(cue)) JoblessReincarnation.LOGGER.warn("Skipping {}. Set stream to true in sounds.json.", track.getLocation());
            return null;
        }
        var resource = mc.getResourceManager().getResource(track.getSound().getPath());
        if (resource.isEmpty()) {
            if (unavailable.add(cue)) JoblessReincarnation.LOGGER.debug("No music file at {}", track.getSound().getPath());
            return null;
        }
        track.prepare(resource.get());
        return track;
    }

    private void defer(Cue cue) {
        retryCue = cue;
        retryTicks = 100;
    }

    private void fail(MusicTrack track) {
        if (track.failure instanceof TimeoutException) {
            defer(track.cue);
            JoblessReincarnation.LOGGER.debug("Delaying {} after music start timed out", track.getLocation());
        } else if (unavailable.add(track.cue)) {
            JoblessReincarnation.LOGGER.warn("Cannot play {}. Skipping it until sound reload.", track.getLocation(), track.failure);
        }
    }

    private void releaseFade(boolean restore) {
        fade.release(restore);
        fading = null;
        vanillaGain = 1;
    }

    private void discardQueue() {
        if (queued != null) queued.retire();
        queued = null;
    }

    private void stopPlaying(SoundManager manager) {
        if (playing == null) return;
        playing.retire();
        manager.stop(playing);
        playing = null;
    }

    private void yieldToVanilla(Minecraft mc) {
        releaseFade(true);
        stopPlaying(mc.getSoundManager());
        discardQueue();
        discardBattle();
        owns = false;
    }

    private void reset(Minecraft mc, boolean clearRecords) {
        yieldToVanilla(mc);
        listener = null;
        farewell.clear();
        if (clearRecords) records.clear();
        retryTicks = 0;
        discInterlude = false;
        schedule = new MusicSchedule();
    }
}
