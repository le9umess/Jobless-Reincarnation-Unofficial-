package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Personal field notes. The caller samples each live creature once per second after its AI step. */
public final class WildNotes {
    private static final List<Fact> KINDS = List.of(Fact.CREATURE_SPIRAL_CARABID, Fact.CREATURE_PAX_COYOTE,
            Fact.CREATURE_GREAT_TORTOISE, Fact.CREATURE_ACID_WOLF);

    private WildNotes() {}

    static @Nullable Fact kind(ResourceLocation id) {
        if (!id.getNamespace().equals(JoblessReincarnation.MOD_ID)) return null;
        return switch (id.getPath()) {
            case "spiral_carabid" -> Fact.CREATURE_SPIRAL_CARABID;
            case "pax_coyote" -> Fact.CREATURE_PAX_COYOTE;
            case "great_tortoise" -> Fact.CREATURE_GREAT_TORTOISE;
            case "acid_wolf" -> Fact.CREATURE_ACID_WOLF;
            default -> null;
        };
    }

    public static void observe(Mob creature, @Nullable UUID threatened) {
        if (!(creature.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !level.getServer().isSameThread() || level != level.getServer().overworld()
                || !creature.isAlive() || creature.isRemoved() || level.getEntity(creature.getUUID()) != creature) return;
        var kind = kind(BuiltInRegistries.ENTITY_TYPE.getKey(creature.getType()));
        if (kind == null || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return;
        var world = DemonWorlds.identity(level).orElse(null);
        if (world == null) return;
        for (var player : level.players()) {
            boolean pursued = player.getUUID().equals(threatened);
            boolean close = player.distanceToSqr(creature) <= 16 * 16;
            if ((!close && !pursued) || !current(level, player)) continue;
            // A known attacker, or one briefly out of sight, still owns the quiet period.
            if (pursued) PlayerDiary.wildThreat(player);
            if (!close || player.getCamera() != player || player.isSleeping() || creature.isInvisibleTo(player)) continue;
            var old = player.hasData(ModAttachments.DIARY) ? player.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
            var proof = proof(world, player.getUUID(), kind);
            if (old.wildNotes().contains(proof)) continue;
            if (!NpcLoadedChunks.ready(level, new AABB(player.getEyePosition(), creature.getEyePosition()))
                    || !player.hasLineOfSight(creature)) continue;

            // Commit now, not when a toast becomes eligible. A copied page id alone is not evidence.
            var memories = new ArrayList<>(old.memoryIds());
            String id = kind.getSerializedName();
            memories.removeIf(id::equals);
            memories.add(id);
            var notes = new ArrayList<>(old.wildNotes());
            notes.add(proof);
            player.setData(ModAttachments.DIARY, new DiaryHistory(memories, old.issued(), notes));
            PlayerDiary.wildEntry(player);
        }
    }

    private static String clue(UUID world, UUID reader) { return world + "/" + reader + "/den_witness"; }

    /** A real sealed chest can teach the map hint without granting a sighting or a survey seal. */
    public static void inspectedChest(ServerPlayer player) {
        var level = player.serverLevel();
        var world = DemonWorlds.identity(level).orElse(null);
        if (world == null || !current(level,player) || level.dimension() != Level.OVERWORLD) return;
        var old = player.hasData(ModAttachments.DIARY) ? player.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
        String id = clue(world,player.getUUID());
        if (old.wildNotes().contains(id)) return;
        var notes = new ArrayList<>(old.wildNotes());
        notes.add(id);
        player.setData(ModAttachments.DIARY,new DiaryHistory(old.memoryIds(),old.issued(),notes));
        PlayerDiary.chartChanged(player);
    }

    public static boolean knowsCoyote(ServerPlayer player) {
        var level = player.serverLevel();
        if (level.dimension() != Level.OVERWORLD || !current(level,player) || !player.hasData(ModAttachments.DIARY)) return false;
        var world = DemonWorlds.identity(level).orElse(null);
        if (world == null) return false;
        var notes = player.getData(ModAttachments.DIARY).wildNotes();
        return notes.contains(clue(world,player.getUUID()))
                || notes.contains(proof(world,player.getUUID(),Fact.CREATURE_PAX_COYOTE));
    }

    private static boolean current(ServerLevel level, ServerPlayer p) {
        return p.serverLevel() == level && !p.isFakePlayer() && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && !p.isChangingDimension() && !p.wonGame && p.connection != null && p.connection.player == p
                && !p.hasDisconnected() && p.connection.isAcceptingMessages()
                && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p && level.getEntity(p.getUUID()) == p;
    }

    private static String proof(UUID world, UUID reader, Fact kind) {
        return world + "/" + reader + "/" + kind.getSerializedName();
    }

    static void addFacts(Set<Fact> facts, DiaryHistory history, UUID world, UUID reader) {
        if (history.wildNotes().isEmpty()) return;
        for (var kind : KINDS) if (history.wildNotes().contains(proof(world, reader, kind))) facts.add(kind);
    }

    /** One pending use of the existing diary announcement, scoped to the live reader session. */
    static final class Notice {
        private long quietUntil;
        private boolean pending;

        void threat(long now) { quietUntil = now + 40; }
        void entry(long now) {
            pending = true;
            // Let other members of this pack sample the reader before announcing a sighting.
            quietUntil = Math.max(quietUntil, now + 20);
        }
        void reset() { pending = false; quietUntil = 0; }
        boolean take(long now, boolean quiet, boolean hurt) {
            if (quiet) { reset(); return false; }
            if (!pending || now < quietUntil || hurt) return false;
            pending = false;
            return true;
        }
    }
}
