package dev.joblessreincarnation.worldgen.demon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * One current operation per account in this save. No inventory, achievement
 * or shared dialogue state is inferred from a player's coordinates. An intent
 * and its receipt have the same operation id; a different trip gets another.
 */
record VoyagePass(UUID world, UUID batch, UUID player, UUID operation, Leg leg, boolean visited,
                  Place home, Place from, Place to) {
    enum Leg { OUTBOUND, AT_CAMP, INBOUND, HOME }
    enum Recovery { NONE, SOURCE, DESTINATION, ELSEWHERE }

    record Place(Vec3 feet, float yaw, float pitch) {
        Place {
            if (!(Math.abs(feet.x) < 30_000_000 && Math.abs(feet.z) < 30_000_000
                    && feet.y >= -64 && feet.y < 320 && Float.isFinite(yaw) && Math.abs(pitch) <= 90))
                throw new IllegalArgumentException("Invalid travel position");
        }
        static Place of(ServerPlayer p) {
            return new Place(p.position(),p.getYRot(),p.getXRot());
        }
        static Place at(BlockPos feet, float yaw) { return new Place(feet.getBottomCenter(),yaw,0); }
        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putDouble("x",feet.x);
            tag.putDouble("y",feet.y);
            tag.putDouble("z",feet.z);
            tag.putFloat("yaw",yaw);
            tag.putFloat("pitch",pitch);
            return tag;
        }
        static Place parse(CompoundTag tag) {
            return new Place(new Vec3(tag.getDouble("x"),tag.getDouble("y"),tag.getDouble("z")),
                    tag.getFloat("yaw"),tag.getFloat("pitch"));
        }
        boolean matches(Vec3 actual) { return actual.distanceToSqr(feet) <= .25; }
    }

    VoyagePass {
        if (operation.version() != 4 || operation.variant() != 2
                || !visited && leg == Leg.AT_CAMP)
            throw new IllegalArgumentException("Invalid journey state");
    }

    static VoyagePass intent(DemonLedger.Snapshot d, UUID player, @Nullable VoyagePass previous,
                             Place from, Place to, boolean outbound) {
        boolean visited = previous != null && previous.visited;
        if (!outbound && !visited && !to.feet().closerThan(d.identity().home().getBottomCenter(),5))
            throw new IllegalArgumentException("No verified return address");
        return create(d,player,previous,from,to,outbound,outbound ? from : visited ? previous.home : to);
    }

    /** Boarding on a remote island records a retry point, never a new Fittoa address.
     * A visitor who sailed here without a prior confirmed passage uses the original village approach. */
    static VoyagePass remote(DemonLedger.Snapshot d, UUID player, @Nullable VoyagePass previous,
                             Place from, Place camp) {
        Place home = previous != null && previous.visited() ? previous.home() : Place.at(d.identity().home(),0);
        return create(d,player,previous,from,camp,true,home);
    }

    private static VoyagePass create(DemonLedger.Snapshot d, UUID player, @Nullable VoyagePass previous,
                                     Place from, Place to, boolean outbound, Place home) {
        if (!d.open() || previous != null && (!previous.belongsTo(d,player) || previous.pending()))
            throw new IllegalArgumentException("Trip is not in this world");
        return new VoyagePass(d.identity().world(),d.departure().id(),player,UUID.randomUUID(),
                outbound ? Leg.OUTBOUND : Leg.INBOUND, previous != null && previous.visited(),home,from,to);
    }

    boolean belongsTo(DemonLedger.Snapshot d, UUID expected) {
        return d.open() && d.identity().world().equals(world) && batch.equals(d.departure().id())
                && player.equals(expected);
    }

    boolean pending() { return leg == Leg.OUTBOUND || leg == Leg.INBOUND; }

    /** A confirmed retry keeps its identity and original return address. If a
     * player is on neither end, only an explicit recovery toward home is allowed. */
    VoyagePass retry(Place actual, Place target, boolean returning) {
        if (!pending()) throw new IllegalStateException("No pending trip");
        if (!returning && (leg != Leg.OUTBOUND || recover(actual.feet) != Recovery.SOURCE))
            throw new IllegalStateException("Cannot retarget a pending operation");
        return new VoyagePass(world,batch,player,operation,returning ? Leg.INBOUND : Leg.OUTBOUND,
                visited,home,actual,target);
    }
    Recovery recover(Vec3 now) {
        if (!pending()) return Recovery.NONE;
        if (to.matches(now)) return Recovery.DESTINATION;
        if (from.matches(now)) return Recovery.SOURCE;
        return Recovery.ELSEWHERE;
    }
    VoyagePass arrive() {
        if (!pending()) throw new IllegalStateException("Already completed");
        return new VoyagePass(world,batch,player,operation,leg == Leg.OUTBOUND ? Leg.AT_CAMP : Leg.HOME,
                leg == Leg.OUTBOUND || visited,home,from,to);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("format",1);
        tag.putUUID("world",world);
        tag.putUUID("batch",batch);
        tag.putUUID("player",player);
        tag.putUUID("operation",operation);
        tag.putString("leg",leg.name());
        tag.putBoolean("visited",visited);
        tag.put("home",home.save());
        tag.put("from",from.save());
        tag.put("to",to.save());
        return tag;
    }

    static VoyagePass parse(CompoundTag tag, DemonLedger.Snapshot d, UUID expected) {
        var decoded = new VoyagePass(tag.getUUID("world"),tag.getUUID("batch"),tag.getUUID("player"),
                tag.getUUID("operation"),Leg.valueOf(tag.getString("leg")),tag.getBoolean("visited"),
                Place.parse(tag.getCompound("home")),Place.parse(tag.getCompound("from")),Place.parse(tag.getCompound("to")));
        if (!decoded.belongsTo(d,expected) || !tag.equals(decoded.save()))
            throw new IllegalArgumentException("Unreadable or foreign voyage");
        return decoded;
    }

    private static Path file(ServerLevel level, UUID player) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve("jobless_voyage")
                .resolve(player+".dat");
    }

    static @Nullable VoyagePass read(ServerLevel level, DemonLedger.Snapshot d, UUID player) throws IOException {
        var file = file(level,player);
        if (Files.notExists(file,LinkOption.NOFOLLOW_LINKS)) return null;
        return parse(DemonLedger.read(file),d,player);
    }

    void write(ServerLevel level, DemonLedger.Snapshot d, @Nullable VoyagePass expected) throws IOException {
        if (!level.getServer().isSameThread() || DemonWorlds.snapshot(level) != d || !belongsTo(d,player)
                || !java.util.Objects.equals(expected,read(level,d,player)))
            throw new IOException("Journey changed before publication");
        var file = file(level,player);
        var data = save();
        if (!equals(parse(data,d,player))) throw new IOException("Journey record cannot round-trip");
        DemonLedger.publish(file,expected == null ? null : expected.save(),data);
    }
}
