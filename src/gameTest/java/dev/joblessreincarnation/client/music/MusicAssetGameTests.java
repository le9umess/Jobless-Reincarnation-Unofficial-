package dev.joblessreincarnation.client.music;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Reads the packaged declaration and Vorbis identification packets on the dedicated server. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MusicAssetGameTests {
    @GameTest(template = "empty")
    public static void packagedMusicUsesFiveSeparateStreamedVorbisTracks(GameTestHelper h) throws IOException {
        JsonObject sounds;
        try (var input = new InputStreamReader(open("/assets/" + JoblessReincarnation.MOD_ID + "/sounds.json"),
                StandardCharsets.UTF_8.newDecoder())) {
            sounds = JsonParser.parseReader(input).getAsJsonObject();
        }

        var music = sounds.entrySet().stream().filter(e -> e.getKey().startsWith("music.")).toList();
        require(music.size() == 5 && sounds.has("music.battle") && sounds.has("music.sparring_duel"),
                "Five music events include separate battle and practice entries");
        for (var cue : MusicSchedule.Cue.values()) {
            if (cue.isTrack()) require(sounds.has("music." + cue.path), "No event for " + cue);
        }
        var files = new HashSet<ResourceLocation>();
        for (var entry : music) {
            String event = entry.getKey();
            var definitions = entry.getValue().getAsJsonObject().getAsJsonArray("sounds");
            require(definitions.size() == 1 && definitions.get(0).isJsonObject(),
                    event + " must select one sound file");
            var file = definitions.get(0).getAsJsonObject();
            require(!file.has("type") || "file".equals(file.get("type").getAsString()), event + " must select a file");
            require(flag(file, "stream", event) && !flag(file, "preload", event),
                    event + " must stream without preload");
            var name = ResourceLocation.parse(file.get("name").getAsString());
            require(JoblessReincarnation.MOD_ID.equals(name.getNamespace())
                    && name.getPath().equals("music/" + event.substring("music.".length())),
                    event + " must name its matching music file");
            require(files.add(name), event + " must use its own sound resource");
            String path = "/assets/" + name.getNamespace() + "/sounds/" + name.getPath() + ".ogg";
            try (var ogg = open(path)) {
                checkVorbisHeader(ogg, event);
            }
        }
        h.succeed();
    }

    private static boolean flag(JsonObject file, String key, String event) {
        var value = file.get(key);
        if (value == null) return false;
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean(), event + " has an invalid " + key);
        return value.getAsBoolean();
    }

    private static void checkVorbisHeader(InputStream input, String event) throws IOException {
        byte[] header = input.readNBytes(27);
        require(header.length == 27 && "OggS".equals(new String(header, 0, 4, StandardCharsets.US_ASCII))
                && header[4] == 0 && (header[5] & 3) == 2, event + " needs the first page of an Ogg stream");

        int segments = Byte.toUnsignedInt(header[26]);
        byte[] laces = input.readNBytes(segments);
        require(laces.length == segments && segments > 0 && Byte.toUnsignedInt(laces[0]) == 30,
                event + " needs a Vorbis identification packet");
        byte[] identification = input.readNBytes(30);
        var fields = ByteBuffer.wrap(identification).order(ByteOrder.LITTLE_ENDIAN);
        require(identification.length == 30 && identification[0] == 1
                && "vorbis".equals(new String(identification, 1, 6, StandardCharsets.US_ASCII))
                && fields.getInt(7) == 0 && identification[11] == 2 && fields.getInt(12) == 48_000
                && (identification[29] & 1) == 1, event + " must be 48 kHz stereo Vorbis");
    }

    private static InputStream open(String path) throws IOException {
        var source = MusicAssetGameTests.class.getResourceAsStream(path);
        if (source == null) throw new IOException("Missing packaged music resource " + path);
        return source;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private MusicAssetGameTests() {}
}
