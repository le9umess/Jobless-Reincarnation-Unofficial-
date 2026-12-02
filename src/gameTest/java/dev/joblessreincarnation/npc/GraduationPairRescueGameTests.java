package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationPairRescueGameTests {
    @GameTest(template = "empty", batch = "graduationPairStall")
    public static void bothOriginalFeetAndFourHundredActualAttemptTicksAreRequired(GameTestHelper h) {
        var stall = new GraduationPairRescue.Stall();
        var teacher = new Vec3(20.5,70,-18.5);
        var horse = teacher.add(2.8,0,.3);
        for (long tick=0;tick<150;tick++) {
            h.assertFalse(stall.observe(tick,teacher,horse,tick==7), "A true failed route still needs its motion window");
            h.assertFalse(stall.observe(tick,teacher,horse,true), "Two callbacks in a tick count once");
        }
        stall.pause();
        for (long tick=5000;tick<5249;tick++) {
            var foot = teacher.add(0,0,tick%2==0 ? 1.9 : 0);
            h.assertFalse(stall.observe(tick,foot,horse,false), "Pauses add no ticks; motion within the original radius keeps the window");
        }
        h.assertTrue(stall.observe(5249,teacher,horse,false), "The four-hundredth actual attempt opens rescue");
        h.assertFalse(stall.observe(5249,teacher,horse,true), "One eligible tick gives one opportunity");
        for (long tick=5250;tick<5349;tick++)
            h.assertFalse(stall.observe(tick,teacher,horse,false), "An unresolved landing does not cause a per-tick retry");
        h.assertTrue(stall.observe(5349,teacher,horse,false), "A still-stuck pair can retry after one hundred more attempts");

        var movedHorse=horse.add(2.01,0,0);
        for (long tick=5350;tick<5749;tick++)
            h.assertFalse(stall.observe(tick,teacher,movedHorse,tick==5350), "The horse walking out resets both anchors");
        var movedTeacher=teacher.add(0,0,2.01);
        for (long tick=5749;tick<6200;tick++)
            h.assertFalse(stall.observe(tick,movedTeacher,movedHorse,false), "A new area discards failures from the old one");
        h.assertTrue(stall.observe(6200,movedTeacher,movedHorse,true), "A real new failure is required after the teacher moves");
        stall.reset();
        h.assertFalse(stall.observe(90000,teacher,horse,true), "A new session cannot inherit another trip's failure window");
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationPairRescueAtomic", skyAccess = true, timeoutTicks = 600)
    public static void rescueMovesOnlyTheTwoOriginalsAfterBothMarksStillPass(GameTestHelper h) {
        var f = new ExcursionTestVillage(h);
        try {
            f.install();
            var owner = f.player("PairOwner");
            var w = f.world;
            var watcher = new FakePlayer(w,new GameProfile(UUID.randomUUID(),"PairWitness"));
            watcher.moveTo(Vec3.atBottomCenterOf(f.gate.west(4)));
            w.addNewPlayer(watcher);
            owner.moveTo(Vec3.atBottomCenterOf(f.gate.west(2).south(3)));
            var centre = f.gate.south(96);
            GraduationFieldGameTests.meadow(w,centre);
            GraduationFieldGameTests.oak(w,centre.east(2));
            var plan = GraduationJourney.villagePlan(w);
            var site = GraduationField.survey(w,owner,plan,centre,GraduationField.RULES).site();
            h.assertTrue(site != null && !site.plant(), "The official survey finds the actual tree, tutor pose and horse mark");
            var trip = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w,trip,f.teacher,f.horse), "Acquire the two registered actors");
            class Case implements Runnable {
                void close() { watcher.discard(); f.close(); }

                @Override public void run() {
                    if (f.closed) return;
                    try {
                        var pickup = ExcursionTravel.pickup(w,trip);
                        h.assertTrue(pickup != ExcursionTravel.Motion.BLOCKED,"The original pair can take the reins");
                        if (pickup != ExcursionTravel.Motion.ARRIVED) return;
                        Vec3 teacherFrom=f.teacher.position(), horseFrom=f.horse.position();
                        Vec3 playerFrom=owner.position(), watcherFrom=watcher.position();
                        var selected=new AtomicBoolean(true);
                        var first=GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get);
                        h.assertTrue(first!=null && first.teacherFeet().equals(site.tetherPose())
                                        && first.horseFeet().equals(Vec3.atBottomCenterOf(site.horse()))
                                        && f.teacher.position().equals(teacherFrom) && f.horse.position().equals(horseFrom),
                                "Read-only preflight reserves both actual standing marks without moving an actor");
                        selected.set(false);
                        h.assertFalse(GraduationPairRescue.move(first),"A revoked selection cannot commit");
                        selected.set(true);
                        h.assertFalse(GraduationPairRescue.move(first),"A spent receipt cannot be revived");

                        var occupied=GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get);
                        h.assertTrue(occupied!=null,"Both plots are clear before the bystander enters");
                        var guest=EntityType.ARMOR_STAND.create(w);
                        h.assertTrue(guest!=null,"Create the solid bystander");
                        guest.moveTo(occupied.horseFeet());
                        guest.setNoGravity(true);
                        h.assertTrue(w.addFreshEntity(guest),"The real bystander occupies the horse's destination");
                        try {
                            h.assertFalse(GraduationPairRescue.move(occupied),"A late obstruction prevents both moves");
                            h.assertTrue(f.teacher.position().equals(teacherFrom) && f.horse.position().equals(horseFrom)
                                            && guest.position().equals(occupied.horseFeet()),"Neither original nor bystander moved on refusal");
                        } finally { guest.discard(); }

                        var unsafe=GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get);
                        h.assertTrue(unsafe!=null,"The destination is free again");
                        var corner=site.horse().east().below();
                        var old=w.getBlockState(corner);
                        w.setBlock(corner,Blocks.FARMLAND.defaultBlockState(),2);
                        try {
                            h.assertFalse(GraduationPairRescue.move(unsafe),"A cultivated corner under the real hoofprint refuses commitment");
                        } finally { w.setBlock(corner,old,2); }

                        var far=centre.offset(900000,0,900000);
                        var cold=new GraduationField.Site(far,far.east(2),far.east(4),far.south(4),far.east(),far.east(),
                                site.face(),false,0);
                        var unknown=new ChunkPos(far);
                        h.assertTrue(w.getChunkSource().getChunkNow(unknown.x,unknown.z)==null
                                        && GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,cold,
                                                ()->{throw new AssertionError("Cold destinations must not call a detailed field check");})==null
                                        && w.getChunkSource().getChunkNow(unknown.x,unknown.z)==null,
                                "An old coordinate cannot load or create the distant terrain");
                        h.assertTrue(GraduationPairRescue.prepareField(w,UUID.randomUUID(),f.teacher,f.horse,site,selected::get)==null,
                                "Another trip's token cannot move the originals");
                        var otherHorse=ModContent.CARAVAGGIO.get().create(w);
                        h.assertTrue(otherHorse!=null && GraduationPairRescue.prepareField(w,trip,f.teacher,otherHorse,site,selected::get)==null,
                                "A second horse of the correct species cannot replace the registered horse");
                        var foreignLead=GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get);
                        var otherTutor=ModContent.ROXY_TUTOR.get().create(w);
                        h.assertTrue(foreignLead!=null && otherTutor!=null,"Prepare the original pair while its owner is unchanged");
                        f.horse.leader(otherTutor);
                        h.assertFalse(GraduationPairRescue.move(foreignLead),"A horse claimed by another leader after preflight cannot be moved");
                        f.horse.leader(f.teacher);

                        var accepted=GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get);
                        h.assertTrue(accepted!=null && GraduationPairRescue.move(accepted)
                                        && f.teacher.position().equals(site.tetherPose())
                                        && f.horse.position().equals(Vec3.atBottomCenterOf(site.horse()))
                                        && w.getEntity(f.teacher.getUUID())==f.teacher && w.getEntity(f.horse.getUUID())==f.horse
                                        && ExcursionFeet.standing(f.teacher) && ExcursionFeet.standing(f.horse),
                                "Both exact original instances arrive together on their own checked marks");
                        h.assertFalse(GraduationPairRescue.move(accepted),"The same successful move cannot run twice");
                        h.assertTrue(owner.position().equals(playerFrom) && watcher.position().equals(watcherFrom),
                                "The enrolled student and the bystander stay at their original positions");

                        ExcursionTravel.beginReturn(w,trip);
                        h.assertTrue(GraduationPairRescue.prepareField(w,trip,f.teacher,f.horse,site,selected::get)==null,
                                "The outbound field cannot be used after the trip enters its return phase");
                        var data = ExcursionTravelData.existing(w);
                        var oldHome = data.home;
                        var newHome = oldHome.south(20);
                        h.assertTrue(GraduationPairRescue.returnHome(w,data,null).equals(oldHome),
                                "A missing live anchor leaves the original recorded home as a bounded search origin");
                        f.teacher.moveTo(Vec3.atBottomCenterOf(newHome));
                        f.teacher.setOnGround(true);
                        h.assertTrue(f.teacher.reanchor() && data.home.equals(oldHome)
                                        && GraduationPairRescue.returnHome(w,data,f.teacher).equals(newHome),
                                "A legitimate same-world reanchor of the original tutor supersedes her departure address");
                        f.teacher.moveTo(site.tetherPose());
                        f.teacher.setOnGround(true);
                        var home = Vec3.atBottomCenterOf(newHome);
                        var pasture = Vec3.atBottomCenterOf(data.pasture);
                        h.assertTrue(GraduationPairRescue.safeReturnFoot(w,f.teacher,home)
                                        && GraduationPairRescue.safeReturnFoot(w,f.horse,pasture)
                                        && !GraduationPairRescue.safeReturnFoot(w,f.teacher,Vec3.atBottomCenterOf(oldHome))
                                        && !GraduationPairRescue.safeReturnFoot(w,f.horse,site.tetherPose()),
                                "The individual home-site search enforces the same allowed destinations");
                        h.assertTrue(GraduationPairRescue.prepareReturn(w,trip,f.teacher,f.horse,
                                        site.tetherPose(),Vec3.atBottomCenterOf(site.horse()))==null,
                                "Arbitrary coordinates cannot replace home and the registered pasture");
                        var returning = GraduationPairRescue.prepareReturn(w,trip,f.teacher,f.horse,home,pasture);
                        h.assertTrue(returning!=null && GraduationPairRescue.move(returning)
                                        && f.teacher.position().equals(home) && f.horse.position().equals(pasture)
                                        && owner.position().equals(playerFrom) && watcher.position().equals(watcherFrom),
                                "The same pair can return to their recorded village endpoints with both players untouched");
                        close(); h.succeed();
                    } catch(RuntimeException | Error e) { close(); throw e; }
                }
            }
            var run=new Case(); h.onEachTick(run);
            h.runAfterDelay(580,()->{if(!f.closed){run.close();h.fail("The original pair did not enter the rescue fixture");}});
        } catch(RuntimeException | Error e) { f.close(); throw e; }
    }
}
