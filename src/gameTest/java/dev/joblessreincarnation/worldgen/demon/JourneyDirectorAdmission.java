package dev.joblessreincarnation.worldgen.demon;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

/** Fresh late visitors in a single-tick OPEN fixture. Only their own files may be created. */
public final class JourneyDirectorAdmission {
    private JourneyDirectorAdmission() {}

    @FunctionalInterface public interface Body { void run() throws Exception; }

    public static void check(ServerLevel level, DemonAtlas atlas, ServerPlayer a, ServerPlayer b, Body body)
            throws ReflectiveOperationException {
        if (!(level.getServer() instanceof GameTestServer)) throw new IllegalStateException("GameTest only");
        DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
            try {
                exercise(level, a, b, body);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Journey fixture: " + e.getMessage(), e);
            }
        });
    }

    private static void exercise(ServerLevel w, ServerPlayer a, ServerPlayer b, Body body) throws Exception {
        var opened = DemonWorlds.snapshot(w);
        var data = w.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
        var files = new ArrayList<Path>();
        for (var p : List.of(a, b)) {
            if (ChapterOrigin.read(p) != null || VoyageService.shore(opened.atlas(), p.getBoundingBox(), p.position())
                    != VoyageService.Shore.MAIN) throw new AssertionError("Expected ungrouped inland visitor");
            var village = new MigurdProgress.Store(data, opened, p.getUUID());
            files.add(data.resolve("jobless_voyage").resolve(p.getUUID()+".dat"));
            files.add(new FirstFireProgress.Store(data, opened, p.getUUID()).file());
            files.add(village.file());
            files.add(new JourneyProgress.Store(village, MigurdProgress.Access.VILLAGE).file());
        }
        for (Path path : files) {
            if (Files.isSymbolicLink(path.getParent()) || !Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
                throw new IllegalStateException("Unexpected existing test receipt");
        }
        try {
            var landing = VoyageLanding.campSpots(opened.atlas()).getFirst();
            for (var p : List.of(a, b)) {
                var intent = VoyagePass.intent(opened, p.getUUID(), null,
                        VoyagePass.Place.at(new BlockPos(167, 76, -579), 0), landing, true);
                intent.write(w, opened, null);
                intent.arrive().write(w, opened, intent);
                var fire = FirstFireProgress.read(p);
                for (var step : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                        FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                        FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED, FirstFireProgress.Step.VILLAGE))
                    fire = fire.advance(p, step);
                var v = MigurdProgress.read(p).introduce(p, MigurdProgress.Introduction.GUARANTOR);
                v = v.advance(p, MigurdProgress.Step.OVERNIGHT);
                v = v.advance(p, MigurdProgress.Step.FAREWELL);
                v.advance(p, MigurdProgress.Step.TRAVEL);
            }
            var before = new ArrayList<byte[]>();
            for (int i : List.of(0,1,2,4,5,6)) before.add(Files.readAllBytes(files.get(i)));
            body.run();
            int index = 0;
            for (int i : List.of(0,1,2,4,5,6))
                if (!java.util.Arrays.equals(before.get(index++), Files.readAllBytes(files.get(i))))
                    throw new AssertionError("Journey rewrote a voyage, first-fire or farewell receipt");
        } finally {
            for (var file : files) Files.deleteIfExists(file);
        }
    }

}
