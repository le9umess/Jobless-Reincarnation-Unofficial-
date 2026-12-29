package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.naming.Naming;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironmentData;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Server authority for the invitation, independent visits and each traveller's permanent receipts. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaStory {
    private static final String INVITE = "dialogue.jobless_reincarnation.roa_farewell.";
    public static @Nullable RoaEnvironment world(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return null;
        // Only the generator can admit an existing, verified city. Do not create a plan while querying.
        var env = RoaEnvironmentData.active(level.getChunkSource().randomState());
        if (env == null) return null;
        var data = BuenaVillageData.get(level);
        return data != null && data.plan() != null && env.villageId().equals(data.plan().id) ? env : null;
    }

    static boolean eligible(ServerPlayer p) {
        return !p.isFakePlayer() && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && p.serverLevel().getEntity(p.getUUID()) == p;
    }

    public static RoaProgress read(ServerPlayer p) {
        return p.hasData(ModAttachments.ROA) ? p.getData(ModAttachments.ROA) : RoaProgress.EMPTY;
    }

    static void save(ServerPlayer p, RoaProgress value) {
        var old = read(p);
        if (old.equals(value)) return;
        p.setData(ModAttachments.ROA, value);
        if ((!old.departed() && value.departed()) || (!old.visited() && value.visited())) RoaEra.onContact(p);
        if (!old.tutor() && value.tutor()) StoryAdvancements.onRoaTutor(p);
        if (!old.visited() && value.visited()) StoryAdvancements.onRoaArrival(p);
    }

    // Completion is a server lesson receipt, not an estate entry point. The old room closes
    // and its active lessons stop on departure. Existing tutors keep their actual course rights.
    public static int lessons(ServerPlayer p) { return read(p).courses(); }
    public static boolean complete(ServerPlayer p, int oneBit) {
        if (!eligible(p) || world(p.serverLevel()) == null) return false;
        var old = read(p);
        var next = old.finish(oneBit);
        if (old == next) return false;
        save(p, next);
        return true;
    }

    public static boolean completeAdvanced(ServerPlayer player, int bit) {
        if (!eligible(player) || world(player.serverLevel()) == null) return false;
        var before = RoaStudy.read(player);
        var next = before.study(read(player), bit);
        if (before == next) return false;
        player.setData(ModAttachments.ROA_STUDY, next);
        return true;
    }

    static boolean inside(BlockPos c, BlockPos feet) {
        int x = feet.getX() - c.getX(), z = feet.getZ() - c.getZ(), y = feet.getY() - c.getY();
        return x >= 12 && x < 167 && z >= 9 && z < 135 && y >= 3 && y < 48;
    }

    // The connection can restore its pre-tick position just after Player.tick. Move passengers only afterwards.
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        // Includes a resident which was invisible to the entity lookup at the durable transition.
        if (e.getServer().getTickCount() % 20 == 0) VoyageEstate.reconcile(e.getServer().overworld());
        for (var p : List.copyOf(e.getServer().getPlayerList().getPlayers())) tick(p);
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) RoaEstate.clearRecovery(p);
    }

    @SubscribeEvent public static void stop(ServerStoppedEvent event) {
        RoaEstate.forget(event.getServer());
    }

    private static void tick(ServerPlayer p) {
        RoaEstate.updateRecovery(p);
        var state = read(p);
        if (state.ride().filter(r -> r.line() == RoaProgress.Line.ESCORT).isPresent()
                && VoyageEstate.departed(p.serverLevel())) {
            // A restored RootVehicle may precede the first ordinary (non-spectator) tick.
            if (!p.isFakePlayer() && p.isAlive() && !p.isRemoved()) RoaTravel.closeEscort(p, state);
            return;
        }
        if (!eligible(p)) return;
        if (state.ride().isPresent()) {
            var env = world(p.serverLevel());
            if (env != null) RoaTravel.tick(p, state, env);
            return;
        }
        if (p.tickCount % 10 != 0) return;
        var env = world(p.serverLevel());
        if (env == null) return;
        BlockPos origin = env.landmarks().at("city_origin");
        boolean departed = VoyageEstate.departed(p.serverLevel());
        if (!departed && p.tickCount % 40 == 0 && p.blockPosition().closerThan(origin.offset(78,4,32), 58)
                && !RoaEvent.reserved(p.serverLevel()) && RoaEra.hosts(p.serverLevel()))
            BoreasHost.rest(p.serverLevel(), origin);
        // Only a real visit still unlocks the public fare. Opening alone confers no visit.
        if (!state.visited() && inside(origin, p.blockPosition())) save(p, state.visit());
        if (departed) return;
        if (state.escorting()) RoaTravel.boardEscort(p, env);
        else if (state.departed()) RoaEstate.tick(p, origin);
    }

    private static boolean canStart(ServerPlayer p, FamilyResidentEntity paul) {
        return eligible(p) && !VoyageEstate.departed(p.serverLevel()) && !p.isPassenger() && !p.isSleeping() && !p.isUsingItem()
                && !read(p).departed() && read(p).ride().isEmpty()
                && p.hasData(ModAttachments.PAUL_DUEL_PROGRESS) && p.getData(ModAttachments.PAUL_DUEL_PROGRESS).won()
                && paul.member() == FamilyResidentEntity.Member.PAUL && world(p.serverLevel()) != null
                && paul.getUUID().equals(BuenaVillageData.get(p.serverLevel()).residents().get("paul_greyrat"))
                && GraduationExcursion.viewStage(p) == null && PaulDuel.forPlayer(p) == null && !PaulDuel.occupied(paul);
    }

    /** Runs after ordinary sword, note and duel interactions. No automatic cutscene on winning. */
    public static boolean offer(ServerPlayer p, FamilyResidentEntity paul) {
        if (VoyageEstate.departed(p.serverLevel()) || paul.member() != FamilyResidentEntity.Member.PAUL) return false;
        if (read(p).needsEscortRetry() && world(p.serverLevel()) != null) {
            if (!paul.getUUID().equals(BuenaVillageData.get(p.serverLevel()).residents().get("paul_greyrat"))) return false;
            NpcDialogues.say(p, paul, line("paul.confirm"),
                    new Option(line("choice.retry"), () -> {
                        if (!eligible(p) || VoyageEstate.departed(p.serverLevel()) || p.isPassenger() || !read(p).needsEscortRetry()
                                || world(p.serverLevel()) == null
                                || !paul.getUUID().equals(BuenaVillageData.get(p.serverLevel()).residents().get("paul_greyrat"))) return;
                        save(p, read(p).retryEscort());
                    }), new Option(line("choice.wait"), () -> {}));
            return true;
        }
        if (!canStart(p, paul)) return false;
        var later = new Option(line("choice.later"), () -> {
            if (!VoyageEstate.departed(p.serverLevel())) NpcDialogues.say(p, paul, line("paul.postpone"));
        });
        NpcDialogues.say(p, paul, line(read(p).visited() ? "paul.invite_visited_roa" : "paul.invite", Naming.shortName(p)),
                new Option(line("choice.listen"), () -> {
                    if (!VoyageEstate.departed(p.serverLevel())) NpcDialogues.say(p, paul, line("paul.confirm"),
                            new Option(line("choice.ready"), () -> question(p, paul)),
                            new Option(line("choice.wait"), later.select()));
                }), later);
        return true;
    }

    private static Component line(String key, Object... args) { return Component.translatable(INVITE + key, args); }
    private static void question(ServerPlayer p, FamilyResidentEntity paul) {
        if (VoyageEstate.departed(p.serverLevel())) return;
        boolean met = StoryAdvancements.hasCompleted(p, StoryAdvancements.MEET_SYLPHIETTE);
        Runnable answer = () -> {
            if (VoyageEstate.departed(p.serverLevel())) return;
            if (!canStart(p, paul) || !PaulFarewell.start(p, paul, () -> {
                if (!eligible(p) || VoyageEstate.departed(p.serverLevel()) || world(p.serverLevel()) == null) return;
                save(p, read(p).depart());
            })) {
                NpcDialogues.say(p, paul, Component.translatable("message.jobless_reincarnation.roa_farewell.busy"));
                return;
            }
            NpcDialogues.narrate(p, paul, List.of(line(met ? "paul.draw_sylphie" : "paul.draw_general")));
        };
        NpcDialogues.say(p, paul, line(met ? "paul.ask_sylphie" : "paul.ask_general", Naming.shortName(p)),
                new Option(line(met ? "choice.refuse" : "choice.stay"), answer),
                new Option(line(met ? "choice.why" : "choice.leave"), answer));
    }

    private RoaStory() {}
}
