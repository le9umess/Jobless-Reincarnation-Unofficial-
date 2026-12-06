package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import java.util.List;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

final class ExcursionTestVillage implements AutoCloseable {
    private static final TicketType<UUID> ROUTE = TicketType.create("jr_exam_test_route", UUID::compareTo);
    private final UUID routeTicket = UUID.randomUUID();
    private List<ChunkPos> routeChunks = List.of();
    final GameTestHelper h;
    final ServerLevel world;
    final BlockPos gate, home;
    final BuenaVillageData oldVillage;
    final ExcursionTravelData oldTravel;
    final GraduationExamData oldCalendar;
    final long time;
    FakePlayer viewer;
    CaravaggioEntity horse;
    RoxyTutorEntity teacher;
    boolean closed;
    ExcursionTestVillage(GameTestHelper helper) {
        this(helper, helper.absolutePos(new BlockPos(20, 1, 18)));
    }
    ExcursionTestVillage(GameTestHelper helper, BlockPos gatePosition) {
        h = helper; world = h.getLevel(); time = world.getDayTime();
        gate = gatePosition; home = gate.offset(-9,0,-3);
        oldVillage = BuenaVillageData.get(world); oldTravel = ExcursionTravelData.existing(world); oldCalendar = GraduationExamData.existing(world);
    }
    /** Only fixtures whose assertion requires a continuously simulated walk opt into these tickets. */
    void pinRoute(BlockPos from, BlockPos to) {
        routeChunks = ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
        for (var chunk : routeChunks) world.getChunkSource().addRegionTicket(ROUTE, chunk, 2, routeTicket, true);
    }

    boolean routeReady() {
        return routeChunks.stream().allMatch(chunk -> world.isPositionEntityTicking(chunk.getMiddleBlockPosition(gate.getY()))
                && world.areEntitiesLoaded(chunk.toLong()));
    }

    void install() {
        world.setDayTime(6000);
        world.getDataStorage().set(ExcursionTravelData.NAME,null);
        world.getDataStorage().set("jobless_graduation_exam",null);
        for (int x=-14;x<=14;x++) for(int z=-7;z<=31;z++) world.setBlock(gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
        var layout=BuenaVillageLayout.load(world.getServer().getResourceManager(),world.getStructureManager());
        var plan=BuenaVillagePlan.assess(4467,gate.getX()-88,gate.getZ()-175,BlockPos.ZERO,layout,
                (x,z)->new BuenaVillagePlan.Column(gate.getY()-1,true),world.getMinBuildHeight(),world.getMaxBuildHeight());
        h.assertTrue(plan!=null,"Flat trial village is valid");
        var tag=new CompoundTag();
        tag.putInt("format",BuenaVillageData.FORMAT); tag.putBoolean("eligible",true); tag.put("plan",plan.save());
        var village=BuenaVillageData.load(tag,world.registryAccess());
        village.residentSeen(plan.id,"roxy_tutor",plan.residentUuid("roxy_tutor"));
        world.getDataStorage().set(BuenaVillageData.NAME,village);
        teacher=ModContent.ROXY_TUTOR.get().create(world);
        teacher.setUUID(plan.residentUuid("roxy_tutor")); teacher.moveTo(Vec3.atBottomCenterOf(home)); teacher.setOnGround(true);
        h.assertTrue(world.addFreshEntity(teacher) && teacher.getTutorAnchor()!=null,"The actual teacher has a permanent anchor");
        teacher.moveTo(Vec3.atBottomCenterOf(gate)); teacher.setOnGround(true);
        horse=ExcursionTravel.availableHorse(world);
        h.assertTrue(horse!=null && horse.getUUID().equals(plan.residentUuid("caravaggio")),"The planned pasture spawns one registered real story horse");
    }
    FakePlayer player(String name) {
        viewer = new FakePlayer(world,new GameProfile(UUID.randomUUID(),name));
        viewer.moveTo(Vec3.atBottomCenterOf(home));
        world.addNewPlayer(viewer);
        return viewer;
    }
    @Override public void close() {
        if (closed) return;
        closed=true;
        for (var chunk : routeChunks) world.getChunkSource().removeRegionTicket(ROUTE, chunk, 2, routeTicket, true);
        ExcursionTravel.unload(world);
        if(viewer!=null) viewer.discard();
        if(horse!=null) horse.discard();
        if(teacher!=null) teacher.discard();
        world.getDataStorage().set(ExcursionTravelData.NAME,oldTravel);
        world.getDataStorage().set("jobless_graduation_exam",oldCalendar);
        world.getDataStorage().set(BuenaVillageData.NAME,oldVillage);
        world.setDayTime(time);
    }
}
