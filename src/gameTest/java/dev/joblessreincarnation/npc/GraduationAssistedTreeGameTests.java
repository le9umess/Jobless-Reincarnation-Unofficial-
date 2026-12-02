package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Controlled director cases. Their pair transfer is explicitly observed separately from walking. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationAssistedTreeGameTests {
    @GameTest(template="graduation_road",batch="graduationAssistedStudentArrival",skyAccess=true,timeoutTicks=2400)
    public static void originalPairMeetsAtTheKnownTreeAndTheStudentWalksThereToConfirm(GameTestHelper h) {
        GraduationGroupRecoveryGameTests.run(h,new Visit(h,false),2340);
    }

    @GameTest(template="graduation_road",batch="graduationAssistedPlantDusk",skyAccess=true,timeoutTicks=1600)
    public static void aVetoedPlantMovesNobodyAndTheLaterTiedPairStillReturnsAtDusk(GameTestHelper h) {
        GraduationGroupRecoveryGameTests.run(h,new Visit(h,true),1540);
    }

    @GameTest(template="graduation_road",batch="graduationAssistedNoCandidate",skyAccess=true)
    public static void emptySearchAndUnseenCompassDoNotSupplyAFieldForTransfer(GameTestHelper h) {
        var gate=h.absolutePos(new BlockPos(20,1,18));
        var empty=new GraduationField.Search(gate,List.of(gate.south(12)));
        var compass=new GraduationField.Search(gate,List.of(gate.south(96)));
        h.assertTrue(empty.exhausted() && empty.selectedForAssistance(null)==null && !compass.exhausted()
                        && compass.direction(gate)!=null && compass.selectedForAssistance(null)==null,
                "Neither an exhausted search nor a geographic direction authorizes an assisted landing");
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="graduationAssistedColdMeeting",skyAccess=true,timeoutTicks=9000)
    public static void theDistantStudentKeepsTheColdMeetingUntilTheSameUuidsReload(GameTestHelper h) {
        var scene=new ColdMeeting(h);
        try {
            scene.start();
            h.onEachTick(()->{
                if(scene.fixture.v.closed) return;
                try { scene.tick(); } catch(RuntimeException|Error failure) { scene.close(); throw failure; }
            });
            h.runAfterDelay(8940,()->{if(!scene.fixture.v.closed){String where=scene.phase.toString();scene.close(); h.fail("Cold meeting did not finish: "+where);}});
        } catch(RuntimeException|Error failure) { scene.close(); throw failure; }
    }

    private enum ColdPhase { PREPARE, TIE, COOL, RELOAD }

    private static final class ColdMeeting {
        final GameTestHelper h;
        final GraduationGroupRecoveryGameTests.Recovery fixture;
        final ExcursionColdHalo field;
        ColdPhase phase=ColdPhase.PREPARE;
        GraduationField.Site site;
        int coldTicks;

        ColdMeeting(GameTestHelper h) {
            this.h=h;
            fixture=new GraduationGroupRecoveryGameTests.Recovery(h,false,false);
            var gateChunk=new ChunkPos(fixture.v.gate);
            // Pick a naturally absent field within the normal 300-block band, outside the
            // template and the owner's ordinary simulation area. Only the test changes this halo.
            ExcursionColdHalo selected=null;
            for (int[] offset:new int[][]{{18,0},{-18,0},{0,18},{0,-18},{13,12},{-13,12},{13,-12},{-13,-12}}) {
                var trial=new ExcursionColdHalo(fixture.w,new ChunkPos(gateChunk.x+offset[0],gateChunk.z+offset[1]),false);
                if(trial.cold()) { selected=trial; break; }
            }
            h.assertTrue(selected!=null,"The controlled scene has an independently observable cold field");
            field=selected;
        }

        void start() { fixture.start(); field.prepare(); }

        void tick() {
            var w=fixture.w; var trip=fixture.session; var owner=fixture.owner;
            var v=fixture.v;
            switch(phase) {
                case PREPARE -> {
                    if(!trip.pickedUp) { trip.outbound(w,owner,v.teacher,v.horse,w.getGameTime()); return; }
                    if (!field.ready()) return;
                    GraduationFieldGameTests.meadow(w,field.feet); GraduationFieldGameTests.oak(w,field.feet.east(2));
                    site=GraduationField.survey(w,owner,trip.village,field.feet,GraduationField.RULES).site();
                    h.assertTrue(site!=null && !site.plant(),"A real measured full distant meadow exists before cooling it");
                    // Isolate post-transfer lifecycle: install a fully surveyed Site and use
                    // the real pair mover/landing transaction. The active stall is tested above.
                    trip.site=site;
                    var landing=GraduationPairRescue.prepareField(w,fixture.trip,v.teacher,v.horse,site,
                            ()->trip.site==site && trip.search.matchesForAssistance(owner,trip.village,site,false));
                    h.assertTrue(landing!=null && trip.search.assistedLanding(owner,trip.village,site,
                                    ()->ExcursionTravel.positionForAssistedTether(w,fixture.trip,site,landing)).site()!=null,
                            "Both original registered actors were actually placed at their revalidated marks");
                    trip.tree=new dev.joblessreincarnation.network.GraduationScenePayload.Tree(site.strike(),site.face(),
                            Block.getId(w.getBlockState(site.strike())),site.knot());
                    trip.treeMeeting=GraduationExcursion.TreeMeeting.TYING;
                    phase=ColdPhase.TIE;
                }
                case TIE -> {
                    trip.tick(w);
                    if(trip.treeMeeting!=GraduationExcursion.TreeMeeting.WAITING) return;
                    h.assertTrue(owner.atTree==1 && site.root().equals(trip.waitingTree(owner)) && owner.distanceToSqr(v.teacher)>48*48,
                            "The original student has the one correct tree notice before its region unloads");
                    w.save(null,true,false);
                    field.release();
                    phase=ColdPhase.COOL;
                }
                case COOL -> {
                    trip.tick(w);
                    h.assertTrue(trip.phase==Phase.LEADING && site.root().equals(trip.waitingTree(owner)) && owner.atTree==1,
                            "Cooling a genuine meeting cannot return the distant student, lose the coordinates, or resend the notice");
                    if(!field.cold() || w.getEntity(v.teacher.getUUID())!=null || w.getEntity(v.horse.getUUID())!=null) return;
                    if(++coldTicks<35) return;
                    h.assertTrue(ExcursionColdHalo.tickets(w,false)==0 && w.getChunkSource().getChunkNow(field.centre.x,field.centre.z)==null,
                            "No production return ticket or synchronous lookup revives the waiting field");
                    field.prepare(); // Controlled equivalent of a player naturally loading the field again.
                    phase=ColdPhase.RELOAD;
                }
                case RELOAD -> {
                    if(!field.ready()) return;
                    var tutor=ExcursionTravel.teacher(w);var horse=ExcursionTravel.horse(w);
                    if(tutor==null || horse==null) return;
                    h.assertTrue(tutor.getUUID().equals(v.teacher.getUUID()) && horse.getUUID().equals(v.horse.getUUID())
                                    && tutor.position().distanceToSqr(site.tetherPose())<.2 && horse.position().distanceToSqr(Vec3.atBottomCenterOf(site.horse()))<.2,
                            "The original UUIDs reload on the two recorded feet");
                    v.teacher=tutor; v.horse=horse;
                    trip.tick(w);
                    h.assertTrue(trip.phase==Phase.LEADING && owner.atTree==1 && site.root().equals(trip.waitingTree(owner)),
                            "The warm recheck preserves the active meeting");
                    horse.discard();
                    trip.tick(w);
                    h.assertTrue(trip.phase==Phase.RETURNING && trip.waitingTree(owner)==null && owner.atTree==1,
                            "A confirmed loss in the warm destination ends the appointment without a second notice");
                    close(); h.succeed();
                }
            }
        }

        void close() {
            var tutor=ExcursionTravel.teacher(fixture.w); var horse=ExcursionTravel.horse(fixture.w);
            if(tutor!=null && fixture.v.teacher!=null && tutor.getUUID().equals(fixture.v.teacher.getUUID())) fixture.v.teacher=tutor;
            if(horse!=null && fixture.v.horse!=null && horse.getUUID().equals(fixture.v.horse.getUUID())) fixture.v.horse=horse;
            field.release(); fixture.close();
        }
    }

    private static final class Visit extends GraduationGroupRecoveryGameTests.Recovery {
        final boolean plant;
        GraduationField.Site destination;
        Consumer<BlockEvent.EntityMultiPlaceEvent> veto;
        LevelChunk fieldChunk;
        Map<Structure,LongSet> originalReferences;
        ChunkPos unknownStart;
        int vetoes,activeAttempts,notifiedTicks;
        boolean transferred,studentReturned,referenceResolved,openedAtDusk;

        Visit(GameTestHelper h,boolean plant) { super(h,true,false); this.plant=plant; }

        @Override void checkSelectedField() {
            h.assertTrue(session.search.selectedForAssistance(null).root().equals(remembered.root()),
                    "The actual search locked its fully surveyed old oak before the pair lost its follower route");
            destination=remembered;
            if (plant) {
                // Inject only this precondition: the director has handed over a fresh, genuinely
                // surveyed tree-less field. The actual permission event and the actors remain live.
                var open=v.gate.south(120);
                GraduationFieldGameTests.meadow(w,open);
                destination=GraduationField.survey(w,owner,session.village,open,GraduationField.RULES).site();
                h.assertTrue(destination!=null && destination.plant(),"The separate natural clearing needs the official oak template");
                session.site=destination;
                veto=event->{if(event.getEntity()==owner){vetoes++;event.setCanceled(true);}};
                NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class,veto);
            } else {
                // Keep a real floor for the student's entire walk after receiving the coordinates.
                for (int x=-10;x<=9;x++) for(int z=28;z<=82;z++) w.setBlock(v.gate.offset(x,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                owner.moveTo(Vec3.atBottomCenterOf(v.gate.west(6).north(23)));
                h.assertTrue(GraduationExcursion.shouldWaitForStudent(v.teacher.position(),owner.position(),abandoned),
                        "The legitimate student is behind the party during the ordinary wait control");
            }
        }

        @Override void tick() {
            if (stage!=GraduationGroupRecoveryGameTests.Stage.WAIT) { super.tick(); return; }
            long elapsed=w.getGameTime()-waitStarted;
            if (!plant && !studentReturned && elapsed>420) {
                owner.moveTo(Vec3.atBottomCenterOf(v.gate.west(6).south(3)));
                studentReturned=true;
                fieldChunk=w.getChunkAt(destination.centre()); originalReferences=new HashMap<>(fieldChunk.getAllReferences());
                var unresolved=new HashMap<>(originalReferences);
                var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolderOrThrow(BuiltinStructures.BURIED_TREASURE).value();
                unknownStart=new ChunkPos(destination.centre().offset(900000,0,900000));
                unresolved.put(structure,new LongOpenHashSet(new long[]{unknownStart.toLong()}));
                fieldChunk.setAllReferences(unresolved);
            }
            if (!plant && studentReturned && !referenceResolved && elapsed>850) {
                h.assertTrue(session.phase==Phase.LEADING && ledgerHasNoTransfer() && session.site==null
                                && owner.atTree==0 && w.getChunkSource().getChunkNow(unknownStart.x,unknownStart.z)==null,
                        "A previously full, locked Site waits for fresh structure evidence through a real follower failure without loading the unknown origin");
                fieldChunk.setAllReferences(originalReferences); referenceResolved=true;
            }
            if (!plant && notifiedTicks>12) {
                // Voluntary player movement only; the server's assisted transition cannot move either reader.
                var delta=Vec3.atBottomCenterOf(destination.centre().west(7)).subtract(owner.position()).multiply(1,0,1);
                if (delta.length()>2) owner.move(MoverType.SELF,delta.normalize().scale(.27));
            }
            Vec3 studentFeet=owner.position(), otherFeet=witness.position();
            boolean counting=plant || referenceResolved;
            if (counting && !transferred) activeAttempts++;
            session.tick(w);
            h.assertTrue(owner.position().equals(studentFeet) && witness.position().equals(otherFeet) && witness.atTree==0
                            && w.getEntity(v.teacher.getUUID())==v.teacher && w.getEntity(v.horse.getUUID())==v.horse,
                    "The server never repositions a player or replaces an original actor, and the bystander receives no coordinates");
            var ledger=ExcursionTravelData.existing(w);
            if (vetoes>0 && veto!=null) {
                h.assertTrue(ledger.outboundBreak==null && session.treeMeeting==GraduationExcursion.TreeMeeting.NONE
                                && owner.atTree==0 && w.getBlockState(destination.root()).isAir() && w.getBlockState(destination.strike()).isAir()
                                && GraduationField.Memory.read(w).root.equals(remembered.root()) && !w.captureBlockSnapshots,
                        "The cancelled template leaves both original actors, every trunk block and the old saved site intact");
                NeoForge.EVENT_BUS.unregister(veto); veto=null;
            }
            if (!transferred && ledger.outboundBreak==null) {
                h.assertTrue(session.phase==Phase.LEADING && owner.atTree==0 && session.waitingTree(owner)==null
                                && v.teacher.position().distanceTo(waitingTutor)<.35 && v.horse.position().distanceTo(waitingHorse)<.35,
                        "A stationary, still-unmoved pair cannot announce arrival or finish the exam");
                return;
            }
            if (!transferred) {
                transferred=true;
                h.assertTrue(counting && activeAttempts+1>=400 && (!plant || vetoes>0) && session.site.root().equals(destination.root())
                                && ledger.outboundBreak.teacherTo().equals(destination.tetherPose())
                                && ledger.outboundBreak.horseTo().equals(Vec3.atBottomCenterOf(destination.horse()))
                                && v.teacher.position().distanceToSqr(destination.tetherPose())<1e-5
                                && v.horse.position().distanceToSqr(Vec3.atBottomCenterOf(destination.horse()))<1e-5
                                && owner.atTree==0 && session.treeMeeting==GraduationExcursion.TreeMeeting.TYING,
                        "Only after four hundred active attempts did the identified pair transfer to the exact revalidated site; the knot is still pending");
            }
            if (owner.atTree==0) {
                h.assertTrue(session.phase==Phase.LEADING && session.treeMeeting==GraduationExcursion.TreeMeeting.TYING,
                        "There is no coordinate notification until the ordinary tether sequence really completes");
                return;
            }
            notifiedTicks++;
            h.assertTrue(owner.atTree==1 && owner.treeNotice.npcId()<0 && owner.treeNotice.pages().getFirst().getContents() instanceof TranslatableContents msg
                            && Arrays.equals(msg.getArgs(),new Object[]{destination.root().getX(),destination.root().getY(),destination.root().getZ()})
                            && (session.phase==Phase.RETURNING || v.horse.leaderId()<0) && w.getBlockState(destination.strike()).is(Blocks.OAK_LOG)
                            && !session.confirmed && !calendar.demonstrationSeen(owner.getUUID()) && session.waitingTree(witness)==null,
                    "One private remote speech supplies the real tree coordinates after the original horse has been tied; nobody auto-confirms");
            if (notifiedTicks<=12) {
                h.assertTrue(owner.distanceToSqr(v.teacher)>48*48 && destination.root().equals(session.waitingTree(owner))
                                && session.phase==Phase.LEADING,
                        "The original student can retrieve the coordinates outside the ordinary party range");
                return;
            }
            if (plant) {
                if(!openedAtDusk) {
                    openedAtDusk=true;
                    w.setDayTime(session.day*24000+11999);
                    h.assertTrue(destination.root().equals(session.waitingTree(owner)),"The original day is open immediately before sunset");
                    w.setDayTime(session.day*24000+12000);
                    return;
                }
                h.assertTrue(session.phase==Phase.RETURNING && ExcursionTravel.returning(w) && session.waitingTree(owner)==null
                                && calendar.canRebook(owner.getUUID(),w.getDayTime()),"Dusk releases the meeting, its coordinates and its original departure");
                close(); h.succeed();
            } else if (session.phase==Phase.AWAITING_READY && session.readyPromptAt>=0) {
                h.assertTrue(owner.distanceToSqr(v.teacher)<16*16 && session.waitingTree(owner)==null && owner.atTree==1,
                        "On arriving by foot the student gets the normal confirmation prompt, with no duplicated coordinates");
                close(); h.succeed();
            }
        }

        private boolean ledgerHasNoTransfer() { return ExcursionTravelData.existing(w).outboundBreak==null; }

        @Override void close() {
            if(veto!=null){NeoForge.EVENT_BUS.unregister(veto);veto=null;}
            if(fieldChunk!=null && originalReferences!=null) fieldChunk.setAllReferences(originalReferences);
            super.close();
        }
    }
}
