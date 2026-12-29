package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.MusicSchedule.Cue;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import javax.sound.sampled.AudioFormat;
import net.minecraft.Util;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.LoopingAudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.Nullable;

/** Resolve a pack's choice once. Check the first samples off-thread before fading anybody else's music. */
final class MusicTrack extends AbstractTickableSoundInstance {
    final Cue cue;
    volatile boolean started;
    // AbstractTickableSoundInstance.stopped is not volatile. Sound callbacks run on a different executor.
    private volatile boolean retired;
    volatile @Nullable Throwable failure;
    private @Nullable WeighedSoundEvents selection;
    private @Nullable CompletableFuture<AudioStream> prepared;
    private int ticks;
    private int fadeLeft;
    private static final int TIMEOUT = 100;

    MusicTrack(Cue cue) {
        super(SoundEvent.createVariableRangeEvent(id(cue)), SoundSource.MUSIC, SoundInstance.createUnseededRandom());
        this.cue = cue;
        relative = true;
        attenuation = SoundInstance.Attenuation.NONE;
        looping = cue == Cue.DUEL || cue == Cue.BATTLE;
        volume = 1.0F / cue.fadeIn();
    }

    static ResourceLocation id(Cue cue) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "music." + cue.path);
    }

    @Override
    public @Nullable WeighedSoundEvents resolve(SoundManager manager) {
        if (selection == null) selection = super.resolve(manager);
        return selection;
    }

    void prepare(Resource resource) {
        boolean repeat = looping;
        prepared = CompletableFuture.supplyAsync(() -> {
            try {
                InputStream input = resource.open();
                AudioStream decoded = null;
                try {
                    decoded = repeat ? new LoopingAudioStream(JOrbisAudioStream::new, input)
                            : new JOrbisAudioStream(input);
                    return new CheckedStream(decoded);
                } catch (IOException | RuntimeException broken) {
                    // A successfully constructed decoder owns the input, including the looping wrapper.
                    try {
                        if (decoded == null) input.close();
                        else decoded.close();
                    } catch (IOException close) {
                        broken.addSuppressed(close);
                        if (decoded != null) {
                            try {
                                input.close();
                            } catch (IOException fallback) {
                                broken.addSuppressed(fallback);
                            }
                        }
                    }
                    throw broken;
                }
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        }, Util.nonCriticalIoPool());
    }

    boolean ready() {
        if (prepared == null || !prepared.isDone()) {
            if (++ticks >= TIMEOUT) failure = new TimeoutException("Timed out preparing music");
            return false;
        }
        try {
            prepared.join();
            return true;
        } catch (CompletionException error) {
            failure = error;
            return false;
        }
    }

    /** The engine takes ownership when it assigns a streaming channel. */
    @Override
    public CompletableFuture<AudioStream> getStream(SoundBufferLibrary library, Sound chosen, boolean repeat) {
        var result = prepared;
        prepared = null;
        ticks = 0;
        return result != null ? result : CompletableFuture.failedFuture(new IOException("Stream already assigned"));
    }

    @Override
    public void tick() {
        if (!isStopped() && !started && ++ticks >= TIMEOUT) failure = new TimeoutException("Music channel did not start");
    }

    /** One step per unpaused music tick. A reversal fades back up from the current level. */
    boolean advance(Cue target) {
        if (target == cue) {
            fadeLeft = 0;
            if (started) volume = Math.min(1, volume + 1.0F / cue.fadeIn());
            return true;
        }
        return fadeOut(cue.fadeOutTo(target));
    }

    void sceneGain(float gain) {
        fadeLeft = 0;
        volume = gain;
    }

    boolean fadeOut(int duration) {
        // A queued voice that nobody has heard must not get a grace period to start on a skip.
        if (!started) return false;
        fadeLeft = fadeLeft == 0 ? duration : Math.min(fadeLeft, duration);
        volume *= (fadeLeft - 1.0F) / fadeLeft;
        return --fadeLeft > 0;
    }

    boolean retired() { return retired; }

    void retire() {
        retired = true;
        stop();
        if (prepared != null) {
            // Cancelling the future could strand an already opened file. Close even when preparation finishes late.
            prepared.thenAccept(stream -> {
                try {
                    stream.close();
                } catch (IOException error) {
                    JoblessReincarnation.LOGGER.debug("Could not close unused music stream", error);
                }
            });
            prepared = null;
        }
    }

    private final class CheckedStream implements AudioStream {
        private final AudioStream stream;
        private final ArrayDeque<ByteBuffer> primed = new ArrayDeque<>(4);

        CheckedStream(AudioStream stream) throws IOException {
            this.stream = stream;
            AudioFormat format = stream.getFormat();
            if (format.getChannels() < 1 || format.getChannels() > 2 || format.getSampleRate() < 8000
                    || format.getSampleRate() > 192000) throw new IOException("Unsupported music format");
            // Channel.attachBufferStream queues four seconds at startup. Move the entire battle
            // attack off the sound executor, not just the first second of the stream.
            int buffers = cue == Cue.BATTLE ? 4 : 1;
            for (int i = 0; i < buffers; i++) {
                var buffer = stream.read((int) format.getSampleRate() * format.getFrameSize());
                if (!buffer.hasRemaining()) throw new IOException("Music stream contains no samples");
                primed.addLast(buffer);
            }
        }

        @Override public AudioFormat getFormat() { return stream.getFormat(); }
        @Override public void close() throws IOException { stream.close(); }

        @Override
        public ByteBuffer read(int size) throws IOException {
            if (!primed.isEmpty()) return primed.removeFirst();
            try {
                return stream.read(size);
            } catch (IOException | RuntimeException broken) {
                failure = broken;
                throw new IOException("Cannot continue music stream", broken);
            }
        }
    }
}
