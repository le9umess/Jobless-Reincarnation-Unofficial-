package dev.joblessreincarnation.npc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.IOUtilities;

/** Durable horse identity and return obligation. A loaded obligation is always a return, never a replay of the show. */
final class ExcursionTravelData extends SavedData {
    static final String NAME = "jobless_excursion_travel";
    static final Factory<ExcursionTravelData> FACTORY = new Factory<>(ExcursionTravelData::new, ExcursionTravelData::load);
    record Step(BlockPos teacher, BlockPos horse) {}
    UUID village, horse, teacher, session, student;
    final GraduationAssistNotices.Mail assistMail = new GraduationAssistNotices.Mail();
    @Nullable RescueBreak outboundBreak, returnBreak;
    @Nullable HorseBreak shelterHorseBreak;
    boolean returnAssisted, repairFromCompleted;
    final List<Step> previousReturnLandings = new ArrayList<>();
    @Nullable CompletedRescue completedRescue;
    long lastCompletionLookupTick = Long.MIN_VALUE;
    BlockPos pasture, home;
    GlobalPos horseLast, teacherLast;
    long respawnDay = Long.MAX_VALUE;
    boolean horseHome, teacherLost, tripHorseLost;
    int returnTicks, rest;
    long nextProbeAt;
    int teacherStep = -2, horseStep = -2; // -2 uninitialized on restart; -1 has reached the village.
    final List<Step> trail = new ArrayList<>();
    final List<BlockPos> yardRoad = new ArrayList<>();
    @Nullable private CompoundTag unreadable;

    /** Source and destination of the two original Overworld actors. The gap is never a walking sample. */
    record RescueBreak(Vec3 teacherFrom, Vec3 horseFrom, Vec3 teacherTo, Vec3 horseTo) {
        CompoundTag save() {
            var tag = new CompoundTag();
            point(tag, "teacher_from", teacherFrom);
            point(tag, "horse_from", horseFrom);
            point(tag, "teacher_to", teacherTo);
            point(tag, "horse_to", horseTo);
            return tag;
        }

        private static void point(CompoundTag tag, String key, Vec3 point) {
            var p = new CompoundTag();
            p.putDouble("x", point.x);
            p.putDouble("y", point.y);
            p.putDouble("z", point.z);
            tag.put(key, p);
        }

        private static Vec3 point(CompoundTag tag, String key) {
            var p = tag.getCompound(key);
            if (!p.contains("x", Tag.TAG_DOUBLE) || !p.contains("y", Tag.TAG_DOUBLE) || !p.contains("z", Tag.TAG_DOUBLE))
                throw new IllegalArgumentException("Incomplete graduation rescue endpoint");
            var v = new Vec3(p.getDouble("x"), p.getDouble("y"), p.getDouble("z"));
            if (!Double.isFinite(v.x) || !Double.isFinite(v.y) || !Double.isFinite(v.z))
                throw new IllegalArgumentException("Invalid graduation rescue endpoint");
            return v;
        }

        static RescueBreak load(CompoundTag tag) {
            return new RescueBreak(point(tag, "teacher_from"), point(tag, "horse_from"), point(tag, "teacher_to"), point(tag, "horse_to"));
        }
    }

    /** A small terminal witness survives clearTrip while entity regions and world data are saved independently. */
    record CompletedRescue(UUID trip, UUID village, UUID tutor, UUID horse, @Nullable UUID student,
                           BlockPos home, BlockPos pasture, Step firstFoot, RescueBreak jump,
                           List<BlockPos> tutorPositions, List<BlockPos> horsePositions) {
        CompoundTag save() {
            var n = new CompoundTag();
            n.putUUID("trip",trip); n.putUUID("village",village); n.putUUID("teacher",tutor); n.putUUID("horse",horse);
            if (student != null) n.putUUID("student",student);
            n.putLong("home", home.asLong()); n.putLong("pasture",pasture.asLong());
            n.putLong("gate_foot",firstFoot.teacher().asLong());
            n.putLong("pasture_foot",firstFoot.horse().asLong());
            n.put("jump", jump.save());
            n.putLongArray("teacher_feet",tutorPositions.stream().mapToLong(BlockPos::asLong).toArray());
            n.putLongArray("horse_feet",horsePositions.stream().mapToLong(BlockPos::asLong).toArray());
            return n;
        }
        static CompletedRescue load(CompoundTag n) {
            if (!n.contains("home",Tag.TAG_LONG) || !n.contains("pasture",Tag.TAG_LONG)
                    || !n.contains("gate_foot",Tag.TAG_LONG) || !n.contains("pasture_foot",Tag.TAG_LONG))
                throw new IllegalArgumentException("Incomplete original graduation return");
            return new CompletedRescue(n.getUUID("trip"),n.getUUID("village"),n.getUUID("teacher"),n.getUUID("horse"),
                    n.contains("student") ? n.getUUID("student") : null, BlockPos.of(n.getLong("home")), BlockPos.of(n.getLong("pasture")),
                    new Step(BlockPos.of(n.getLong("gate_foot")),BlockPos.of(n.getLong("pasture_foot"))),RescueBreak.load(n.getCompound("jump")),
                    java.util.Arrays.stream(n.getLongArray("teacher_feet")).mapToObj(BlockPos::of).toList(),
                    java.util.Arrays.stream(n.getLongArray("horse_feet")).mapToObj(BlockPos::of).toList());
        }
    }

    void rememberAssistedReturn(ServerLevel world, BlockPos validHome) {
        if (completedRescue != null && completedRescue.trip().equals(session) && !repairFromCompleted) return;
        var first = trail.isEmpty() ? new Step(teacherLast.pos(),horseLast.pos()) : trail.getFirst();
        completedRescue = new CompletedRescue(session,village,teacher,horse,student,validHome.immutable(),pasture,first,returnBreak,
                searchFeet(world,true).stream().map(GlobalPos::pos).toList(),
                searchFeet(world,false).stream().map(GlobalPos::pos).toList());
        setDirty();
    }

    void reopenAssistedReturn(ServerLevel world, CompletedRescue previous) {
        session=previous.trip(); teacher=previous.tutor(); student=previous.student(); home=previous.home();
        returnBreak=previous.jump(); returnAssisted=false; repairFromCompleted=true;
        teacherLast=GlobalPos.of(world.dimension(),BlockPos.containing(previous.jump().teacherTo()));
        horseLast=GlobalPos.of(world.dimension(),BlockPos.containing(previous.jump().horseTo()));
        teacherStep=horseStep=-2; horseHome=teacherLost=tripHorseLost=false;
        trail.clear(); trail.add(previous.firstFoot());
        setDirty();
    }

    record HorseBreak(Vec3 from, Vec3 to) {
        CompoundTag save() {
            var tag = new CompoundTag();
            RescueBreak.point(tag, "from", from);
            RescueBreak.point(tag, "to", to);
            return tag;
        }

        static HorseBreak load(CompoundTag tag) { return new HorseBreak(RescueBreak.point(tag, "from"), RescueBreak.point(tag, "to")); }
    }

    void rememberReturnLanding(RescueBreak jump) {
        var point = new Step(BlockPos.containing(jump.teacherTo()), BlockPos.containing(jump.horseTo()));
        for (var old : previousReturnLandings)
            if ((old.teacher().getX() >> 4) == (point.teacher().getX() >> 4) && (old.teacher().getZ() >> 4) == (point.teacher().getZ() >> 4)
                    && (old.horse().getX() >> 4) == (point.horse().getX() >> 4) && (old.horse().getZ() >> 4) == (point.horse().getZ() >> 4)) return;
        previousReturnLandings.add(point);
    }

    boolean checkpoint(ServerLevel world) {
        if (!world.getServer().isSameThread() || this != existing(world) || !readable()) return false;
        var tag = new CompoundTag();
        tag.put("data", save(new CompoundTag(), world.registryAccess()));
        NbtUtils.addCurrentDataVersion(tag);
        Path path = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat");
        try {
            // Serialize earlier vanilla snapshots before publishing a rescue intent or a mail receipt.
            IOUtilities.waitUntilIOWorkerComplete();
            Files.createDirectories(path.getParent());
            IOUtilities.writeNbtCompressed(tag, path);
            setDirty(false);
            return true;
        } catch (IOException | RuntimeException failed) {
            dev.joblessreincarnation.JoblessReincarnation.LOGGER.error("Could not checkpoint graduation travel at {}", path, failed);
            setDirty();
            return false;
        }
    }

    List<GlobalPos> searchFeet(ServerLevel world, boolean tutor) {
        var positions = new ArrayList<GlobalPos>(5);
        GlobalPos last = tutor ? teacherLast : horseLast;
        if (last != null) positions.add(last);
        addEndpoints(positions, world, returnBreak, tutor);
        for (Step old : previousReturnLandings) {
            var pos = GlobalPos.of(world.dimension(), tutor ? old.teacher() : old.horse());
            if (!positions.contains(pos)) positions.add(pos);
        }
        if (!tutor && shelterHorseBreak != null) {
            for (Vec3 feet : List.of(shelterHorseBreak.to(), shelterHorseBreak.from())) {
                var pos = GlobalPos.of(world.dimension(), BlockPos.containing(feet));
                if (!positions.contains(pos)) positions.add(pos);
            }
        }
        addEndpoints(positions, world, outboundBreak, tutor);
        if (completedRescue != null && completedRescue.trip().equals(session)) {
            for (BlockPos at : tutor ? completedRescue.tutorPositions() : completedRescue.horsePositions()) {
                var pos = GlobalPos.of(world.dimension(), at);
                if (!positions.contains(pos)) positions.add(pos);
            }
        }
        return positions;
    }

    private static void addEndpoints(List<GlobalPos> positions, ServerLevel world, @Nullable RescueBreak jump, boolean tutor) {
        if (jump == null) return;
        for (Vec3 point : List.of(tutor ? jump.teacherTo() : jump.horseTo(), tutor ? jump.teacherFrom() : jump.horseFrom())) {
            var pos = GlobalPos.of(world.dimension(), BlockPos.containing(point));
            if (!positions.contains(pos)) positions.add(pos);
        }
    }

    static @Nullable ExcursionTravelData existing(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().get(FACTORY, NAME);
    }
    static ExcursionTravelData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }
    boolean readable() { return unreadable == null; }
    void clearTrip() {
        if (completedRescue != null && session != null && !completedRescue.trip().equals(session)) completedRescue = null;
        session = teacher = student = null;
        outboundBreak = returnBreak = null;
        shelterHorseBreak = null;
        returnAssisted = repairFromCompleted = false;
        previousReturnLandings.clear();
        home = null;
        teacherLast = null;
        trail.clear();
        yardRoad.clear();
        horseHome = teacherLost = tripHorseLost = false;
        returnTicks = rest = 0;
        nextProbeAt = 0;
        teacherStep = horseStep = -2;
        setDirty();
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unreadable != null) return unreadable.copy();
        tag.putInt("version", 1);
        if (village != null) tag.putUUID("village", village);
        if (horse != null) tag.putUUID("horse", horse);
        if (pasture != null) tag.putLong("pasture", pasture.asLong());
        tag.putLong("respawn_day", respawnDay);
        put(tag, "horse_last", horseLast);
        if (session != null) {
            tag.putUUID("trip", session);
            if (student != null) tag.putUUID("student", student);
            if (outboundBreak != null) tag.put("outbound_break", outboundBreak.save());
            if (returnBreak != null) {
                tag.put("return_break", returnBreak.save());
                if (returnAssisted) tag.putBoolean("return_assisted", true);
                if (repairFromCompleted) tag.putBoolean("repair_from_completed", true);
                if (!previousReturnLandings.isEmpty()) {
                    long[] points = new long[previousReturnLandings.size()*2];
                    for (int i = 0; i < previousReturnLandings.size(); i++) {
                        points[i*2] = previousReturnLandings.get(i).teacher().asLong();
                        points[i*2+1] = previousReturnLandings.get(i).horse().asLong();
                    }
                    tag.putLongArray("old_return_landings", points);
                }
            }
            if (shelterHorseBreak != null) tag.put("shelter_horse_break", shelterHorseBreak.save());
            tag.putUUID("teacher", teacher);
            tag.putLong("home", home.asLong());
            put(tag, "teacher_last", teacherLast);
            tag.putBoolean("horse_home", horseHome);
            tag.putBoolean("teacher_lost", teacherLost);
            tag.putBoolean("trip_horse_lost", tripHorseLost);
            tag.putInt("return_ticks", returnTicks);
            tag.putInt("rest", rest);
            if (nextProbeAt > 0) tag.putLong("next_probe_at", nextProbeAt);
            tag.putInt("teacher_step",teacherStep);
            tag.putInt("horse_step",horseStep);
            long[] positions = new long[trail.size()*2];
            for (int i = 0; i < trail.size(); i++) {
                positions[i*2] = trail.get(i).teacher.asLong();
                positions[i*2+1] = trail.get(i).horse.asLong();
            }
            tag.putLongArray("trail", positions);
            tag.putLongArray("yard", yardRoad.stream().mapToLong(BlockPos::asLong).toArray());
        }
        if (completedRescue != null) tag.put("completed_rescue",completedRescue.save());
        assistMail.save(tag);
        return tag;
    }
    private static void put(CompoundTag tag, String name, @Nullable GlobalPos pos) {
        if (pos != null) tag.put(name, GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, pos).getOrThrow());
    }
    static ExcursionTravelData load(CompoundTag tag, HolderLookup.Provider registries) {
        ExcursionTravelData data = new ExcursionTravelData();
        try {
            if (tag.getInt("version") != 1) throw new IllegalArgumentException();
            data.assistMail.load(tag);
            if (tag.contains("completed_rescue")) data.completedRescue = CompletedRescue.load(tag.getCompound("completed_rescue"));
            if (tag.hasUUID("village")) data.village = tag.getUUID("village");
            if (tag.hasUUID("horse")) data.horse = tag.getUUID("horse");
            if (tag.contains("pasture")) data.pasture = BlockPos.of(tag.getLong("pasture"));
            data.respawnDay = tag.contains("respawn_day") ? tag.getLong("respawn_day") : Long.MAX_VALUE;
            if (tag.contains("horse_last")) data.horseLast = GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("horse_last")).getOrThrow();
            if (tag.hasUUID("trip")) {
                data.session = tag.getUUID("trip");
                if (tag.contains("student")) data.student = tag.getUUID("student");
                if (tag.contains("outbound_break")) data.outboundBreak = RescueBreak.load(tag.getCompound("outbound_break"));
                if (tag.contains("return_break")) {
                    data.returnBreak = RescueBreak.load(tag.getCompound("return_break"));
                    data.returnAssisted = tag.getBoolean("return_assisted");
                    data.repairFromCompleted = tag.getBoolean("repair_from_completed");
                    if (data.repairFromCompleted && (data.completedRescue == null || !data.session.equals(data.completedRescue.trip())))
                        throw new IllegalArgumentException("Unmatched graduation return repair");
                    long[] old = tag.getLongArray("old_return_landings");
                    if (old.length % 2 != 0) throw new IllegalArgumentException("Unpaired graduation return landing");
                    for (int i = 0; i < old.length; i += 2) data.previousReturnLandings.add(new Step(BlockPos.of(old[i]), BlockPos.of(old[i+1])));
                }
                if (tag.contains("shelter_horse_break")) data.shelterHorseBreak = HorseBreak.load(tag.getCompound("shelter_horse_break"));
                data.teacher = tag.getUUID("teacher");
                data.home = BlockPos.of(tag.getLong("home"));
                data.teacherLast = GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("teacher_last")).getOrThrow();
                data.horseHome = tag.getBoolean("horse_home");
                data.teacherLost = tag.getBoolean("teacher_lost");
                data.tripHorseLost = tag.getBoolean("trip_horse_lost");
                data.returnTicks = Math.clamp(tag.getInt("return_ticks"), 0, 12000);
                data.rest = Math.clamp(tag.getInt("rest"), 0, 240);
                data.nextProbeAt = Math.max(0,tag.getLong("next_probe_at"));
                long[] positions = tag.getLongArray("trail");
                if (positions.length % 2 != 0 || positions.length > 1536
                        || data.horseLast == null || data.pasture == null) throw new IllegalArgumentException();
                for (int i = 0; i < positions.length; i += 2)
                    data.trail.add(new Step(BlockPos.of(positions[i]), BlockPos.of(positions[i+1])));
                // Older versions could save immediately after pickup was requested, before the first
                // settled sample. Retain the original identities and return obligation.
                if (data.trail.isEmpty()) data.trail.add(new Step(data.teacherLast.pos(),data.pasture));
                // The old timeout loop rewound 12000 to 11760 and set rest=240. Such returns
                // have already spent their lease budget, including after reopening the world.
                if (data.rest > 0 && data.returnTicks >= 11760) data.returnTicks = 12000;
                if (tag.contains("teacher_step")) data.teacherStep = Math.clamp(tag.getInt("teacher_step"),-2,data.trail.size()-1);
                if (tag.contains("horse_step")) data.horseStep = Math.clamp(tag.getInt("horse_step"),-2,data.trail.size()-1);
                long[] yard = tag.getLongArray("yard");
                if (yard.length > 96) throw new IllegalArgumentException();
                for (long value : yard) data.yardRoad.add(BlockPos.of(value));
            }
            return data;
        } catch (RuntimeException invalid) {
            ExcursionTravelData preserved = new ExcursionTravelData();
            preserved.unreadable = tag.copy();
            return preserved;
        }
    }
}
