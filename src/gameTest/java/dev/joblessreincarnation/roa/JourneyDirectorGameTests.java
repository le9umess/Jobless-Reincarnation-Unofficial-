package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.JourneyDirectorTree;
import dev.joblessreincarnation.encounter.JourneyTreant;
import dev.joblessreincarnation.encounter.StoneTreantEntity;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.JourneyDirectorAdmission;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Opening;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Step;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** White-box director tests on the flat server. Production admission, dialogue callbacks,
 * combat, checkpoints and actor lifetimes. No client or physical worldgen assertion. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyDirectorGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_test_journey_pad", UUID::compareTo, 2380);
    private static final String LINE = "dialogue.jobless_reincarnation.journey.";
    private static final String NEXT = "dialogue.jobless_reincarnation.roa_event.next";
    private static final String JOIN = "dialogue.jobless_reincarnation.migurd.party.choice.join";

    @GameTest(template = "empty", batch = "journeyDistantStone", timeoutTicks = 2400)
    public static void aVisibleStoneIsNotAnAnswerOrAnEarlyRendezvous(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            var p=f.a.p;
            f.bind(false);
            f.northOfStone(p,49);
            f.preview(now);
            h.assertTrue(f.get("opponent")==null && f.trees.isEmpty(),"No new stone beyond 48");
            f.northOfStone(p,48);
            f.preview(now+1);
            var tree=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(tree!=null && f.trees.size()==1 && tree.blockPosition().equals(f.route.quarry())
                    && f.pair()==null && !tree.shouldBeSaved(), "The real dormant mob precedes the party");
            var id=tree.getUUID();
            // The 48 -> 80 hysteresis applies to the mob only.
            long sample=now+1;
            for (int d : List.of(80,48,24)) {
                f.northOfStone(p,d);
                f.preview(++sample);
                h.assertTrue(f.get("opponent")==tree && f.w.getEntity(id)==tree, "Replaced early stone at "+d);
            }

            // Join on the original hot pad, then step outside the 11-block trigger while unanswered.
            p.stand(f.at.getBottomCenter(),0);
            journeyAt(f,now+10);
            h.assertTrue(Boolean.TRUE.equals(f.get("atStop")) && f.get("opponent")==tree && f.pair()!=null,
                    "Entering SCOUT recreated the preview");
            f.northOfStone(p,24);
            journeyAt(f,now+20);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && f.get("opponent")==tree,
                    "The unarmed tree must not hold companions 21 blocks from SCOUT");
            f.northOfStone(p,15);
            journeyAt(f,now+30);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && !tree.isRemoved(),"Twelve from SCOUT");
            p.stand(f.at.getBottomCenter(),0);
            journeyAt(f,now+40);
            h.assertTrue(Boolean.TRUE.equals(f.get("atStop")) && f.get("opponent")==tree, "Returned to the same stone");
            // The early-warning test follows the same gravity and support path as the
            // real actor. A single frozen no-gravity tick clears onGround without a fall.
            tree.setNoGravity(false);
            for (int tick=0; tick<4; tick++) tree.tick();
            h.assertTrue(tree.onGround() && tree.position().distanceToSqr(f.route.quarry().getBottomCenter())<.01,
                    "A live gravity-driven boulder must be resting on the fixture before combat");
            f.sameTree(tree,id,"before answer");
            h.assertTrue(!f.participates(p) && tree.visualPhase()==StoneTreantEntity.Motion.DORMANT && tree.getTarget()==null
                    && !tree.hurt(f.w.damageSources().playerAttack(p),100) && JourneyTreant.hits(tree)==0
                    && tree.getHealth()==tree.getMaxHealth() && f.wood()==0,"Pre-answer attack or wake");
            journeyOpening(f,false);
            f.sameTree(tree,id,"first answer");
            h.assertTrue(f.participates(p),"First answer did not authorize the original target");
            f.northOfStone(p,27);
            journeyAt(f,now+50);
            h.assertTrue(Boolean.TRUE.equals(f.get("atStop")) && f.get("opponent")==tree,
                    "Answered traveller lost a valid 28-block combat window");
            f.northOfStone(p,29);
            journeyAt(f,now+60);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && f.get("opponent")==tree
                    && !tree.hurt(f.w.damageSources().playerAttack(p),100),"Range exit means no attack, not despawn");
            p.stand(f.at.getBottomCenter(),0);
            journeyAt(f,now+70);
            f.sameTree(tree,id,"re-entry");
            h.assertTrue(!f.participates(p) && !tree.hurt(f.w.damageSources().playerAttack(p),100),
                    "Expired choice rearmed itself");
            journeyOpening(f,false);
            f.sameTree(tree,id,"renewed answer");
            h.assertTrue(f.participates(p),"Renewed choice was not accepted");
            boolean hit=tree.hurt(f.w.damageSources().playerAttack(p),100);
            h.assertTrue(hit,"Hit rejected after renewed answer, grounded="+tree.onGround()
                    +" health="+tree.getHealth()+" hits="+JourneyTreant.hits(tree)+" phase="+tree.visualPhase());
            h.assertTrue(tree.isDeadOrDying() && JourneyTreant.hits(tree)==1,"Expected one lethal hit");
            h.assertTrue(f.get("opponent")==tree && f.w.getEntity(id)==tree
                    && tree.getUUID().equals(id) && f.trees.size()==1,"Original body lost before settlement");
            journeyAt(f,now+71);
            f.checkStep(p,Step.CAMP);
            h.assertTrue(f.wood()>=1 && f.wood()<=2,"Missing committed yield");
            f.deathAnimation(tree);
        });
    }

    @GameTest(template = "empty", batch = "journeyStoneDistance", timeoutTicks = 2400)
    public static void stoneRetentionBelongsToEligibleReadersNotTheClosestVisitor(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            var a=f.a.p;
            var b=f.b.p;
            f.seed(b,Step.CAMP);
            f.bind(true);
            f.northOfStone(a,49);
            f.preview(now);
            h.assertTrue(f.trees.isEmpty(),"CAMP player forced a SCOUT encounter");
            f.northOfStone(a,48);
            f.preview(now+1);
            var old=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(old!=null && !old.isRemoved(),"Preview missing");
            f.northOfStone(a,80);
            f.preview(now+2);
            h.assertTrue(f.get("opponent")==old,"Removed on the 80-block boundary");
            f.northOfStone(a,81);
            f.preview(now+3);
            h.assertTrue(old.isRemoved() && f.get("opponent")==null && f.wood()==0
                    && !JourneyTreant.releaseLoot(old),"Wrong-stage bystander retained a tree or its loot");
            f.northOfStone(a,60);
            f.preview(now+4);
            h.assertTrue(f.get("opponent")==null,"No respawn in the hysteresis band");
            f.northOfStone(a,48);
            f.preview(now+5);
            var fresh=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(fresh!=null && fresh!=old && f.trees.size()==2, "No fresh stone after returning");
            f.a.close();
            h.assertTrue(fresh.isRemoved() && f.wood()==0 && !JourneyTreant.releaseLoot(fresh),
                    "Last SCOUT logout left a body");
            f.checkStep(b,Step.CAMP);
        });
    }

    @GameTest(template = "empty", batch = "journeySilentStone", timeoutTicks = 2400)
    public static void distantObstructionIsSilentAndClearingRestagesOneStone(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            var p=f.a.p;
            f.bind(false);
            f.northOfStone(p,36);
            var roof=f.route.quarry().above(2);
            var wall=f.route.scout().south().above();
            try {
                f.w.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
                for (int i=0;i<=220;i+=10) f.preview(now+i);
                h.assertTrue(f.trees.isEmpty() && (long)f.get("blockedSince")==-1
                        && !f.siteWarning(p) && journeyLineCount(p,"treant.peaceful_demo")==0,
                        "Started the encounter, timer or warning before reaching the stop");
                f.w.setBlock(roof,Blocks.AIR.defaultBlockState(),2);
                f.preview(now+230);
                var tree=(StoneTreantEntity)f.get("opponent");
                h.assertTrue(tree!=null && f.trees.size()==1,"Cleared site did not admit an early stone");
                f.w.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
                f.preview(now+231);
                h.assertTrue(tree.isRemoved() && f.wood()==0 && !f.siteWarning(p),"Bad transit obstruction cleanup");
                f.w.setBlock(roof,Blocks.AIR.defaultBlockState(),2);
                f.preview(now+241);
                h.assertTrue(f.get("opponent")!=null && f.trees.size()==2,"Repaired preview missing");
                var obscured=(StoneTreantEntity)f.get("opponent");
                f.w.setBlock(wall,Blocks.STONE.defaultBlockState(),2);
                h.assertTrue(!JourneyTreant.obstructed(f.w,f.route,obscured)
                        && JourneyTreant.obstructed(f.w,f.route,obscured,true),
                        "An approach wall outside the pad must distinguish preview from combat");
                f.preview(now+242);
                h.assertTrue(obscured.isRemoved() && f.wood()==0 && !f.siteWarning(p),"Ignored an approach wall");
                f.w.setBlock(wall,Blocks.AIR.defaultBlockState(),2);
                f.preview(now+252);
                h.assertTrue(f.get("opponent")!=null && f.trees.size()==3,"Restored sight line did not restage");
                p.stand(f.at.getBottomCenter(),0);
                journeyAt(f,now+260);
                f.w.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
                journeyAt(f,now+261);
                h.assertTrue(f.siteWarning(p) && (long)f.get("blockedSince")==now+261 && f.wood()==0,
                        "The real obstruction timer and warning should start on site");
                f.checkStep(p,Step.SCOUT);
            } finally {
                f.w.setBlock(wall,Blocks.AIR.defaultBlockState(),2);
                f.w.setBlock(roof,Blocks.AIR.defaultBlockState(),2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyPreviewPeers", timeoutTicks = 2400)
    public static void unansweredPeersShareOnePreviewWithoutSharingCombat(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            var a=f.a.p;
            var b=f.b.p;
            f.bind(true);
            f.northOfStone(a,48);
            f.northOfStone(b,52);
            f.preview(now);
            var tree=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(tree!=null,"A unveiled the stone");
            f.a.close();
            f.preview(now+1);
            h.assertTrue(f.get("opponent")==tree && f.trees.size()==1 && !tree.isRemoved(),
                    "B should retain the same unanswered stone");
            b.stand(f.at.north().getBottomCenter(),0);
            journeyAt(f,now+10);
            h.assertTrue(f.get("opponent")==tree && !tree.hurt(f.w.damageSources().playerAttack(b),100),
                    "Remaining reader inherited combat");
            f.checkStep(b,Step.SCOUT);
            f.b.close();
            h.assertTrue(tree.isRemoved() && f.wood()==0,"No reader, no stone");
        });
    }

    @GameTest(template = "empty", batch = "journeyDormantDifficulty", timeoutTicks = 2400)
    public static void earlyStoneNeverSurvivesPeacefulOrAnEndedLease(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            var p=f.a.p;
            f.bind(false);
            f.northOfStone(p,48);
            f.preview(now);
            var old=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(old!=null,"Expected an unanswered preview");
            var data=f.w.getServer().getWorldData();
            var original=data.getDifficulty();
            try {
                data.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL);
                f.preview(now+1);
                f.preview(now+220);
                h.assertTrue(old.isRemoved() && f.get("opponent")==null && f.trees.size()==1
                        && !JourneyTreant.releaseLoot(old) && journeyLineCount(p,"treant.peaceful_demo")==0,
                        "A distant peaceful transition credited, kept or spawned a tree");
            } finally {
                data.setDifficulty(original);
            }
            f.preview(now+221);
            var fresh=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(fresh!=null && fresh!=old,"Difficulty restoration did not restage");
            FirstFire.left(p);
            h.assertTrue(fresh.isRemoved() && !f.trips.containsKey(f.w),"Lease kept the preplaced body");
            p.stand(f.at.getBottomCenter(),0);
            f.bind(false);
            f.preview(now+222);
            var next=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(next!=null && next!=fresh && f.trees.size()==3 && f.wood()==0
                    && !next.hurt(f.w.damageSources().playerAttack(p),100),"Readmission must start dormant");
            f.checkStep(p,Step.SCOUT);
        });
    }

    @GameTest(template = "empty", batch = "journeyStoneFighter", timeoutTicks = 2400)
    public static void anUnansweredPeerCannotKeepAnAttackersWoundedStoneAfterLogout(GameTestHelper h) {
        run(h,2,f -> {
            long now=f.w.getGameTime();
            f.bind(true);
            f.preview(now);
            var tree=(StoneTreantEntity)f.get("opponent");
            journeyAt(f,now+10);
            f.join();
            journeyOpening(f,false);
            var a=f.a.p;
            var b=f.b.p;
            h.assertTrue(tree!=null && tree.hurt(f.w.damageSources().playerAttack(a),3F)
                    && tree.isAlive() && JourneyTreant.hits(tree)==1
                    && !tree.hurt(f.w.damageSources().playerAttack(b),100),"A single answer must stay personal");
            f.northOfStone(a,29);
            f.northOfStone(b,24);
            journeyAt(f,now+20);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && f.get("opponent")==tree
                    && !tree.hurt(f.w.damageSources().playerAttack(b),100),
                    "An unanswered player cannot extend the 28-block combat window");
            f.a.close();
            h.assertTrue(tree.isRemoved() && f.get("opponent")==null && !JourneyTreant.releaseLoot(tree)
                    && f.wood()==0,"Logout after a retreat transferred a wound");
            f.preview(now+21);
            var next=(StoneTreantEntity)f.get("opponent");
            h.assertTrue(next!=null && next!=tree && JourneyTreant.hits(next)==0
                    && next.getHealth()==next.getMaxHealth() && !next.hurt(f.w.damageSources().playerAttack(b),100),
                    "The remaining traveller needs a dormant, unclaimed stone");
            f.checkStep(b,Step.SCOUT);
        });
    }

    @GameTest(template = "empty", batch = "journeyUnready", timeoutTicks = 2400)
    public static void anUnreadyNonMemberCannotBlockAnotherTravellersFirstLease(GameTestHelper h) {
        run(h, 2, f -> {
            var a = f.a.p;
            var b = f.b.p;
            h.assertTrue(f.w.players().indexOf(a) < f.w.players().indexOf(b), "Fixture requires A before B");
            a.setOnGround(false);
            h.assertTrue(!VoyageService.safeActivity(a, false) && VoyageService.safeActivity(b, false)
                    && TurningPointGuard.ready(b), "Only B can take a party now");
            f.open(true);
            h.assertValueEqual(IslandJourney.escort(f.w), b.getDisplayName(), "An ineligible first reader cannot own the pair");
            a.setOnGround(true);
            f.tick();
            h.assertValueEqual(IslandJourney.escort(f.w), b.getDisplayName(), "A becoming ready cannot evict B");
        });
    }

    @GameTest(template = "empty", batch = "journeySwitch", timeoutTicks = 2400)
    public static void privateLeaveAndHandoffRevokeOldAnswers(GameTestHelper h) {
        run(h, 2, f -> {
            f.open(true);
            var a = f.a.p;
            var b = f.b.p;
            var first=f.pair();
            var guard=first.guide();
            f.contact(b,first.eris());
            var invite=f.choice(b,JOIN);
            b.answer(invite,1);
            h.assertFalse(NpcDialogues.reading(b),"Waiting does not admit a player");
            a.setShiftKeyDown(true);
            f.contact(a,guard);
            var leave=f.choice(a,LINE+"party.choice.stay");
            a.answer(leave,1);
            a.setShiftKeyDown(false);
            h.assertTrue(!IslandJourney.busy(f.w) && guard.isRemoved() && !IslandJourney.guiding(a),
                    "The old pair is gone before the next group appears");
            f.tick();
            h.assertTrue(IslandJourney.busy(f.w) && f.pair()!=first && f.pair().guide()!=guard
                    && b.getDisplayName().equals(IslandJourney.escort(f.w)), "Next group received a fresh lease");
            a.answer(leave,1);
            b.answer(invite,0);
            h.assertTrue(IslandJourney.busy(f.w) && !first.owns(f.pair().guide()),
                    "Replaying either answer does not touch this group");
            f.contact(a,f.pair().guide());
            f.choose(a,"dialogue.jobless_reincarnation.migurd.party.choice.rejoin");
            f.b.close();
            h.assertTrue(a.getDisplayName().equals(IslandJourney.escort(f.w)), "Only the rejoined reader remains");
            f.checkStep(a,Step.SCOUT);
        });
    }

    @GameTest(template = "empty", batch = "journeyMealGrant", timeoutTicks = 2400)
    public static void aFullBagAndRetriedTalkDoNotEatOrDuplicateTheMeal(GameTestHelper h) {
        run(h,3,f -> {
            var p = f.a.p;
            f.seed(p,Step.CAMP);
            f.open(false);
            var guide=f.pair().guide();
            var bag=p.getInventory();
            for(int n=0;n<bag.items.size();n++)
                bag.items.set(n,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE,64));
            int before = p.received(NpcDialoguePayload.class).size();
            h.assertTrue(IslandJourney.interact(p,guide) && JourneyProgress.read(p).canClaimMeat()
                    && campTalks(p,"camp.ruijerd_meat_full")==1, "The invitation survives a full bag");
            finishCampReply(f, p, guide, before, "camp.ruijerd_meat_full");
            bag.items.set(14,net.minecraft.world.item.ItemStack.EMPTY);
            before = p.received(NpcDialoguePayload.class).size();
            h.assertTrue(IslandJourney.interact(p,guide) && JourneyCamp.carrying(p)
                    && !JourneyProgress.read(p).canClaimMeat(), "A real portion was received");
            finishCampReply(f, p, guide, before, "camp.ruijerd_give_meat");
            var meat=DemonSupplies.get("raw_tortoise_meat");
            h.assertTrue(bag.getItem(14).is(meat) && bag.countItem(meat)==1, "One raw serving");
            bag.items.set(14,net.minecraft.world.item.ItemStack.EMPTY);
            before = p.received(NpcDialoguePayload.class).size();
            h.assertTrue(IslandJourney.interact(p,guide), "Ask again after removing the serving");
            finishCampReply(f, p, guide, before, "camp.arrive_tip");
            h.assertTrue(!JourneyCamp.carrying(p) && !JourneyProgress.read(p).canClaimMeat()
                    && campTalks(p,"camp.ruijerd_give_meat")==1, "No duplicate or inherited serving");
            f.checkStep(p,Step.CAMP);
        });
    }

    // Clicked entity owns reach and session. The speaker of these three lines is always Ruijerd.
    private static long campTalks(CampLessonProbe p, String suffix) {
        return p.received(NpcDialoguePayload.class).stream()
                .filter(m -> m.mode() == NpcDialoguePayload.Mode.TALK
                        && DialogueChannelChecks.hasPage(m, LINE + suffix)).count();
    }

    private static void finishCampReply(Fixture f, CampLessonProbe p, Mob anchor, int before,
                                        String suffix) throws Exception {
        var h = f.h;
        var packets = p.received(NpcDialoguePayload.class);
        h.assertTrue(packets.size() == before + 1 && NpcDialogues.reading(p), "One live reply to " + suffix);
        var reply = packets.getLast();
        String key = LINE + suffix;
        h.assertTrue(reply.mode() == NpcDialoguePayload.Mode.TALK && reply.npcId() == anchor.getId()
                && reply.npcUuid().equals(anchor.getUUID()) && reply.dimension().equals(f.w.dimension().location())
                && reply.speaker().equals(net.minecraft.network.chat.Component.translatable(
                        "entity.jobless_reincarnation.ruijerd_superdia"))
                && reply.pages().equals(List.of(net.minecraft.network.chat.Component.translatable(key)))
                && p.notices(key) == 0 && roadHints(p, key) == 0, "Camp speaker, anchor or channel: " + key);
        // Claiming meat replaces the progress snapshot. A guard bound to the old turn closes on Post.
        NpcDialogues.tick(new ServerTickEvent.Post(() -> true, f.w.getServer()));
        h.assertTrue(NpcDialogues.reading(p) && p.lastTurn() == reply, "Reply expired immediately: " + key);
        p.answer(reply, reply.choices().isEmpty()
                ? dev.joblessreincarnation.network.NpcDialogueChoicePayload.CLOSE : 0);
        var closed = p.lastTurn();
        h.assertTrue(!NpcDialogues.reading(p) && closed.mode() == NpcDialoguePayload.Mode.CLOSE
                && closed.sessionId().equals(reply.sessionId()) && closed.revision() > reply.revision()
                && p.received(NpcDialoguePayload.class).size() == before + 2, "Finish exactly one reply: " + key);
        f.checkStep(p, Step.CAMP);
    }

    @GameTest(template = "empty", batch = "journeyCampErisReply", timeoutTicks = 2400)
    public static void clickingErisAtNightKeepsRuijerdsVoiceAndTheGiftPrivate(GameTestHelper h) {
        run(h, 3, f -> {
            var peer = f.a.p;
            var p = f.b.p;
            f.seed(peer, Step.CAMP);
            f.seed(p, Step.CAMP);
            f.open(true);
            f.join();
            var eris = f.pair().eris();
            var peerCheckpoint = JourneyProgress.read(peer);
            int peerPackets = peer.received(NpcDialoguePayload.class).size();
            var meat = DemonSupplies.get("raw_tortoise_meat");
            var bag = p.getInventory();
            for (int n = 0; n < bag.items.size(); n++)
                bag.items.set(n, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE, 64));
            for (String suffix : List.of("camp.ruijerd_meat_full", "camp.ruijerd_give_meat", "camp.arrive_tip")) {
                if (suffix.equals("camp.ruijerd_give_meat")) bag.items.set(14, net.minecraft.world.item.ItemStack.EMPTY);
                int before = p.received(NpcDialoguePayload.class).size();
                h.assertTrue(NpcDialogues.validSpeaker(p, eris) && !p.isShiftKeyDown(), "Normal click on Eris");
                var click = net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteractSpecific(
                                p, net.minecraft.world.InteractionHand.MAIN_HAND, eris, Vec3.ZERO));
                h.assertTrue(click.isCanceled(), "Journey must consume the click");
                finishCampReply(f, p, eris, before, suffix);
                boolean full = suffix.equals("camp.ruijerd_meat_full");
                h.assertTrue(JourneyProgress.read(p).canClaimMeat() == full && bag.countItem(meat) == (full ? 0 : 1)
                        && campTalks(p, suffix) == 1, "Only the requester receives one portion: " + suffix);
                h.assertTrue(peer.received(NpcDialoguePayload.class).size() == peerPackets
                        && !NpcDialogues.reading(peer) && peer.getInventory().countItem(meat) == 0
                        && JourneyProgress.read(peer).equals(peerCheckpoint), "No reply or grant leaked to the peer");
            }
        });
    }

    @GameTest(template = "empty", batch = "journeySharedWood", timeoutTicks = 2400)
    public static void twoConfirmedReadersReceiveOneRollAndTheirOwnLine(GameTestHelper h) {
        run(h, 2, f -> {
            f.open(true);
            f.join();
            var tree = f.tree();
            var a = f.a.p;
            var b = f.b.p;
            f.contact(b, f.pair().eris());
            f.choose(b, NEXT);
            f.choose(b, LINE+"treant.choice.player_first");
            journeyOpening(f, false);
            h.assertTrue(tree.hurt(f.w.damageSources().playerAttack(a),100) && tree.isDeadOrDying(), "Lethal attack");
            f.tick();
            f.tick();
            for (var reader : List.of(a,b)) {
                f.checkStep(reader,Step.CAMP);
                h.assertTrue(journeyLineCount(reader,"treant.ruijerd_soothe")==1
                        && journeyLineCount(reader,"treant.eris_upset")==1, "One dry pair for each participant");
            }
            var drops = f.w.getEntitiesOfClass(ItemEntity.class, new AABB(f.at).inflate(7),
                    item -> item.getItem().is(DemonSupplies.get("treant_dry_wood")));
            h.assertTrue(drops.size()==1 && f.wood()>=1 && f.wood()<=2 && journeyWetWood(f)==0,
                    "Two readers should share one actual stack");
            f.deathAnimation(tree);
        });
    }

    @GameTest(template = "empty", batch = "journeyNoWood", timeoutTicks = 2400)
    public static void deniedWoodDoesNotCreditOrNotifyTheUnansweredVisitor(GameTestHelper h) {
        run(h, 2, f -> {
            var tree=f.lethal();
            var rule=f.w.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBLOOT);
            boolean old=rule.get();
            try {
                rule.set(false,null);
                f.tick();
            } finally { rule.set(old,null); }
            f.tick();
            f.checkStep(f.a.p,Step.CAMP);
            f.checkStep(f.b.p,Step.SCOUT);
            h.assertTrue(journeyLineCount(f.a.p,"treant.ruijerd_soothe_no_wood")==1
                    && journeyLineCount(f.a.p,"treant.ruijerd_soothe")==0
                    && journeyLineCount(f.a.p,"treant.eris_upset")==1
                    && journeyLineCount(f.b.p,"treant.ruijerd_soothe_no_wood")==0
                    && journeyLineCount(f.b.p,"treant.eris_upset")==0
                    && f.wood()==0 && journeyWetWood(f)==0,"Personal empty yield with no re-roll");
            f.deathAnimation(tree);
        });
    }

    @GameTest(template = "empty", batch = "journeyFastKill", timeoutTicks = 2400)
    public static void onlyAnsweredTravellersClearAndDeathSettlesOnce(GameTestHelper h) {
        run(h, 2, f -> {
            f.kill();
            var old = f.pair();
            var guard = old.guide();
            var eris = old.eris();
            f.b.close();
            h.assertTrue(IslandJourney.busy(f.w) && old.owns(guard) && old.owns(eris),
                    "A peer logout cannot discard an active party");
            FirstFire.left(f.a.p);
            h.assertTrue(!IslandJourney.busy(f.w) && !IslandJourney.guiding(f.a.p)
                    && guard.isRemoved() && eris.isRemoved(), "Last visitor must release the lease");
            f.open(false);
            f.checkStep(f.a.p, Step.CAMP);
            h.assertTrue(JourneyProgress.read(f.a.p).opening() == Opening.PLAYER,
                    "Reopening retains the actual opening and never asks the player to kill twice");
        });
    }

    /** Regression: a faster party member cannot strand the unanswered participant at SCOUT. */
    @GameTest(template = "empty", batch = "journeyCatchup", timeoutTicks = 2400)
    public static void unansweredMemberStillHasAScoutTurnAfterFastKill(GameTestHelper h) {
        run(h, 2, f -> {
            f.kill();
            f.tick();
            f.checkStep(f.b.p, Step.SCOUT);
            h.assertTrue("SCOUT".equals(String.valueOf(f.get("movingTo"))),
                    "A finished leader took both actors to NIGHT while the nearby joined reader still needs SCOUT");
            var guide = f.pair().guide();
            h.assertTrue(guide != null && NpcDialogues.validSpeaker(f.a.p, guide)
                    && IslandJourney.interact(f.a.p, guide) && !NpcDialogues.reading(f.a.p),
                    "The faster leader may ask while a peer is still at the quarry");
            var hints = (List<?>) field(CampLessonProbe.class, "hints").get(f.a.p);
            h.assertTrue(!hints.isEmpty()
                    && hints.getLast() instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket message
                    && message.overlay()
                    && message.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents line
                    && line.getKey().equals("message.jobless_reincarnation.journey.wait_teammate")
                    && line.getArgs().length == 1 && f.b.p.getDisplayName().equals(line.getArgs()[0]),
                    "Name the traveller who still needs SCOUT, not the reader asking about NIGHT");
            f.tree();
            f.contact(f.b.p, f.pair().eris());
            f.choose(f.b.p, NEXT);
            var prompt = f.choice(f.b.p, LINE + "treant.choice.player_first");
            h.assertTrue(prompt.choices().size() == 2 && DialogueChannelChecks.contains(prompt.choices().get(1),
                    LINE + "treant.choice.eris_first"), "Retry must restore both opening choices");
        });
    }

    @GameTest(template = "empty", batch = "journeyDisconnect", timeoutTicks = 2400)
    public static void logoutBetweenLethalHitAndPostCannotSignForTheOtherReader(GameTestHelper h) {
        run(h, 2, f -> {
            var tree = f.lethal();
            f.a.close();
            f.tick();
            f.checkStep(f.b.p, Step.SCOUT);
            h.assertTrue(tree.isRemoved() && f.wood() == 0,
                    "No credited participant remains for a wood drop or the stale defeat");
        });
    }

    @GameTest(template = "empty", batch = "journeyNight", timeoutTicks = 2400)
    public static void mealWitnessAndSecondStopConversationStayPersonal(GameTestHelper h) {
        run(h, 3, f -> {
            f.seed(f.a.p, Step.CAMP);
            f.seed(f.b.p, Step.CAMP);
            f.open(true);
            var a = f.a.p;
            var b = f.b.p;
            f.join();
            var guide = f.pair().guide();
            var eris = f.pair().eris();
            // The fire's completion hook is the boundary here, not a recipe test.
            b.stand(f.route.hearth().north(25).getBottomCenter(), 0);
            IslandJourney.served(f.w, f.route.hearth().south(20));
            f.checkStep(a, Step.CAMP);
            // Cooking can finish while a companion is a fraction short of the final seat.
            var stop = field(IslandJourney.class,"atStop");
            stop.setBoolean(f.director,false);
            IslandJourney.served(f.w, f.route.hearth());
            f.checkStep(a, Step.MEAL);
            f.checkStep(b, Step.CAMP);
            IslandJourney.served(f.w, f.route.hearth());
            f.checkStep(a, Step.MEAL);
            f.checkStep(b, Step.CAMP);
            stop.setBoolean(f.director,true);
            f.contact(a, guide);
            var meal = f.choice(a, LINE + "camp.choice.eat_up");
            b.answer(meal, 0);
            f.checkStep(a, Step.MEAL);
            f.choose(a, LINE + "camp.choice.eat_up");
            f.checkStep(a, Step.SPEAR);
            f.contact(a, guide);
            f.choose(a, LINE + "camp.choice.rest_for_pass");
            var last = f.choice(a, NEXT);
            f.b.close();
            FirstFire.left(a);
            h.assertTrue(guide.isRemoved() && eris.isRemoved() && !IslandJourney.busy(f.w),
                    "No pair retained after an interrupted night conversation");
            f.open(false);
            a.answer(last, 0);
            f.checkStep(a, Step.SPEAR);
            f.contact(a, f.pair().guide());
            f.choose(a, LINE + "camp.choice.rest_for_pass");
            f.choose(a, NEXT);
            f.checkStep(a, Step.CLIMB);
        });
    }

    @GameTest(template = "empty", batch = "journeyColdPassOwner", timeoutTicks = 2400)
    public static void aTrackedPassKeepsThePartyUntilEachTravellerCanRecordArrival(GameTestHelper h) {
        run(h, 4, true, f -> {
            var p = f.a.p;
            p.stand(f.at.north(5).getBottomCenter(), 0);
            f.seed(p, Step.CLIMB);
            f.open(false);
            f.checkStep(p, Step.CLIMB);

            var party = f.pair();
            var guide = party.guide();
            var eris = party.eris();
            var a = f.at.east(9).north(2);
            var b = f.at.east(9).south(2);
            var history = journeyReceipt(f, p);
            byte[] before = Files.readAllBytes(history);
            String invalid = "message.jobless_reincarnation.voyage.record_invalid";
            long warnings = p.notices(invalid);
            long now = f.w.getGameTime();
            for (var feet : List.of(a, b))
                h.assertTrue(f.w.getBlockState(feet.below()).isAir(), "Empty neighbouring test floor");
            try {
                for (var feet : List.of(a, b)) f.w.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 2);
                guide.moveTo(a.getBottomCenter());
                eris.moveTo(b.getBottomCenter());
                guide.setOnGround(true);
                eris.setOnGround(true);
                p.stand(f.at.getBottomCenter(), 0);
                var feet = p.position();
                var traveller = ((Map<?, ?>) f.get("reading")).get(p);
                h.assertTrue(traveller != null && ((java.util.Collection<?>) f.get("members")).contains(traveller)
                        && party.owns(guide) && party.owns(eris) && p.onGround()
                        && f.route.pass().closerToCenterThan(feet, 4)
                        && f.w.isPositionEntityTicking(guide.blockPosition())
                        && f.w.isPositionEntityTicking(eris.blockPosition()),
                        "Grounded member at the pass with both actors still in the neighbouring hot chunk");

                withTrackedJourneyCell(f, f.at, test -> {
                    journeyAt(test, now + 1);
                    h.assertTrue(p.notices(invalid) == warnings, "Entity promotion is not a corrupt save");
                    test.checkStep(p, Step.CLIMB);
                    h.assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(history)),
                            "The cold sample must leave the exact journal bytes intact");
                    h.assertTrue(((Map<?, ?>) test.get("reading")).get(p) == traveller
                            && ((java.util.Collection<?>) test.get("members")).contains(traveller)
                            && test.pair() == party && party.owns(guide) && party.owns(eris),
                            "The same member and pair survive the cold sample");
                });

                h.assertTrue(p.position().equals(feet) && p.onGround(), "No additional movement or input");
                journeyAt(f, now + 2);
                f.checkStep(p, Step.VIEWED);
                byte[] committed = Files.readAllBytes(history);
                h.assertTrue(!java.util.Arrays.equals(before, committed)
                        && p.notices(invalid) == warnings
                        && ((Map<?, ?>) f.get("reading")).get(p) == traveller
                        && ((java.util.Collection<?>) f.get("members")).contains(traveller) && f.pair() == party,
                        "The same member records VIEWED once the same feet tick");
                journeyAt(f, now + 3);
                h.assertTrue(java.util.Arrays.equals(committed, Files.readAllBytes(history)),
                        "Already viewed makes no further journal change");
            } finally {
                for (var feet : List.of(a, b)) f.w.setBlock(feet.below(), Blocks.AIR.defaultBlockState(), 2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyColdNightNotice", timeoutTicks = 2400)
    public static void theNightUnavailableNoticeWaitsForTheLeaderAndCampButStillReportsABrokenSite(GameTestHelper h) {
        run(h, 3, true, f -> {
            var p = f.a.p;
            var outside = f.at.north(16);
            var approaching = f.at.north(9);
            for (var feet : List.of(outside, approaching))
                h.assertTrue(f.w.getBlockState(feet.below()).isAir(), "Empty test approach");
            try {
                for (var feet : List.of(outside, approaching))
                    f.w.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 2);
                p.stand(outside.getBottomCenter(), 0);
                f.seed(p, Step.CAMP);
                f.bind(false);
                f.tick();
                h.assertTrue(IslandJourney.busy(f.w) && !f.siteWarning(p), "Party starts outside the camp radius");
                var member = ((Map<?, ?>) f.get("reading")).get(p);
                h.assertTrue(member != null && ((java.util.Collection<?>) f.get("members")).contains(member),
                        "A real member is following the night route");

                // Remove the real synthetic support under every roadside seat. The outer pad owns cleanup.
                for (var floor : BlockPos.betweenClosed(f.at.offset(-3, -1, -3), f.at.offset(3, -1, 3)))
                    f.w.setBlock(floor, Blocks.AIR.defaultBlockState(), 2);
                p.stand(approaching.getBottomCenter(), 0);
                h.assertTrue(f.w.isPositionEntityTicking(p.blockPosition())
                        && f.w.isPositionEntityTicking(f.route.hearth())
                        && !p.chunkPosition().equals(new ChunkPos(f.route.camp())),
                        "The leader and both destination markers start in different hot chunks");
                long now = f.w.getGameTime();

                withTrackedJourneyCell(f, f.route.camp(), test -> {
                    h.assertTrue(test.w.isPositionEntityTicking(p.blockPosition())
                            && !test.w.isPositionEntityTicking(test.route.hearth()), "Only the destination is cold");
                    journeyAt(test, now + 10);
                    h.assertTrue(!test.siteWarning(p), "An unready camp must not warn");
                });
                withTrackedJourneyCell(f, p.blockPosition(), test -> {
                    h.assertTrue(test.w.isPositionEntityTicking(test.route.camp())
                            && test.w.isPositionEntityTicking(test.route.hearth()), "Only the leader is cold");
                    journeyAt(test, now + 20);
                    h.assertTrue(!test.siteWarning(p), "An unready leader must not warn");
                });

                journeyAt(f, now + 30);
                h.assertTrue(f.siteWarning(p) && ((java.util.Collection<?>) f.get("members")).contains(member),
                        "After both chunks become active, a physically broken site still warns its member");
                f.checkStep(p, Step.CAMP);
            } finally {
                for (var feet : List.of(outside, approaching))
                    f.w.setBlock(feet.below(), Blocks.AIR.defaultBlockState(), 2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyColdQuarrySeats", timeoutTicks = 2400)
    public static void quarrySeatWarningWaitsForTickingButStillReportsBrokenFooting(GameTestHelper h) {
        run(h, 2, true, f -> verifyFixedStopWarning(f, f.route.scout(), Step.SCOUT));
    }

    @GameTest(template = "empty", batch = "journeyColdPassSeats", timeoutTicks = 2400)
    public static void passSeatWarningWaitsForTickingButStillReportsBrokenFooting(GameTestHelper h) {
        run(h, 4, true, f -> verifyFixedStopWarning(f, f.route.pass(), Step.CLIMB));
    }

    private static void verifyFixedStopWarning(Fixture f, BlockPos aim, Step checkpoint) throws Exception {
        var p = f.a.p;
        var approaching = aim.north(9);
        // Start outside both approach radii while keeping the player's staging chunk warm.
        var outside = approaching.above(64);
        for (var feet : List.of(outside, approaching))
            f.h.assertTrue(f.w.getBlockState(feet.below()).isAir(), "Empty test approach");
        try {
            for (var feet : List.of(outside, approaching))
                f.w.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 2);
            if (checkpoint == Step.CLIMB) f.seed(p, checkpoint);
            p.stand(outside.getBottomCenter(), 0);
            f.bind(false);
            f.tick();
            var member = ((Map<?, ?>) f.get("reading")).get(p);
            var members = (java.util.Collection<?>) f.get("members");
            f.h.assertTrue(member != null && members.contains(member) && !f.siteWarning(p),
                    "A member starts outside the fixed stop without a site warning");
            f.checkStep(p, checkpoint);

            // Strip support under the real side seats and the pass cover. The test pad owns cleanup.
            for (var floor : BlockPos.betweenClosed(aim.offset(-3, -1, -3), aim.offset(3, -1, 3)))
                f.w.setBlock(floor, Blocks.AIR.defaultBlockState(), 2);
            p.stand(approaching.getBottomCenter(), 0);
            f.h.assertTrue(f.w.isPositionEntityTicking(p.blockPosition()) && f.w.isPositionEntityTicking(aim)
                    && !p.chunkPosition().equals(new ChunkPos(aim)), "Leader and stop start in different hot chunks");
            long now = f.w.getGameTime();

            withTrackedJourneyCell(f, aim, test -> {
                f.h.assertTrue(test.w.isPositionEntityTicking(p.blockPosition()), "Only the stop is unready");
                journeyAt(test, now + 10);
                f.h.assertTrue(!test.siteWarning(p) && members.contains(member),
                        "An unready fixed stop must not warn or release its member");
            });
            withTrackedJourneyCell(f, p.blockPosition(), test -> {
                f.h.assertTrue(test.w.isPositionEntityTicking(aim), "Only the leader is unready");
                journeyAt(test, now + 20);
                f.h.assertTrue(!test.siteWarning(p) && members.contains(member),
                        "An unready leader must not receive a fixed-stop warning");
            });

            journeyAt(f, now + 30);
            f.h.assertTrue(f.siteWarning(p) && members.contains(member),
                    "With both chunks ticking, the same broken site still warns its member");
            f.checkStep(p, checkpoint);
        } finally {
            for (var feet : List.of(outside, approaching))
                f.w.setBlock(feet.below(), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    @GameTest(template = "empty", batch = "journeyColdSiteProbe", timeoutTicks = 2400)
    public static void checkingAColdJourneySiteDoesNotRequestAChunk(GameTestHelper h) {
        run(h, 4, f -> {
            var probe = IslandJourney.class.getDeclaredMethod("siteActive", ServerLevel.class, BlockPos.class);
            probe.setAccessible(true);
            var cold = f.at.offset(16_384, 0, 16_384);
            var cell = new ChunkPos(cold);
            var source = f.w.getChunkSource();
            var tickets = net.minecraft.server.level.DistanceManager.class
                    .getDeclaredMethod("getTicketDebugString", long.class);
            tickets.setAccessible(true);
            var manager = source.chunkMap.getDistanceManager();
            for (int i = 0; i < 2; i++) {
                h.assertTrue(!f.w.areEntitiesLoaded(cell.toLong()) && source.getChunkNow(cell.x, cell.z) == null
                        && source.chunkMap.getVisibleChunkIfPresent(cell.toLong()) == null
                        && "no_ticket".equals(tickets.invoke(manager, cell.toLong())),
                        "Cold control has no loaded chunk, entity data or ticket");
                if (i == 0)
                    h.assertTrue(Boolean.TRUE.equals(probe.invoke(null, f.w, f.at))
                            && Boolean.FALSE.equals(probe.invoke(null, f.w, cold)), "Only the hot cell is ready");
            }
        });
    }

    private static Path journeyReceipt(Fixture f, ServerPlayer p) {
        return f.w.getServer().getWorldPath(LevelResource.ROOT).resolve("data/jobless_journey")
                .resolve(p.getUUID() + ".dat");
    }

    @SuppressWarnings("unchecked")
    private static void withTrackedJourneyCell(Fixture f, BlockPos feet, Case test) throws Exception {
        var cell = new ChunkPos(feet);
        var manager = (net.minecraft.world.level.entity.PersistentEntitySectionManager<Entity>)
                field(ServerLevel.class, "entityManager").get(f.w);
        var source = f.w.getChunkSource();
        var full = source.getChunkNow(cell.x, cell.z);
        f.h.assertTrue(full != null && f.w.areEntitiesLoaded(cell.toLong()) && f.w.isPositionEntityTicking(feet),
                "Start from an isolated ticking chunk");
        try {
            manager.updateChunkStatus(cell, net.minecraft.server.level.FullChunkStatus.FULL);
            f.h.assertTrue(source.getChunkNow(cell.x, cell.z) == full && f.w.areEntitiesLoaded(cell.toLong())
                    && !f.w.isPositionEntityTicking(feet), "Loaded and tracked, with entity ticking pending");
            test.run(f);
        } finally {
            manager.updateChunkStatus(cell, net.minecraft.server.level.FullChunkStatus.ENTITY_TICKING);
        }
        f.h.assertTrue(f.w.isPositionEntityTicking(feet), "Restore original entity ticking status");
    }

    @GameTest(template = "empty", batch = "journeyPass", timeoutTicks = 2400)
    public static void thePassRequiresPersonalFeetAndEachLastAnswer(GameTestHelper h) {
        run(h, 4, f -> {
            var a = f.a.p;
            var b = f.b.p;
            f.seed(a, Step.CLIMB);
            f.seed(b, Step.CLIMB);
            f.open(true);
            f.join();
            var guide = f.pair().guide();
            var eris = f.pair().eris();
            f.checkStep(a, Step.VIEWED);
            b.stand(f.at.north(5).getBottomCenter(), 0);
            f.tick();
            f.checkStep(b, Step.CLIMB);
            b.stand(f.at.north().getBottomCenter(), 0);
            b.setOnGround(false);
            f.tick();
            f.checkStep(b, Step.CLIMB);
            b.setOnGround(true);
            f.tick();
            f.checkStep(b, Step.VIEWED);
            var last = f.pass(a);
            b.answer(last, 0);
            f.checkStep(a, Step.VIEWED);
            f.checkStep(b, Step.VIEWED);
            f.choose(a, NEXT);
            f.checkStep(a, Step.COMPLETE);
            f.checkStep(b, Step.VIEWED);
            h.assertTrue(IslandJourney.busy(f.w) && f.pair().owns(guide), "Second visitor still needs the pair");
            f.pass(b);
            f.choose(b, NEXT);
            f.checkStep(b, Step.COMPLETE);
            h.assertTrue(!IslandJourney.busy(f.w) && !guide.isRemoved() && !eris.isRemoved()
                    && !IslandJourney.guiding(a) && !IslandJourney.guiding(b) && f.pair()==null,
                    "No lease or marker, both original actors stay for the walk");
            var exit=(JourneyReturn)f.get("walkBack");
            String back = FirstFire.MSG + "back_to_camp";
            long ownHints = roadHints(b,back), otherHints = roadHints(a,back);
            var before = JourneyProgress.read(b);
            h.assertTrue(exit!=null && exit.owns(guide) && exit.owns(eris)
                    && NpcDialogues.validSpeaker(b,eris) && IslandJourney.interact(b,eris)
                    && !NpcDialogues.reading(b) && roadHints(b,back)==ownHints+1
                    && roadHints(a,back)==otherHints && JourneyProgress.read(b).equals(before)
                    && !IslandJourney.busy(f.w) && f.get("walkBack")==exit,
                    "A nearby click points only that traveller to camp without another scene or lease");
            long start=f.w.getGameTime();
            journeyAt(f,start+1);
            h.assertTrue(!guide.isRemoved() && !eris.isRemoved() && f.get("walkBack")==exit, "Observed return");
            journeyAt(f,start+800);
            h.assertTrue(guide.isRemoved() && eris.isRemoved() && f.get("walkBack")==null, "End the return");
        });
    }

    @GameTest(template = "empty", batch = "journeyWaitClock", timeoutTicks = 2400)
    public static void journeyOnlyCountsARealQueueAndIncludesASingleStep(GameTestHelper h) {
        run(h, 2, f -> {
            f.open(false);
            var a=f.a.p;
            var b=f.b.p;
            long t=f.w.getGameTime();
            var pair=f.pair();
            journeyAt(f,t+6100);
            h.assertTrue(!IslandJourney.waiting(f.w) && f.pair()==pair && pair.guide()!=null,
                    "An idle solo reader must still have both companions after five minutes");
            f.admit(b);
            journeyAt(f,t+6120);
            h.assertFalse(IslandJourney.waiting(f.w), "A visitor is not a queue request");
            f.contact(b,pair.eris());
            b.answer(f.choice(b,JOIN),1);
            h.assertTrue(IslandJourney.waiting(f.w), "Missing genuine wait request");
            journeyAt(f,t+6130);
            h.assertTrue(f.pair()==pair, "Pre-queue idle time evicted the original party");
            walkCaseSegment(f,a,f.at.south());
            journeyAt(f,t+9720);
            journeyAt(f,t+9730);
            h.assertTrue(f.pair()==pair, "One step did not refresh activity");
            journeyAt(f,t+13310);
            h.assertTrue(f.pair()==pair,"Early timeout");
            journeyAt(f,t+13320);
            h.assertFalse(IslandJourney.busy(f.w),"Inactive owner never released the waiting pair");
            journeyAt(f,t+13330);
            h.assertTrue(b.getDisplayName().equals(IslandJourney.escort(f.w)) && f.pair()!=pair
                    && !IslandJourney.waiting(f.w),"New owner counted as a waiter");
            f.checkStep(a,Step.SCOUT);
            f.checkStep(b,Step.SCOUT);
        });
    }

    @GameTest(template = "empty", batch = "journeyWaitCancel", timeoutTicks = 2400)
    public static void journeyWaiterLogoutDisarmsAnIdleTimeout(GameTestHelper h) {
        run(h,2,f -> {
            f.open(true);
            var pair=f.pair();
            f.contact(f.b.p,pair.eris());
            f.b.p.answer(f.choice(f.b.p,JOIN),1);
            long t=f.w.getGameTime();
            journeyAt(f,t+10);
            f.b.close();
            journeyAt(f,t+3620);
            h.assertTrue(!IslandJourney.waiting(f.w) && f.pair()==pair && pair.owns(pair.guide()),
                    "Departed waiter held an idle timer");
        });
    }

    @GameTest(template = "empty", batch = "journeyQuarryFallback", timeoutTicks = 2400)
    public static void journeyBlockedQuarryResetsOnRepairAndRequiresEachAnswer(GameTestHelper h) {
        run(h,2,f -> {
            f.open(true);
            f.join();
            var a=f.a.p;
            var b=f.b.p;
            long t=f.w.getGameTime();
            var hole=f.route.quarry().below();
            h.assertTrue(f.w.getBlockState(hole).is(Blocks.STONE),"Expected ordinary test floor");
            try {
                f.w.setBlock(hole,Blocks.AIR.defaultBlockState(),2);
                journeyAt(f,t);
                journeyOpening(f,false);
                for (int i=1;i<=199;i++) journeyAt(f,t+i);
                f.checkStep(a,Step.SCOUT);
                h.assertTrue(journeyLineCount(a,"treant.peaceful_demo")==0,"Early fallback");
                f.w.setBlock(hole,Blocks.ANDESITE.defaultBlockState(),2);
                journeyAt(f,t+200);
                h.assertTrue((long)f.get("blockedSince")==-1,"Dry replacement did not reset the obstruction");
                f.checkStep(a,Step.SCOUT);
                f.w.setBlock(hole,Blocks.AIR.defaultBlockState(),2);
                for (int i=201;i<401;i++) journeyAt(f,t+i);
                f.checkStep(a,Step.SCOUT);
                journeyAt(f,t+401);
                journeyAt(f,t+402);
                h.assertTrue(JourneyProgress.read(a).opening()==Opening.PEACEFUL
                        && journeyLineCount(a,"treant.peaceful_demo")==1 && f.get("opponent")==null
                        && f.wood()==0 && journeyWetWood(f)==0, "One loot-free demonstration after 200 blocked ticks");
                f.checkStep(a,Step.CAMP);
                f.checkStep(b,Step.SCOUT);
                h.assertTrue(journeyLineCount(b,"treant.peaceful_demo")==0,"Unanswered player received credit");
            } finally {
                f.w.setBlock(hole,Blocks.STONE.defaultBlockState(),2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyQuarryChanged", timeoutTicks = 2400)
    public static void journeyWoundedTreeCannotStrandItsParticipantOrLeaveWood(GameTestHelper h) {
        run(h,2,f -> {
            f.open(false);
            var a=f.a.p;
            var tree=f.tree();
            journeyOpening(f,false);
            long t=f.w.getGameTime();
            h.assertTrue(tree.hurt(f.w.damageSources().playerAttack(a),2),"Real wound");
            var roof=f.route.quarry().above(2);
            try {
                f.w.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
                for (int i=0;i<200;i++) journeyAt(f,t+i);
                h.assertTrue(tree.isRemoved() && !JourneyTreant.releaseLoot(tree),"Invalid tree paid");
                f.checkStep(a,Step.SCOUT);
                journeyAt(f,t+200);
                f.checkStep(a,Step.CAMP);
                h.assertTrue(f.wood()==0 && journeyWetWood(f)==0
                        && JourneyProgress.read(a).opening()==Opening.PEACEFUL, "Demo mistaken for combat");
            } finally {
                f.w.setBlock(roof,Blocks.AIR.defaultBlockState(),2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyFailureDelay", timeoutTicks = 2400)
    public static void journeyFailureClosesTheLeaseAndWaitsTwoHundredTicks(GameTestHelper h) {
        run(h,2,f -> {
            f.open(false);
            var pair=f.pair();
            var guard=pair.guide();
            var tree=f.tree();
            long t=f.w.getGameTime();
            var failure=IslandJourney.class.getDeclaredMethod("backOff",ServerLevel.class,IslandJourney.class,long.class);
            failure.setAccessible(true);
            try {
                failure.invoke(null,f.w,f.director,t);
                h.assertTrue(guard.isRemoved() && tree.isRemoved() && f.wood()==0 && !f.trips.containsKey(f.w),
                        "Failed trip retained an actor or loot");
                h.assertTrue(IslandJourney.retryPending(f.w,t) && IslandJourney.retryPending(f.w,t+199),
                        "Immediate director rebuild");
                f.tick();
                h.assertFalse(f.trips.containsKey(f.w),"Rebuilt in the retry interval");
                h.assertFalse(IslandJourney.retryPending(f.w,t+200),"Did not reopen after 200 ticks");
                f.open(false);
                h.assertTrue(f.pair()!=pair && IslandJourney.busy(f.w),"No fresh lease");
                f.checkStep(f.a.p,Step.SCOUT);
            } finally {
                IslandJourney.retryPending(f.w,t+200);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyDifficulty", timeoutTicks = 2400)
    public static void journeySwitchingDifficultyDisarmsBothOldChoices(GameTestHelper h) {
        run(h,2,f -> {
            var data=f.w.getServer().getWorldData();
            var original=data.getDifficulty();
            long t=f.w.getGameTime();
            try {
                f.open(false);
                var old=f.tree();
                journeyOpening(f,false);
                data.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL);
                journeyAt(f,t+1);
                h.assertTrue(old.isRemoved() && !JourneyTreant.releaseLoot(old),"Switch produced loot");
                journeyAt(f,t+50);
                f.checkStep(f.a.p,Step.SCOUT);
                journeyOpening(f,true);
                data.setDifficulty(original);
                journeyAt(f,t+51);
                var fresh=f.tree();
                h.assertFalse(fresh.hurt(f.w.damageSources().playerAttack(f.a.p),100),
                        "Demonstration choice armed live combat");
                f.checkStep(f.a.p,Step.SCOUT);
                h.assertTrue(f.wood()==0 && journeyWetWood(f)==0,"Difficulty switch paid");
            } finally {
                data.setDifficulty(original);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyRoadTalkScout", timeoutTicks = 3000)
    public static void closeConversationOnTheWayToTheQuarry(GameTestHelper h) {
        new RoadReaders(h, Step.SCOUT, "scout", "SCOUT").start();
    }

    @GameTest(template = "empty", batch = "journeyRoadTalkCamp", timeoutTicks = 3000)
    public static void closeConversationOnTheWayToDinner(GameTestHelper h) {
        new RoadReaders(h, Step.CAMP, "camp", "NIGHT").start();
    }

    @GameTest(template = "empty", batch = "journeyRoadTalkPass", timeoutTicks = 3000)
    public static void closeConversationOnTheWayToThePass(GameTestHelper h) {
        new RoadReaders(h, Step.CLIMB, "pass", "PASS").start();
    }

    private static final String TOO_FAR = "message.jobless_reincarnation.migurd.move_closer";
    private static final String WALKING = "message.jobless_reincarnation.migurd.still_walking";
    private static final String CATCH_UP = "message.jobless_reincarnation.journey.wait_teammate";

    private static long roadHints(CampLessonProbe p, String key) throws ReflectiveOperationException {
        var hints = (List<?>)field(CampLessonProbe.class, "hints").get(p);
        return hints.stream().filter(o -> o instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket m
                && m.overlay() && DialogueChannelChecks.contains(m.content(), key)).count();
    }

    @GameTest(template = "empty", batch = "journeyRoadTalkPriority", timeoutTicks = 2400)
    public static void waitingForTheSlowerTravellerAndForTheActorsAreNotRoadConversations(GameTestHelper h) {
        run(h, 3, f -> {
            var a = f.a.p;
            var b = f.b.p;
            f.seed(a, Step.CAMP);
            f.seed(b, Step.CLIMB);
            f.open(true);
            f.join();
            // Physically displace only the girl from her existing mark, without changing any director flag.
            // The actual camp reader is at the stop. The other reader is already bound for the pass.
            var guide = f.pair().guide();
            var girl = f.pair().eris();
            walkCaseSegment(f, girl, girl.blockPosition().south(2));
            journeyAt(f, f.w.getGameTime() + 10);
            h.assertTrue("NIGHT".equals(String.valueOf(f.get("movingTo")))
                    && Boolean.FALSE.equals(f.get("atStop")), "Need real unfinished camp placement");
            long walking = roadHints(a, WALKING), waiting = roadHints(b, CATCH_UP);
            for (var p : List.of(a, b)) {
                h.assertTrue(NpcDialogues.validSpeaker(p, guide) && IslandJourney.interact(p, guide)
                        && !NpcDialogues.reading(p), "No small talk while waiting at camp");
                h.assertTrue(roadHints(p, TOO_FAR) == 0, "A reachable guide is not too far away");
            }
            h.assertTrue(roadHints(a, WALKING) == walking + 1 && roadHints(a, CATCH_UP) == 0
                    && roadHints(b, CATCH_UP) == waiting + 1 && roadHints(b, WALKING) == 0,
                    "Waiting for the earlier stop takes precedence over the pair walking to their seats");
            f.checkStep(a, Step.CAMP);
            f.checkStep(b, Step.CLIMB);
        });
    }

    /** Reuse only the existing admission, pair assertions and cleanup. No synthetic director clocks,
     * no edits to actor positions or dialogue state. Both registered players and mobs tick in the world. */
    private static final class RoadReaders implements GameTestListener {
        private static final String CONTINUE = LINE + "road.choice.continue";
        private final GameTestHelper h;
        private final Step step;
        private final String leg, stop;
        private final NightPair lease;
        private final RoadClock pad;
        private final ServerLevel w;
        private Mob guide;
        private RoaActor girl;
        private Vec3 manStart, girlStart, lastMan, lastGirl;
        private int manAge, girlAge;
        private NpcDialoguePayload ownerPage, peerPage;
        private JourneyProgress first, second;
        private byte[] aBytes, bBytes;
        private long opened = -1, last;

        RoadReaders(GameTestHelper h, Step step, String leg, String stop) {
            this.h = h;
            this.step = step;
            this.leg = leg;
            this.stop = stop;
            lease = new NightPair(h, NightCase.WALK);
            pad = lease.pad;
            w = pad.w;
        }

        void start() {
            h.assertTrue(w.players().isEmpty() && w.getServer().getPlayerList().getPlayers().isEmpty(),
                    "Only run the pair in an isolated batch");
            h.testInfo.addListener(this);
            var source = w.getChunkSource();
            source.getChunk(pad.chunk.x, pad.chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, pad.chunk, 5, pad.ticket, false);
            pad.held = true;
            h.onEachTick(this::observe);
        }

        private void prepare() throws Exception {
            h.assertTrue(h.getTick() < 2100, "Road floor did not become hot");
            var origin = pad.centre;
            if (!w.areEntitiesLoaded(pad.chunk.toLong()) || !w.isPositionEntityTicking(origin)) return;
            for (var cell : BlockPos.betweenClosed(origin.offset(-6,-1,-6),origin.offset(6,-1,6))) {
                h.assertTrue(w.getBlockState(cell).is(Blocks.AIR), "Stage only on a vacant test floor");
                pad.floor.add(cell.immutable());
                w.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            }
            pad.owner = new Visitor(w, origin);
            pad.peer = new Visitor(w, origin.north());
            var a = pad.owner.p;
            var b = pad.peer.p;
            pad.lease = MigurdVisitAdmission.open(w, pad.atlas, a, b, MigurdProgress.Step.TRAVEL);
            pad.progress = lease.admit(a);
            lease.peerProgress = lease.admit(b);
            // Translate the fixture's destination marks only. Even the nearest is 60 blocks
            // ahead, with the quarry outside preview range and both players on the real atlas.
            var f = pad.fixture = new Fixture(h, origin.south(60), 2, pad.owner, pad.peer);
            if (step != Step.SCOUT) {
                f.seed(a,step);
                f.seed(b,step);
            }
            first = JourneyProgress.read(a);
            second = JourneyProgress.read(b);
            aBytes = bytes(pad.progress);
            bBytes = bytes(lease.peerProgress);
            f.bind(true);
            pad.initialTime = w.getGameTime();
        }

        private byte[] bytes(Path file) throws java.io.IOException {
            if (step == Step.SCOUT) {
                h.assertTrue(Files.notExists(file,LinkOption.NOFOLLOW_LINKS), "SCOUT must remain an absent file");
                return new byte[0];
            }
            return Files.readAllBytes(file);
        }

        private void unchanged(Fixture f) throws Exception {
            h.assertTrue(first.step() == step && second.step() == step
                    && first.equals(JourneyProgress.read(f.a.p)) && second.equals(JourneyProgress.read(f.b.p))
                    && java.util.Arrays.equals(aBytes, bytes(pad.progress))
                    && java.util.Arrays.equals(bBytes, bytes(lease.peerProgress)),
                    "Road conversation changed a checkpoint, opening or meat entitlement");
            for (var p : List.of(f.a.p, f.b.p)) {
                h.assertTrue(roadHints(p, TOO_FAR) == 0 && roadHints(p, WALKING) == 0 && roadHints(p, CATCH_UP) == 0
                        && p.notices(TOO_FAR) == 0 && p.notices("message.jobless_reincarnation.migurd.npc_unstuck_tp") == 0,
                        "An on-road conversation must neither warn nor relocate the party");
            }
            pad.lease.verify();
        }

        private NpcDialoguePayload open(Fixture f, CampLessonProbe p, Mob actor, int line) throws Exception {
            h.assertTrue(actor.distanceToSqr(p) <= 9 && NpcDialogues.validSpeaker(p, actor),
                    "Require close interaction and actual sight of the speaker");
            h.assertTrue(IslandJourney.interact(p,actor) && NpcDialogues.reading(p),
                    leg + " near " + actor.getType() + ": expected TALK, move_closer=" + roadHints(p,TOO_FAR));
            var turn = p.lastTurn();
            var voice = actor == guide ? "ruijerd" : "eris";
            var name = "entity.jobless_reincarnation." + (actor == guide ? "ruijerd_superdia" : "eris_boreas");
            var text = LINE + "road." + leg + "." + voice + "." + line;
            h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && turn.npcId() == actor.getId()
                    && turn.npcUuid().equals(actor.getUUID())
                    && turn.speaker().equals(net.minecraft.network.chat.Component.translatable(name))
                    && turn.pages().equals(List.of(net.minecraft.network.chat.Component.translatable(text)))
                    && turn.choices().equals(List.of(net.minecraft.network.chat.Component.translatable(CONTINUE))),
                    "Wrong anchor, speaker, rotation or option for " + text);
            return turn;
        }

        private void resume(CampLessonProbe p, NpcDialoguePayload turn) {
            p.answer(turn,0);
            h.assertFalse(NpcDialogues.reading(p), "Continue must close this player's one turn");
        }

        private void begin(Fixture f,long now) throws Exception {
            var a = f.a.p;
            var b = f.b.p;
            guide = f.pair().guide();
            girl = f.pair().eris();
            f.join();
            lease.together(f,a,b);
            manStart = lastMan = guide.position();
            girlStart = lastGirl = girl.position();
            manAge = guide.tickCount;
            girlAge = girl.tickCount;
            opened = last = now;
            ownerPage = open(f,a,guide,1);
            peerPage = open(f,b,girl,1);
            h.assertFalse(ownerPage.sessionId().equals(peerPage.sessionId()), "Personal sessions must differ");
            b.answer(ownerPage,0);
            a.answer(ownerPage,1);
            h.assertTrue(NpcDialogues.reading(a) && NpcDialogues.reading(b), "Reject cross-player and invalid answers");
            unchanged(f);
            lease.path.add(pad.centre.south(4).getBottomCenter());
        }

        private void observe() {
            if (lease.night.closed) return;
            try {
                if (pad.fixture == null) {
                    prepare();
                    return;
                }
                var f = pad.fixture;
                long now = w.getGameTime();
                h.assertTrue(now - pad.initialTime < 300, "No live road party or no actual resumption on " + leg);
                if (opened < 0) {
                    if (f.pair() != null && f.pair().guide() != null && f.pair().eris() != null) begin(f,now);
                    return;
                }
                sample(f,now);
            } catch (Exception | AssertionError error) {
                throw new IllegalStateException("Road " + leg + " at " + w.getGameTime() + ": " + error.getMessage(),error);
            }
        }

        private void sample(Fixture f, long now) throws Exception {
            var a = f.a.p;
            var b = f.b.p;
            long age = now - opened;
            lease.together(f,a,b);
            h.assertTrue(now == last + 1 && guide.tickCount == manAge + 1 && girl.tickCount == girlAge + 1
                    && f.pair().guide() == guide && f.pair().eris() == girl
                    && w.getEntity(guide.getUUID()) == guide && w.getEntity(girl.getUUID()) == girl
                    && stop.equals(String.valueOf(f.get("movingTo"))) && Boolean.FALSE.equals(f.get("atStop"))
                    && f.get("opponent") == null, "Both original actors tick on the road, never at a stop");
            last = now;
            manAge = guide.tickCount;
            girlAge = girl.tickCount;
            h.assertTrue(guide.position().distanceToSqr(lastMan) < 1 && girl.position().distanceToSqr(lastGirl) < 1,
                    "No jump to a new flank");
            lastMan = guide.position();
            lastGirl = girl.position();
            if (age <= 126) {
                h.assertTrue(NpcDialogues.reading(b) && b.lastTurn().equals(peerPage)
                        && NpcDialogues.validSpeaker(b,girl) && b.distanceToSqr(guide) <= 9 && b.distanceToSqr(girl) <= 9
                        && lastMan.distanceToSqr(manStart) < .01 && lastGirl.distanceToSqr(girlStart) < .01,
                        "The last open reader holds both companions in place at " + age);
                if (age <= 100) {
                    h.assertTrue(NpcDialogues.reading(a) && a.lastTurn().equals(ownerPage)
                            && NpcDialogues.validSpeaker(a,guide) && a.distanceToSqr(guide) <= 9 && a.distanceToSqr(girl) <= 9,
                            "Both menus stay open for five seconds at " + age);
                }
                if (age == 100) {
                    resume(a,ownerPage);
                    // A's second guide line and first Eris line cannot consume B's rotation.
                    resume(a,open(f,a,guide,2));
                    resume(a,open(f,a,guide,1));
                    resume(a,open(f,a,girl,1));
                    resume(a,open(f,a,girl,2));
                    unchanged(f);
                }
                if (age > 100 && lease.foot < lease.path.size()) lease.walk(a);
                if (age == 126) {
                    h.assertTrue(lease.foot == lease.path.size() && !NpcDialogues.reading(a),
                            "Leader moved four supported blocks while the other menu remained open");
                    resume(b,peerPage);
                    resume(b,open(f,b,girl,2));
                    resume(b,open(f,b,guide,1));
                    unchanged(f);
                }
                return;
            }
            h.assertFalse(NpcDialogues.reading(a) || NpcDialogues.reading(b),"Both conversations ended");
            if (lastMan.z < manStart.z + 3 || lastGirl.z < girlStart.z + 3
                    || a.distanceToSqr(guide) > 9 || a.distanceToSqr(girl) > 9) return;
            unchanged(f);
            // Crouch interaction still owns its menu, even after repeated small talk.
            a.setShiftKeyDown(true);
            try {
                f.contact(a,guide);
                var menu = f.choice(a, LINE + "party.choice.stay");
                h.assertTrue(menu.choices().size() == 2 && DialogueChannelChecks.hasPage(menu,LINE+"party.manage")
                        && DialogueChannelChecks.contains(menu.choices().get(1),
                        "dialogue.jobless_reincarnation.migurd.party.choice.leave"), "Preserve the leave option");
                resume(a,menu);
            } finally {
                a.setShiftKeyDown(false);
            }
            lease.together(f,a,b);
            unchanged(f);
            lease.release();
            h.succeed();
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { lease.release(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { lease.release(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { lease.release(); }
    }

    @GameTest(template = "empty", batch = "journeyCampClock", timeoutTicks = 3000)
    public static void seatedGuideKeepsHisFeetAndSpearStoryForRealTicks(GameTestHelper h) {
        new RoadClock(h, Scene.NIGHT).start();
    }

    @GameTest(template = "empty", batch = "journeyPassClock", timeoutTicks = 3000)
    public static void conversationHoldsBothActorsAtThePassForRealTicks(GameTestHelper h) {
        new RoadClock(h, Scene.PASS).start();
    }

    @GameTest(template = "empty", batch = "journeyDepartureClock", timeoutTicks = 3000)
    public static void theRealPairWalksUntilBothAreOutOfSight(GameTestHelper h) {
        new RoadClock(h, Scene.RETURN).start();
    }

    @GameTest(template = "empty", batch = "journeyOccupiedSeat", timeoutTicks = 3000)
    public static void walkingIntoASeatedGuideDoesNotBreakTheStop(GameTestHelper h) {
        var clock = new RoadClock(h,Scene.NIGHT);
        clock.crossSeat = true;
        clock.start();
    }

    @GameTest(template = "empty", batch = "journeyHearthDecor", timeoutTicks = 3000)
    public static void lightBesideTheStoveNeverEvictsTheSeatedPair(GameTestHelper h) {
        var clock = new RoadClock(h,Scene.NIGHT);
        clock.decorate = true;
        clock.start();
    }

    @GameTest(template = "empty", batch = "journeyColdStoveFree", timeoutTicks = 3000)
    public static void erisWalksAroundTheColdHearthToTheEastSeat(GameTestHelper h) {
        new ColdStoveApproach(h,false).begin();
    }

    @GameTest(template = "empty", batch = "journeyColdStoveOccupied", timeoutTicks = 3000)
    public static void erisWalksAroundTheColdHearthWithAPlayerInFront(GameTestHelper h) {
        new ColdStoveApproach(h,true).begin();
    }

    /** Translate the recorded camp to RoadClock's isolated ticking pad. All actor positions are
     * initial spawn coordinates; after publication only the real server and director move them. */
    private static final class ColdStoveApproach {
        private final GameTestHelper h;
        private final RoadClock pad;
        private final ServerLevel level;
        private final boolean occupied;
        private final BlockPos fire, west, east;
        private RuijerdActor man;
        private RoaActor girl;
        private JourneyParty pair;
        private Vec3 previous, playerStart;
        private int manAge, girlAge, moving, stable;
        private long last;
        private boolean crossed;

        ColdStoveApproach(GameTestHelper h, boolean occupied) {
            this.h = h;
            this.occupied = occupied;
            pad = new RoadClock(h,Scene.NIGHT);
            level = pad.w;
            // (8435,87,-3112) is the centre. JourneyCamp.find selects the real stove on this pad.
            fire = pad.centre.north(4);
            west = fire.west(2).south();
            east = fire.east(2).south();
        }

        void begin() {
            h.testInfo.addListener(pad);
            var source = level.getChunkSource();
            source.getChunk(pad.chunk.x,pad.chunk.z,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);
            source.addRegionTicket(PAD,pad.chunk,5,pad.ticket,false);
            pad.held = true;
            h.onEachTick(this::observe);
        }

        private void stage(BlockPos at, net.minecraft.world.level.block.state.BlockState state) {
            h.assertTrue(level.getBlockState(at).isAir(), "Vacant fixture cell " + at);
            pad.floor.add(0,at); // release fittings before their supports, including on failure
            h.assertTrue(level.setBlock(at,state,3) && level.getBlockState(at)==state, "Stage " + at);
        }

        private void prepare() throws Exception {
            pad.admit();
            pad.peer.close(); // its admission-only position is the middle of the horizontal log
            var south = net.minecraft.core.Direction.SOUTH;
            var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
            var lit = net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
            var stove = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth");
            var log = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("windbent_log");
            var rack = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("drying_rack");
            stage(fire,stove.defaultBlockState().setValue(facing,south).setValue(lit,false));
            for (int x=-1;x<=1;x++) stage(fire.offset(x,0,-2),log.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS,
                            net.minecraft.core.Direction.Axis.X));
            stage(fire.east(4).south(2),rack.defaultBlockState().setValue(facing,net.minecraft.core.Direction.WEST));
            h.assertTrue(fire.equals(JourneyCamp.find(level,pad.fixture.route))
                    && level.getBlockEntity(fire) instanceof dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity,
                    "Actual cold stove selected, not the flat fixture's nominal southern mark");
            playerStart = (occupied ? fire.south() : pad.centre).getBottomCenter();
            pad.owner.p.stand(playerStart,180);
            var world = dev.joblessreincarnation.worldgen.demon.DemonWorlds.identity(level).orElseThrow();
            man = dev.joblessreincarnation.registry.ModContent.RUIJERD.get().create(level);
            girl = dev.joblessreincarnation.registry.ModContent.ROA_ERIS.get().create(level);
            h.assertTrue(man != null && girl != null && pad.fixture.pair()==null, "Fresh travel handoff");
            man.setUUID(FirstFireParty.identity(world));
            girl.setUUID(CampCompanion.identity(world));
            girl.grow();
            girl.campPose(CampPose.STAND);
            FirstFireParty.face(man,west,0);
            // (8434.001465,87,-3115.949219) relative to the lower north-west stove corner.
            previous = Vec3.atLowerCornerOf(fire).add(-.998535,0,.050781);
            girl.moveTo(previous);
            girl.setOnGround(true);
            h.assertTrue(girl.blockPosition().equals(fire.west()) && level.noCollision(girl),
                    "The observed west edge of the stove must be a valid start");
            pair = new JourneyParty(level);
            field(IslandJourney.class,"pair").set(pad.fixture.director,pair);
            boolean handed = false;
            try {
                h.assertTrue(level.addFreshEntity(man) && level.addFreshEntity(girl), "Publish both original actors");
                handed = pair.take(man,girl);
                h.assertTrue(handed, "Director must own the exact handoff");
            } finally {
                if (!handed) {
                    if (level.getEntity(man.getUUID())==man) man.discard();
                    if (level.getEntity(girl.getUUID())==girl) girl.discard();
                }
            }
            manAge = man.tickCount;
            girlAge = girl.tickCount;
            last = level.getGameTime();
        }

        private void observe() {
            if (pad.released || pad.done) return;
            try {
                if (pad.fixture==null) {
                    h.assertTrue(h.getTick()<2100,"Cold stove fixture not ready");
                    if (level.areEntitiesLoaded(pad.chunk.toLong()) && level.isPositionEntityTicking(pad.centre)
                            && level.isPositionEntityTicking(pad.centre.south(6))
                            && dev.joblessreincarnation.npc.NpcLoadedChunks.ready(level,new AABB(fire).inflate(48,0,48)))
                        prepare();
                    return;
                }
                var f = pad.fixture;
                var player = pad.owner.p;
                long now = level.getGameTime();
                String info = " front="+occupied+" elapsed="+(now-pad.initialTime)+" feet="+girl.position();
                h.assertTrue(now==last+1 && man.tickCount==manAge+1 && girl.tickCount==girlAge+1
                        && f.pair()==pair && pair.guide()==man && pair.eris()==girl,"Real consecutive ticks"+info);
                last = now;
                manAge = man.tickCount;
                girlAge = girl.tickCount;
                h.assertTrue(player.position().distanceToSqr(playerStart)<1e-8
                        && man.position().distanceToSqr(west.getBottomCenter())<1e-8,
                        "Neither the player nor the guide may be moved to make room"+info);
                double step = previous.distanceTo(girl.position());
                h.assertTrue(step < .85 && Math.abs(girl.getY()-fire.getY())<.001 && level.noCollision(girl)
                        && !girl.getBoundingBox().intersects(player.getBoundingBox())
                        && !girl.getBoundingBox().intersects(man.getBoundingBox()),"No jump, clipping or snap"+info);
                previous = girl.position();
                if (step > .005) moving++;
                if (girl.getBlockX()==fire.getX()) {
                    h.assertTrue(girl.getBlockZ()!=fire.getZ(),"Did not cross through the stove"+info);
                    crossed = true;
                }
                h.assertTrue(!f.siteWarning(player) && asideCount(player)==0
                        && player.notices("message.jobless_reincarnation.migurd.npc_unstuck_tp")==0,
                        "No obstructed-site, yield or recovery notice"+info);
                if (f.get("guideMark")!=null) {
                    h.assertTrue(west.equals(f.get("guideMark")) && east.equals(f.get("erisMark"))
                            && fire.equals(f.get("stove")) && f.get("fireside")!=null,"Keep the actual seats"+info);
                }
                if (stable==0) h.assertTrue(now-pad.initialTime<140,"Did not walk to the seat before rescue"+info);
                if (!Boolean.TRUE.equals(f.get("atStop"))) {
                    h.assertTrue(stable==0,"Lost the settled stop"+info);
                    return;
                }
                h.assertTrue(crossed && moving>=5 && girl.position().distanceToSqr(east.getBottomCenter())<1e-6
                        && man.campPose()==CampPose.SITTING && girl.campPose()==CampPose.STAND
                        && man.onGround() && girl.onGround(), "Both actors settled at the original stove"+info);
                if (++stable==12) pad.finish(Step.CAMP);
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Cold stove approach: "+e.getMessage(),e);
            }
        }
    }

    private enum Scene { NIGHT, PASS, RETURN }

    // Each run owns its batch. MC runs the entities, the director, and dialogue expiry once
    // per server tick. No synthetic clock, manual tick loop, or position writes to either actor.
    private static final class RoadClock implements GameTestListener {
        private final GameTestHelper h;
        private final ServerLevel w;
        private final Scene scene;
        private final DemonAtlas atlas;
        private final ChunkPos chunk;
        private final BlockPos centre;
        private final UUID ticket = UUID.randomUUID();
        private final List<BlockPos> floor = new ArrayList<>();
        private Visitor owner, peer;
        private MigurdVisitAdmission.Scope lease;
        private Path progress;
        private Fixture fixture;
        private RuijerdActor guide;
        private RoaActor eris;
        private Vec3 guideStart, erisStart, lastGuide, lastEris;
        private NpcDialoguePayload hold;
        private long initialTime, start, last;
        private int guideAge, erisAge;
        private boolean crossSeat, decorate;
        private int enteredSeat = -1;
        private boolean held, released, concealed, done;

        RoadClock(GameTestHelper h, Scene scene) {
            this.h = h;
            this.scene = scene;
            w = h.getLevel();
            h.assertTrue(w.getServer() instanceof GameTestServer && w.getServer().overworld() == w,
                    "Only use the isolated GameTest overworld");
            atlas = new DemonAtlas(w.getSeed());
            var spot = atlas.marks().get(scene == Scene.NIGHT ? 3 : 4);
            chunk = new ChunkPos(spot.x() >> 4, spot.z() >> 4);
            centre = chunk.getMiddleBlockPosition(220);
        }

        void start() {
            h.testInfo.addListener(this);
            var source = w.getChunkSource();
            source.getChunk(chunk.x, chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            if (scene == Scene.RETURN)
                source.getChunk(chunk.x, chunk.z + 2, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, chunk, 5, ticket, false);
            held = true;
            h.onEachTick(this::observe);
        }

        void observe() {
            if (released || done) return;
            try {
                if (fixture == null) {
                    h.assertTrue(h.getTick() < 2100, "The independent road pad never became hot");
                    if (w.areEntitiesLoaded(chunk.toLong()) && w.isPositionEntityTicking(centre)) admit();
                    return;
                }
                long now = w.getGameTime();
                h.assertTrue(now - initialTime < 430, scene + " did not complete on the server clock");
                if (guide == null) {
                    if (fixture.pair() == null || !Boolean.TRUE.equals(fixture.get("atStop"))) return;
                    arrive(now);
                    return;
                }
                h.assertTrue(last + 1 == now, "Did not sample consecutive world ticks");
                last = now;
                int elapsed = Math.toIntExact(now - start);
                if (concealed) {
                    h.assertTrue(guide.isRemoved() && eris.isRemoved() && fixture.get("walkBack") == null
                            && w.getEntity(guide.getUUID()) == null && w.getEntity(eris.getUUID()) == null,
                            "Both actors must retire when the last sightline closes");
                    finish(Step.COMPLETE);
                    return;
                }
                h.assertTrue(w.getEntity(guide.getUUID()) == guide && w.getEntity(eris.getUUID()) == eris
                        && guide.tickCount == guideAge + 1 && eris.tickCount == erisAge + 1,
                        "Both original entities must actually tick in " + scene + " at " + elapsed);
                guideAge = guide.tickCount;
                erisAge = eris.tickCount;
                if (scene == Scene.RETURN) observeReturn(elapsed);
                else observeConversation(elapsed);
            } catch (Exception | AssertionError failure) {
                throw new IllegalStateException("Live " + scene + " test at server tick " + w.getGameTime()
                        + ": " + failure.getMessage(), failure);
            }
        }

        private void admit() throws Exception {
            int reach = scene == Scene.RETURN ? 33 : 6;
            if (!w.isPositionEntityTicking(centre.south(reach))) return;
            for (var pos : BlockPos.betweenClosed(centre.offset(-6,-1,-6),centre.offset(6,-1,reach))) {
                h.assertTrue(w.getBlockState(pos).isAir(), "Only stage on empty cells");
                floor.add(pos.immutable());
                w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            owner = new Visitor(w,centre);
            peer = new Visitor(w,centre.north(6));
            var player = owner.p;
            lease = MigurdVisitAdmission.open(w, atlas, player, peer.p, MigurdProgress.Step.GATE);
            var fire = FirstFireProgress.read(player);
            for (var step : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                    FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                    FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED, FirstFireProgress.Step.VILLAGE))
                fire = fire.advance(player, step);
            var visit = MigurdProgress.read(player).introduce(player, MigurdProgress.Introduction.GUARANTOR);
            for (var step : List.of(MigurdProgress.Step.OVERNIGHT, MigurdProgress.Step.FAREWELL, MigurdProgress.Step.TRAVEL))
                visit = visit.advance(player, step);
            var file = w.getServer().getWorldPath(LevelResource.ROOT).resolve("data/jobless_journey")
                    .resolve(player.getUUID() + ".dat");
            h.assertTrue(!Files.isSymbolicLink(file.getParent()) && Files.notExists(file, LinkOption.NOFOLLOW_LINKS),
                    "Never replace an existing journey");
            progress = file;
            fixture = new Fixture(h, centre, scene == Scene.NIGHT ? 3 : 4, owner, peer);
            fixture.seed(player, scene == Scene.NIGHT ? Step.CAMP : Step.CLIMB);
            if (crossSeat || decorate) {
                BlockPos stove = fixture.route.hearth();
                h.assertTrue(w.getBlockState(stove).isAir(), "Only use the vacant night pad");
                floor.add(0,stove); // RoadClock removes this before its supporting floor.
                var block = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth");
                h.assertTrue(w.setBlock(stove,block.defaultBlockState(),3), "Stage the actual camp hearth");
            }
            fixture.bind(false);
            initialTime = w.getGameTime();
        }

        private void arrive(long now) throws Exception {
            var p = owner.p;
            guide = (RuijerdActor)fixture.pair().guide();
            eris = fixture.pair().eris();
            guideStart = lastGuide = guide.position();
            erisStart = lastEris = eris.position();
            guideAge = guide.tickCount;
            erisAge = eris.tickCount;
            start = last = now;
            if (scene == Scene.NIGHT) {
                fixture.checkStep(p, Step.CAMP);
                // A freshly spawned body starts with zero velocity. Its first gravity update
                // need not have collided yet. From the next tick both must stay grounded.
                h.assertTrue(guide.campPose() == CampPose.SITTING && (guide.onGround() || guide.tickCount == 1)
                        && guide.getY() == centre.getY(), "Initial camp pose " + guide.campPose() + " feet " + guide.position()
                                + " grounded=" + guide.onGround() + " tick=" + guide.tickCount + " target=" + centre);
                IslandJourney.served(w, fixture.route.hearth());
                fixture.checkStep(p, Step.MEAL);
            } else {
                fixture.checkStep(p, Step.VIEWED);
                h.assertTrue(guideStart.equals(fixture.route.cover().getBottomCenter()), "Wrong cover");
                if (scene == Scene.RETURN) {
                    fixture.pass(p);
                    fixture.choose(p, NEXT);
                    fixture.checkStep(p, Step.COMPLETE);
                    h.assertTrue(fixture.pair() == null && fixture.get("walkBack") != null,
                            "The pass should relinquish its pair to the return");
                }
            }
        }
        private void observeConversation(int elapsed) throws Exception {
            var p = owner.p;
            boolean night = scene == Scene.NIGHT;
            h.assertTrue(guide.onGround() && eris.onGround()
                    && guide.position().distanceToSqr(guideStart) < 1.0e-8
                    && eris.position().distanceToSqr(erisStart) < 1.0e-8
                    && guide.campPose() == (night ? CampPose.SITTING : CampPose.STAND)
                    && eris.campPose() == CampPose.STAND && Boolean.TRUE.equals(fixture.get("atStop")),
                    "Station drift at " + elapsed + ": " + guide.position() + " / " + eris.position()
                            + " poses " + guide.campPose() + "/" + eris.campPose() + " ground "
                            + guide.onGround() + "/" + eris.onGround() + " settled=" + fixture.get("atStop"));
            if (decorate) {
                observeHearthLight(p,elapsed);
                return;
            }
            if (crossSeat) {
                observeOccupiedSeat(p, elapsed);
                return;
            }
            if (elapsed == 21) {
                if (night) {
                    fixture.contact(p,guide);
                    fixture.choose(p,LINE+"camp.choice.eat_up");
                    fixture.checkStep(p,Step.SPEAR);
                    fixture.contact(p,guide);
                    hold = fixture.choice(p,LINE+"camp.choice.rest_for_pass");
                    h.assertTrue(DialogueChannelChecks.hasPage(hold,LINE+"camp.ruijerd_spear_1")
                            && DialogueChannelChecks.hasPage(hold,LINE+"camp.ruijerd_spear_2"),
                            "Both parts of the spear story must be readable");
                } else {
                    fixture.contact(p,eris);
                    fixture.choose(p,NEXT);
                    hold = fixture.choice(p,LINE+"pass.choice.plan_entry");
                }
            }
            if (elapsed >= 21) {
                h.assertTrue(NpcDialogues.reading(p) && p.lastTurn() == hold,
                        "An idling reader lost the same choice at " + elapsed);
            }
            if (elapsed != 140) return;
            if (night) {
                fixture.choose(p,LINE+"camp.choice.rest_for_pass");
                fixture.choose(p,NEXT);
                finish(Step.CLIMB);
            } else {
                fixture.choose(p,LINE+"pass.choice.plan_entry");
                fixture.choose(p,NEXT);
                fixture.choose(p,NEXT);
                finish(Step.COMPLETE);
            }
        }

        // observeConversation already checks consecutive world/entity ticks, feet, poses and atStop.
        private void observeHearthLight(CampLessonProbe p,int elapsed) throws Exception {
            var stove = fixture.route.hearth();
            var torch = stove.east();
            var flame = stove.west();
            h.assertTrue(stove.equals(fixture.get("stove")) && fixture.get("fireside") != null
                    && guideStart.equals(((BlockPos)fixture.get("guideMark")).getBottomCenter())
                    && erisStart.equals(((BlockPos)fixture.get("erisMark")).getBottomCenter())
                    && w.getBlockState(stove).is(dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth"))
                    && !fixture.siteWarning(p) && asideCount(p)==0
                    && p.notices("message.jobless_reincarnation.migurd.npc_unstuck_tp")==0,
                    "Lights cannot damage a reserved seat or trigger a warning at "+elapsed);
            if (elapsed==65) {
                h.assertTrue(w.getBlockState(torch).isAir() && w.getBlockState(flame).isAir()
                        && w.getBlockState(flame.below()).is(Blocks.STONE), "Vacant cells on the isolated pad");
                floor.add(0,torch);
                floor.add(0,flame);
                w.setBlock(flame.below(),Blocks.NETHERRACK.defaultBlockState(),2);
                h.assertTrue(w.setBlock(torch,Blocks.TORCH.defaultBlockState(),3)
                        && w.setBlock(flame,Blocks.FIRE.defaultBlockState(),3), "Light both sides of the hearth");
                h.assertTrue(JourneyCamp.fireSeats(w,fixture.route,stove,guide,eris)==null,
                        "A new placement still checks the original sight lines");
            }
            if (elapsed>=65 && elapsed<=95)
                h.assertTrue(w.getBlockState(torch).is(Blocks.TORCH) && w.getBlockState(flame).is(Blocks.FIRE),
                        "Both light sources must stay for thirty full ticks");
            if (elapsed==95) {
                w.setBlock(flame,Blocks.AIR.defaultBlockState(),3);
                w.setBlock(torch,Blocks.AIR.defaultBlockState(),3);
            }
            if (elapsed==125) {
                h.assertTrue(w.getBlockState(torch).isAir() && w.getBlockState(flame).isAir(), "Removed both lights");
                finish(Step.MEAL);
            }
        }

        private void observeOccupiedSeat(CampLessonProbe p, int elapsed) throws Exception {
            h.assertTrue(fixture.route.hearth().equals(fixture.get("stove")) && fixture.get("fireside") != null
                    && guideStart.equals(((BlockPos)fixture.get("guideMark")).getBottomCenter())
                    && erisStart.equals(((BlockPos)fixture.get("erisMark")).getBottomCenter()),
                    "Keep the original pair of fireside goals");
            h.assertTrue(asideCount(p)==0 && !fixture.siteWarning(p), "No obstruction warning at " + elapsed);
            // Let even the 60-tick hint cooldown expire before approaching.
            if (elapsed < 65) return;
            if (enteredSeat < 0) {
                h.assertTrue(elapsed < 110, "Could not walk into the original seat: " + p.position());
                var before = p.position();
                var delta = guideStart.subtract(before).multiply(1,0,1);
                if (delta.length() > .2) delta = delta.normalize().scale(.2);
                p.move(net.minecraft.world.entity.MoverType.PLAYER,delta.add(0,-.08,0));
                p.connection.resetPosition();
                h.assertTrue(p.onGround() && p.position().distanceToSqr(before) <= .201*.201,
                        "Use ordinary collision-checked player steps");
                if (p.position().distanceToSqr(guideStart) > .001) return;
                enteredSeat = elapsed;
            }
            h.assertTrue(p.position().distanceToSqr(guideStart) <= .001
                    && p.getBoundingBox().intersects(guide.getBoundingBox()),
                    "Player must continuously overlap the original seat, not merely stand nearby");
            int heldTicks = elapsed - enteredSeat;
            if (heldTicks < 24) return;
            int count = p.received(NpcDialoguePayload.class).size();
            var click = net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                    new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteractSpecific(
                            p,net.minecraft.world.InteractionHand.MAIN_HAND,guide,Vec3.ZERO));
            h.assertTrue(click.isCanceled() && NpcDialogues.reading(p)
                    && p.received(NpcDialoguePayload.class).size()==count+1, "Right click from inside the seat");
            if (heldTicks == 24) {
                fixture.choose(p,LINE+"camp.choice.eat_up");
                fixture.checkStep(p,Step.SPEAR);
                return;
            }
            var story = fixture.choice(p,LINE+"camp.choice.rest_for_pass");
            h.assertTrue(DialogueChannelChecks.hasPage(story,LINE+"camp.ruijerd_spear_1")
                    && DialogueChannelChecks.hasPage(story,LINE+"camp.ruijerd_spear_2")
                    && asideCount(p)==0 && !fixture.siteWarning(p), "Both spear pages without a warning");
            p.answer(story,dev.joblessreincarnation.network.NpcDialogueChoicePayload.CLOSE);
            finish(Step.SPEAR);
        }

        private void observeReturn(int elapsed) throws Exception {
            var exit = (JourneyReturn)fixture.get("walkBack");
            h.assertTrue(exit != null && exit.owns(guide) && exit.owns(eris)
                    && guide.position().distanceToSqr(lastGuide) < 1 && eris.position().distanceToSqr(lastEris) < 1,
                    "Lost a visible actor or skipped a step on the way out");
            lastGuide = guide.position();
            lastEris = eris.position();
            if (elapsed == 10) {
                h.assertTrue(lastGuide.z > guideStart.z + .25 && lastEris.z > erisStart.z + .25,
                        "Both companions must actually walk down the approach");
            }
            if (elapsed < 120) return;
            var p = owner.p;
            h.assertTrue(lastGuide.z > guideStart.z + 4 && lastEris.z > erisStart.z + 4
                    && p.hasLineOfSight(guide) && p.hasLineOfSight(eris), "The viewer sees both walking away");
            // Put a solid terrain screen behind the pair. The viewer remains at the same distance
            // and the 800-tick deadline is far away. Only the loss of sight can now close the return.
            for (var cell : BlockPos.betweenClosed(centre.offset(-6,0,2),centre.offset(6,3,2))) {
                h.assertTrue(w.getBlockState(cell).isAir(), "The sight barrier needs clear space");
                floor.add(cell.immutable());
                w.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            }
            for (var viewer : List.of(owner.p,peer.p)) {
                h.assertFalse(viewer.hasLineOfSight(guide) || viewer.hasLineOfSight(eris),
                        "A remaining observer can still see a returning companion");
            }
            concealed = true;
        }

        private void finish(Step target) throws Exception {
            fixture.checkStep(owner.p,target);
            h.assertFalse(NpcDialogues.reading(owner.p), "A completed scene kept its dialogue");
            lease.verify();
            done = true;
            release();
            h.succeed();
        }

        private void release() {
            if (released) return;
            released = true;
            try {
                try (var a = owner; var b = peer; var access = lease; var test = fixture) {
                    if (progress != null) Files.deleteIfExists(progress);
                }
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to close " + scene + " fixture",ex);
            } finally {
                try {
                    for (var cell : floor) w.setBlock(cell,Blocks.AIR.defaultBlockState(),2);
                } finally {
                    if (held) w.getChunkSource().removeRegionTicket(PAD,chunk,5,ticket,false);
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { release(); }
    }

    /** C2 at (8416,88,-3127): east and southeast are level, but south is one block lower.
     * Vanilla cuts the corner. A fixed order must still find the two supported cardinal steps. */
    @GameTest(template = "empty", batch = "journeyLowCorner", timeoutTicks = 2400)
    public static void erisPlansAroundOneLowSideOfALevelDiagonal(GameTestHelper h) {
        run(h, 3, true, f -> {
            var w = f.w;
            var start = f.at.east(2);
            var east = start.east();
            var goal = east.south();
            var low = start.south().below();
            var floor = w.getBlockState(low);
            var below = w.getBlockState(low.below());
            h.assertTrue(floor.is(Blocks.STONE) && below.is(Blocks.AIR), "Only lower the temporary pad");
            try (var party = new JourneyParty(w)) {
                h.assertTrue(w.setBlock(low.below(), floor, 2) && w.setBlock(low, below, 2), "Lower the south floor by one");
                var west = f.at.west(2);
                h.assertTrue(party.settle(west, start, true), "Spawn the real pair on the original feet");
                var girl = party.eris();
                h.assertTrue(girl != null && girl.onGround() && JourneyParty.safe(w, girl, start)
                        && JourneyParty.safe(w, girl, low) && !JourneyParty.safe(w, girl, low.above())
                        && JourneyParty.safe(w, girl, east) && JourneyParty.safe(w, girl, goal),
                        "Only the south side lacks support at the start height");
                double radius = Math.ceil(girl.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE)) + 8;
                h.assertTrue(radius <= 64 && dev.joblessreincarnation.npc.NpcLoadedChunks.ready(w,
                        new AABB(start).inflate(radius, 0, radius)), "Require the complete planning halo");
                h.assertFalse(party.settle(west, goal, true), "A new order must not move the actor");
                var direct = girl.getNavigation().createPath(goal, 0);
                h.assertTrue(direct != null && direct.canReach() && direct.getNodeCount() == 2
                        && direct.getNodePos(0).equals(start) && direct.getNodePos(1).equals(goal),
                        "Fixture must reproduce vanilla's unsupported diagonal");
                var walker = field(JourneyParty.class, "girl").get(party);
                var plan = walker.getClass().getDeclaredMethod("plan");
                plan.setAccessible(true);
                var route = (net.minecraft.world.level.pathfinder.Path)plan.invoke(walker);
                h.assertTrue(route != null && route.canReach() && !route.isDone(),
                        "Rejecting the diagonal must not discard the level east-then-south path");
                int first = route.getNextNodeIndex();
                if (route.getNodePos(first).equals(start)) first++;
                h.assertTrue(first + 2 == route.getNodeCount() && route.getNodePos(first).equals(east)
                        && route.getNodePos(first + 1).equals(goal) && girl.position().equals(start.getBottomCenter()),
                        "First step on solid east ground, then south to the original goal without relocating Eris");
            } finally {
                w.setBlock(low, floor, 2);
                w.setBlock(low.below(), below, 2);
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyFireSeatPlayer", timeoutTicks = 2400)
    public static void playerAlreadyOnRightSeatKeepsBothFireMarksAcrossTheHearth(GameTestHelper h) {
        run(h, 3, f -> fireSeatObstruction(f, FireSeatCase.PLAYER_BEFORE_SELECTION));
    }

    @GameTest(template = "empty", batch = "journeyFireSeatMob", timeoutTicks = 2400)
    public static void pigOnChosenSeatKeepsTheOriginalFireOrderAndDeadline(GameTestHelper h) {
        run(h, 3, f -> fireSeatObstruction(f, FireSeatCase.PIG_AFTER_SELECTION));
    }

    @GameTest(template = "empty", batch = "journeyFireSeatDamage", timeoutTicks = 2400)
    public static void aPigCannotMaskAFloodedFireSeat(GameTestHelper h) {
        run(h, 3, f -> fireSeatObstruction(f, FireSeatCase.FLOODED_WITH_PIG));
    }

    @GameTest(template = "empty", batch = "journeyFireSeatFloor", timeoutTicks = 2400)
    public static void brokenSupportIsNotARequestToStepAside(GameTestHelper h) {
        run(h, 3, f -> fireSeatObstruction(f, FireSeatCase.MISSING_SUPPORT));
    }

    private enum FireSeatCase { PLAYER_BEFORE_SELECTION, PIG_AFTER_SELECTION, FLOODED_WITH_PIG, MISSING_SUPPORT }

    /** The director chooses the marks and sends the real warning. Advance only the existing
     * fixture clocks while holding the approach still to isolate the seat from path finding. */
    private static void fireSeatObstruction(Fixture f, FireSeatCase scenario) throws Exception {
        var h = f.h;
        var w = f.w;
        var a = f.a.p;
        var fire = f.route.hearth();
        var left = fire.east(2).north();
        var right = fire.west(2).north();
        var from = fire.east(2).south();
        var fireState = w.getBlockState(fire);
        var feetState = w.getBlockState(right);
        var floorState = w.getBlockState(right.below());
        h.assertTrue(fireState.is(Blocks.AIR) && feetState.is(Blocks.AIR) && floorState.is(Blocks.STONE),
                "Only use the empty leased pad");
        f.seed(a, Step.CAMP);
        f.open(false);
        var party = f.pair();
        var guide = (RuijerdActor)party.guide();
        var girl = party.eris();
        var roadGuide = (BlockPos)f.get("guideMark");
        var roadEris = (BlockPos)f.get("erisMark");
        h.assertTrue(roadGuide.equals(f.at.west(2)) && roadEris.equals(f.at.east(2))
                && f.get("stove") == null, "Start with the actual road pair, before the hearth is discovered");
        walkCaseSegment(f, girl, from);
        walkCaseSegment(f, guide, right);
        walkCaseSegment(f, guide, left);
        var start = girl.position();
        var seat = right.getBottomCenter();
        var viewers = List.<ServerPlayer>of(a);
        String rescue = "message.jobless_reincarnation.migurd.npc_unstuck_tp";
        var pig = java.util.Objects.requireNonNull(net.minecraft.world.entity.EntityType.PIG.create(w));
        boolean animal = scenario == FireSeatCase.PIG_AFTER_SELECTION || scenario == FireSeatCase.FLOODED_WITH_PIG;
        boolean wet = scenario == FireSeatCase.FLOODED_WITH_PIG;
        boolean hole = scenario == FireSeatCase.MISSING_SUPPORT;
        try {
            var lit = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth")
                    .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true);
            h.assertTrue(w.setBlock(fire, lit, 2) && w.getBlockEntity(fire)
                    instanceof dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity,
                    "A real lit stone hearth with its block entity");
            var seats = JourneyCamp.fireSeats(w, f.route, fire, guide, girl);
            h.assertTrue(seats != null && seats.guide().equals(left) && seats.eris().equals(right)
                    && start.lerp(seat, .5).distanceToSqr(fire.getBottomCenter()) < 1.0e-8
                    && w.getBlockCollisions(girl, girl.getBoundingBox().move(fire.getBottomCenter().subtract(start)))
                            .iterator().hasNext(), "The direct sweep goes through the hearth, not an open lane");

            long decision = w.getGameTime() + 10;
            if (scenario == FireSeatCase.PLAYER_BEFORE_SELECTION) {
                walkCaseSegment(f, a, roadGuide);
                walkCaseSegment(f, a, right);
            } else {
                journeyAt(f, decision);
                h.assertTrue(seats.equals(f.get("fireside")) && left.equals(f.get("guideMark"))
                        && right.equals(f.get("erisMark")) && !f.siteWarning(a) && asideCount(a) == 0,
                        "A real hearth on the straight line is not seat damage");
                decision += 10;
            }
            if (animal) {
                pig.moveTo(seat);
                h.assertTrue(w.addFreshEntity(pig), "Real mob on the exact destination");
            }
            if (wet) h.assertTrue(w.setBlock(right, Blocks.WATER.defaultBlockState(), 2), "Flood the feet");
            if (hole) h.assertTrue(w.setBlock(right.below(), Blocks.AIR.defaultBlockState(), 2), "Remove support");
            h.assertFalse(JourneyParty.safe(w, girl, right), "No arrival is legal yet");
            journeyAt(f, decision);
            h.assertTrue(party == f.pair() && party.guide() == guide && party.eris() == girl
                    && !Boolean.TRUE.equals(f.get("atStop")) && girl.position().equals(start)
                    && a.notices(rescue) == 0, "No actor replacement, arrival or correction into an unavailable seat");

            if (wet || hole) {
                boolean road = roadGuide.equals(f.get("guideMark")) && roadEris.equals(f.get("erisMark"))
                        && f.get("fireside") == null;
                h.assertTrue(asideCount(a) == 0 && (f.siteWarning(a) || road),
                        "An actually damaged seat must warn or return to the road, never blame a bystander");
                h.assertTrue((wet ? !w.getFluidState(right).isEmpty() : w.getBlockState(right.below()).isAir())
                        && (!animal || pig.isAlive() && pig.position().equals(seat)),
                        "Do not repair the pad or evict its occupant");
                return;
            }

            Entity occupant = animal ? pig : a;
            h.assertTrue(asideCount(a) == 1 && !f.siteWarning(a) && (long)f.get("noticeAfter") == decision + 200,
                    "Ask the nearby player to step aside, never to dismantle the stove");
            h.assertTrue(seats.equals(f.get("fireside")) && left.equals(f.get("guideMark"))
                    && right.equals(f.get("erisMark")) && guide.position().equals(left.getBottomCenter()),
                    "The director must retain both designated seats");
            h.assertTrue(party.tickAt(viewers, decision + 198) && girl.position().equals(start)
                    && occupant.position().equals(seat) && a.notices(rescue) == 0, "An occupied seat is never usable");
            if (animal) pig.discard();
            h.assertTrue(JourneyParty.safe(w, girl, right) == animal
                    && party.tickAt(viewers, decision + 199) && girl.position().equals(start)
                    && a.notices(rescue) == 0, "No early correction even when the seat clears on +199");
            if (!animal) {
                h.assertTrue(party.tickAt(viewers, decision + 200) && girl.position().equals(start)
                        && occupant.position().equals(seat) && !girl.getBoundingBox().intersects(a.getBoundingBox())
                        && a.notices(rescue) == 0, "An expired warning cannot authorize an occupied destination");
                walkCaseSegment(f, a, right.west(2));
            }
            var viewer = a.position();
            h.assertTrue(JourneyParty.safe(w, girl, right)
                    && party.tickAt(viewers, decision + (animal ? 200 : 201))
                    && girl.position().equals(seat) && a.position().equals(viewer)
                    && guide.position().equals(left.getBottomCenter()) && a.notices(rescue) == 1,
                    "On release use the original deadline and the exact seat across the intact stove");
            journeyAt(f, decision + 210);
            h.assertTrue(Boolean.TRUE.equals(f.get("atStop")) && seats.equals(f.get("fireside"))
                    && f.pair() == party && party.guide() == guide && party.eris() == girl
                    && guide.campPose() == CampPose.SITTING && girl.campPose() == CampPose.STAND
                    && guide.position().equals(left.getBottomCenter()) && girl.position().equals(seat)
                    && w.getBlockState(fire).equals(lit) && asideCount(a) == 1 && !f.siteWarning(a)
                    && a.notices(rescue) == 1, "Same pair settled at the same fire, no fallback or repeated warnings");
            f.checkStep(a, Step.CAMP);
        } finally {
            if (!pig.isRemoved()) pig.discard();
            w.setBlock(right, feetState, 2);
            w.setBlock(right.below(), floorState, 2);
            w.setBlock(fire, fireState, 2);
        }
    }

    private interface Case { void run(Fixture f) throws Exception; }

    private static void run(GameTestHelper h, int mark, Case test) {
        run(h,mark,false,test);
    }

    private static void run(GameTestHelper h,int mark,boolean widePad,Case test) {
        var w = h.getLevel();
        int padRadius = widePad ? 4 : 3;
        h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld(), "Isolated test server");
        var atlas = new DemonAtlas(w.getSeed());
        var point = atlas.marks().get(mark);
        var chunk = new ChunkPos(point.x() >> 4, point.z() >> 4);
        var at = chunk.getMiddleBlockPosition(220);
        var ticket = UUID.randomUUID();
        var source = w.getChunkSource();
        // prepareEntityTickingChunk requires the whole radius-two FULL neighbourhood.
        // Generate it on this isolated flat test server before timing the individual case.
        // A wide pad also tests seats a chunk away. Keep all live ticking checks below.
        var full = net.minecraft.world.level.chunk.status.ChunkStatus.FULL;
        int fullRadius = widePad ? 3 : 2;
        for (int dx = -fullRadius; dx <= fullRadius; dx++) {
            for (int dz = -fullRadius; dz <= fullRadius; dz++) {
                source.getChunk(chunk.x + dx, chunk.z + dz, full, true);
            }
        }
        source.addRegionTicket(PAD, chunk, padRadius, ticket, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (!started[0]) {
                source.removeRegionTicket(PAD, chunk, padRadius, ticket, false);
                h.fail("No ticking journey test floor");
            }
        });
        h.onEachTick(() -> {
            if (started[0] || w.getGameTime()%10 != 0 || source.getChunkNow(chunk.x, chunk.z) == null
                    || !w.areEntitiesLoaded(chunk.toLong()) || !w.isPositionEntityTicking(at)) return;
            // JourneyProgress only writes for players in active, entity-ticking chunks.
            // Additional probes use a meal circle or the distant side of the pass.
            if (widePad) {
                for (var pos : mark==4 ? List.of(at.east(17)) : List.of(at.north(18), at.north(20), at.south(5).east(23), at.south(11)))
                    if (!w.isPositionEntityTicking(pos) || !w.areEntitiesLoaded(new ChunkPos(pos).toLong())) return;
            }
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            var area = new AABB(at).inflate(7);
            try {
                h.assertTrue(w.getEntities((Entity)null, area).isEmpty(), "Unoccupied encounter fixture");
                for (var pos : BlockPos.betweenClosed(at.offset(-6,-1,-6), at.offset(6,-1,6))) {
                    h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "Only use vacant air");
                    floor.add(pos.immutable());
                    w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                }
                try (var a = new Visitor(w, at); var b = new Visitor(w, at.north())) {
                    JourneyDirectorAdmission.check(w, atlas, a.p, b.p, () -> {
                        try (var f = new Fixture(h, at, mark, a, b)) { test.run(f); }
                    });
                }
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Director fixture: " + e.getMessage(), e);
            } finally {
                try {
                    for (var pos : floor) w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    source.removeRegionTicket(PAD, chunk, padRadius, ticket, false);
                }
            }
            h.succeed();
        });
    }

    /** Use the existing registered CampLessonProbe wrapper without changing its visibility. */
    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;
        boolean closed;

        Visitor(ServerLevel w, BlockPos where) throws Exception {
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            var player = field(type, "p");
            host = (AutoCloseable) ctor.newInstance(w, where);
            p = (CampLessonProbe) player.get(host);
        }

        @Override public void close() throws Exception {
            if (!closed) {
                closed = true;
                host.close();
            }
        }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    // Only the private director clock advances. Do not write Level.gameTime or a traveller checkpoint.
    private static void journeyAt(Fixture f, long tick) throws Exception {
        var update = IslandJourney.class.getDeclaredMethod("update", long.class);
        update.setAccessible(true);
        try {
            update.invoke(f.director, tick);
        } catch (java.lang.reflect.InvocationTargetException wrapped) {
            if (wrapped.getCause() instanceof Exception e) throw e;
            if (wrapped.getCause() instanceof Error e) throw e;
            throw wrapped;
        }
    }

    private static long journeyLineCount(CampLessonProbe p, String suffix) {
        return p.received(NpcDialoguePayload.class).stream()
                .filter(m -> m.mode() == NpcDialoguePayload.Mode.NARRATION
                        && DialogueChannelChecks.hasPage(m, LINE + suffix)).count();
    }

    private static void journeyOpening(Fixture f, boolean erisFirst) throws Exception {
        var p = f.a.p;
        f.contact(p, f.pair().guide());
        f.choose(p, NEXT);
        var turn = f.choice(p, LINE + "treant.choice.player_first");
        f.h.assertTrue(turn.choices().size() == 2 && DialogueChannelChecks.contains(
                turn.choices().get(1), LINE + "treant.choice.eris_first"), "Both real openings must be offered");
        p.answer(turn, erisFirst ? 1 : 0);
        f.h.assertFalse(NpcDialogues.reading(p), "The actual opening choice closes its turn");
        f.checkStep(p, Step.SCOUT);
    }

    @GameTest(template = "empty", batch = "journeyPersonalPeace", timeoutTicks = 2400)
    public static void peacefulNeedsAnAnswerAndAPersonalDemonstration(GameTestHelper h) {
        run(h, 2, f -> {
            var data = f.w.getServer().getWorldData();
            var old = data.getDifficulty();
            var tick = f.w.getGameTime();
            try {
                // Same synchronous callback only. No server.setDifficulty, packets, difficulty
                // lock changes, rule changes, or scheduled work while this override is installed.
                data.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL);
                h.assertTrue(f.w.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL, "Peaceful fixture");
                f.open(true);
                f.join();
                var guide = f.pair().guide();
                var a = f.a.p;
                var b = f.b.p;
                journeyOpening(f, false);
                journeyAt(f, tick + 37);
                f.checkStep(a, Step.SCOUT);
                f.checkStep(b, Step.SCOUT);
                h.assertTrue(!guide.swinging && journeyLineCount(a, "treant.peaceful_demo") == 0,
                        "No early demonstration");
                journeyAt(f, tick + 38);
                h.assertTrue(guide.swinging && guide.swingingArm == net.minecraft.world.InteractionHand.MAIN_HAND
                        && journeyLineCount(a, "treant.peaceful_demo") == 1
                        && journeyLineCount(b, "treant.peaceful_demo") == 0, "Only A accepted the demonstration");
                var cleared = JourneyProgress.read(a);
                h.assertTrue(cleared.step() == Step.CAMP && cleared.opening() == Opening.PEACEFUL,
                        "Record the demonstrated solution, not a player kill");
                f.checkStep(b, Step.SCOUT);
                journeyAt(f, tick + 39);
                h.assertTrue(f.get("opponent") == null && f.wood() == 0
                        && f.w.getEntitiesOfClass(StoneTreantEntity.class, new AABB(f.at).inflate(7)).isEmpty()
                        && journeyLineCount(a, "treant.peaceful_demo") == 1, "No hostile, wood or duplicate demo");
            } finally {
                data.setDifficulty(old);
            }
            h.assertTrue(f.w.getDifficulty() == old && f.w.getGameTime() == tick, "Restore original test difficulty");
        });
    }

    @GameTest(template = "empty", batch = "journeyErisFirst", timeoutTicks = 2400)
    public static void erisProbesOnceAfterHerOwnOpening(GameTestHelper h) {
        run(h, 2, f -> journeySwing(f, true, false));
    }

    @GameTest(template = "empty", batch = "journeyIdleSwing", timeoutTicks = 2400)
    public static void erisIntervenesOnceWhenThePlayerDoesNotAct(GameTestHelper h) {
        run(h, 2, f -> journeySwing(f, false, false));
    }

    @GameTest(template = "empty", batch = "journeyInterceptedSwing", timeoutTicks = 2400)
    public static void aBystanderEnteringTheSwingCannotBeHitThrough(GameTestHelper h) {
        run(h, 2, f -> journeySwing(f, true, true));
    }

    @GameTest(template = "empty", batch = "journeyAbandonedSwing", timeoutTicks = 2400)
    public static void losingTheLastAttackerDisarmsTheSwingButNotTheOtherVisitorsParty(GameTestHelper h) {
        run(h, 2, f -> journeySwing(f, true, false, true));
    }

    private static void journeySwing(Fixture f, boolean erisFirst, boolean blocked) throws Exception {
        journeySwing(f,erisFirst,blocked,false);
    }

    private static void journeySwing(Fixture f, boolean erisFirst, boolean blocked, boolean disconnect) throws Exception {
        var h = f.h;
        f.open(true);
        f.join();
        var tree = f.tree();
        var eris = f.pair().eris();
        var a = f.a.p;
        var b = f.b.p;
        var start = a.position();
        float hp = tree.getHealth();
        float visitorHp = b.getHealth();
        long now = f.w.getGameTime();
        int delay = erisFirst ? 19 : 240;
        journeyOpening(f, erisFirst);
        journeyAt(f, now + delay - 1);
        h.assertTrue(f.get("bladeMark") == null && !eris.demonstrating() && JourneyTreant.hits(tree) == 0,
                "No early approach");
        journeyAt(f, now + delay);
        var mark = (BlockPos) f.get("bladeMark");
        h.assertTrue(mark != null && !eris.demonstrating() && JourneyTreant.hits(tree) == 0,
                "The first beat chooses feet without dealing damage");
        h.assertTrue(journeyLineCount(a, "treant.eris_step_in") == (erisFirst ? 0 : 1)
                && journeyLineCount(b, "treant.eris_step_in") == 0, "Only the idle reader gets the intervention line");

        // Order through the director, then compress the approach on the isolated floor.
        // Walk the two clear axis segments by collision-aware movement, never by teleport.
        long order = now + delay + 10 - Math.floorMod(now + delay, 10L);
        journeyAt(f, order);
        h.assertTrue(!eris.demonstrating() && JourneyTreant.hits(tree) == 0, "Wait for physical arrival");
        var goal = mark.getBottomCenter();
        journeyStride(f, eris, new net.minecraft.world.phys.Vec3(0, 0, goal.z - eris.getZ()));
        journeyStride(f, eris, new net.minecraft.world.phys.Vec3(goal.x - eris.getX(), 0, 0));
        h.assertTrue(eris.onGround() && eris.position().distanceToSqr(goal) < 1.0e-6
                && eris.distanceToSqr(tree) < 16 && eris.hasLineOfSight(tree), "Real clear strike position");
        long swing = order + 10;
        journeyAt(f, swing);
        h.assertTrue(eris.demonstrating() && eris.swinging
                && eris.swingingArm == net.minecraft.world.InteractionHand.MAIN_HAND
                && (long) f.get("swingAt") == swing, "Director started the real main-hand swing");
        journeyAt(f, swing + 5);
        h.assertTrue(tree.getHealth() == hp && JourneyTreant.hits(tree) == 0, "Windup cannot deal early damage");
        if (disconnect) {
            f.a.close();
            journeyAt(f,swing+6);
            h.assertTrue(f.pair().owns(eris) && !eris.demonstrating() && tree.isRemoved()
                    && f.get("opponent")==null && JourneyTreant.hits(tree)==0 && f.wood()==0,
                    "An unanswered player must not inherit a pending strike or damaged opponent");
            f.checkStep(b,Step.SCOUT);
            return;
        }
        if (blocked) {
            // B crosses only after the windup. The actors, B and the root must still have distinct boxes.
            var middle = eris.position().lerp(tree.position(), .5);
            b.stand(middle, 0);
            h.assertTrue(!b.getBoundingBox().intersects(tree.getBoundingBox())
                    && !b.getBoundingBox().intersects(eris.getBoundingBox())
                    && b.getBoundingBox().clip(eris.getEyePosition(), tree.getBoundingBox().getCenter()).isPresent()
                    && eris.hasLineOfSight(tree), "A real player, not a wall, crosses the strike segment");
        }
        journeyAt(f, swing + 6);
        int hits = blocked ? 0 : 1;
        h.assertTrue(JourneyTreant.hits(tree) == hits && tree.getHealth() == hp - 4F * hits
                && b.getHealth() == visitorHp, "At contact the blade must neither hit nor pass through a bystander");
        journeyAt(f, swing + 14);
        h.assertFalse(eris.demonstrating(), "End the gesture after recovery");
        journeyAt(f, swing + 160);
        h.assertTrue(JourneyTreant.hits(tree) == hits && tree.getHealth() == hp - 4F * hits
                && tree.isAlive() && f.wood() == 0 && a.position().equals(start)
                && journeyLineCount(a, "treant.eris_step_in") == (erisFirst ? 0 : 1),
                "A single probing hit cannot finish the encounter or loop");
        f.checkStep(a, Step.SCOUT);
        f.checkStep(b, Step.SCOUT);
    }

    private static void journeyStride(Fixture f, RoaActor eris, net.minecraft.world.phys.Vec3 delta) {
        if (delta.lengthSqr() < 1.0e-8) return;
        var span = eris.getBoundingBox().expandTowards(delta);
        f.h.assertTrue(f.w.noCollision(eris, span) && f.w.getEntities(eris, span,
                e -> e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive()).isEmpty(),
                "Fixture cannot move a body through another actor or a wall");
        eris.move(net.minecraft.world.entity.MoverType.SELF, delta.add(0, -.08, 0));
    }

    @GameTest(template = "empty", batch = "journeyPaidWater", timeoutTicks = 2400)
    public static void aPaidWaterBoltKillMustCommitAndDropWetWood(GameTestHelper h) {
        run(h, 2, f -> {
            f.open(true);
            f.join();
            var tree = f.tree();
            var a = f.a.p;
            var staff = dev.joblessreincarnation.registry.ModContent.TRAINING_STAFF.get();
            a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, staff.getDefaultInstance());
            a.getData(dev.joblessreincarnation.registry.ModAttachments.KNOWLEDGE)
                    .learn(dev.joblessreincarnation.magic.WaterMagic.SPELL);
            a.setData(dev.joblessreincarnation.registry.ModAttachments.MANA, dev.joblessreincarnation.magic.ManaData.full(100));
            journeyOpening(f, false);
            var area = new AABB(f.at).inflate(7);
            try {
                for (int shot = 1; shot <= 2; shot++) {
                    // The second spell is a fresh paid release after the real cooldown handlers.
                    if (shot == 2) {
                        for (int t = 0; t < 25; t++) {
                            a.getCooldowns().tick();
                            dev.joblessreincarnation.magic.ManaEvents.onPlayerTick(
                                    new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(a));
                            if (tree.invulnerableTime > 0) tree.invulnerableTime--;
                        }
                    }
                    var aim = tree.getBoundingBox().getCenter().subtract(a.getEyePosition());
                    a.setYRot((float) Math.toDegrees(Math.atan2(-aim.x, aim.z)));
                    a.setXRot((float) -Math.toDegrees(Math.atan2(aim.y, Math.hypot(aim.x, aim.z))));
                    var mana = dev.joblessreincarnation.registry.ModAttachments.MANA;
                    int before = a.getData(mana).mana();
                    h.assertTrue(dev.joblessreincarnation.magic.WaterMagic.cast(a, 1F)
                            && a.getData(mana).mana() == before - dev.joblessreincarnation.magic.WaterControl.manaCost(1F),
                            "Actual shaped cast and mana payment " + shot);
                    var bolts = f.w.getEntitiesOfClass(dev.joblessreincarnation.magic.WaterBolt.class, area,
                            bolt -> bolt.getOwner() == a);
                    h.assertTrue(bolts.size() == 1, "A single admitted projectile");
                    var bolt = bolts.getFirst();
                    for (int t = 0; t < 6 && !bolt.isRemoved(); t++) bolt.tick();
                    h.assertTrue(bolt.isRemoved() && JourneyTreant.hits(tree) == shot
                            && tree.isDeadOrDying() == (shot == 2), "Water collision and real damage " + shot);
                    h.assertTrue(journeyWetWood(f) == 0 && f.wood() == 0, "No wood before the director commits");
                    f.tick();
                    f.checkStep(a, shot == 1 ? Step.SCOUT : Step.CAMP);
                }
                int count = journeyWetWood(f);
                h.assertTrue(count >= 1 && count <= 2 && f.wood() == 0 && !tree.isRemoved()
                        && JourneyProgress.read(a).opening() == Opening.PLAYER
                        && journeyLineCount(a, "treant.clear_ruijerd_wet") == 1
                        && journeyLineCount(a, "treant.clear_ruijerd") == 0
                        && journeyLineCount(f.b.p, "treant.clear_ruijerd_wet") == 0
                        && journeyLineCount(a, "treant.eris_upset") == 0, "One wet yield for two water hits");
                f.tick();
                f.deathAnimation(tree);
                h.assertTrue(journeyWetWood(f) == count && f.wood()==0, "No duplicate wet yield");
                f.checkStep(f.b.p, Step.SCOUT);
            } finally {
                for (var bolt : f.w.getEntitiesOfClass(dev.joblessreincarnation.magic.WaterBolt.class,
                        area, e -> e.getOwner() == a)) bolt.discard();
            }
        });
    }

    private static int journeyWetWood(Fixture f) {
        return f.w.getEntitiesOfClass(ItemEntity.class, new AABB(f.at).inflate(7)).stream()
                .map(ItemEntity::getItem).filter(stack -> stack.is(DemonSupplies.get("treant_wet_wood")))
                .mapToInt(stack -> stack.getCount()).sum();
    }

    // Same-tick movement on the real support directly around the existing P2/P4 fixtures.
    private static void walkCaseSegment(Fixture f, Entity actor, BlockPos end) {
        var delta = end.getBottomCenter().subtract(actor.position());
        f.h.assertTrue(Math.abs(delta.y) < 1.0e-6 && (Math.abs(delta.x) < 1.0e-6 || Math.abs(delta.z) < 1.0e-6),
                "Only level, axis-aligned steps on the test floor");
        int steps = (int) Math.ceil(delta.length());
        for (int i = 0; i < steps; i++) {
            var step = delta.scale(1.0 / steps);
            var span = actor.getBoundingBox().expandTowards(step);
            f.h.assertTrue(f.w.noCollision(actor, span) && f.w.getEntities(actor, span,
                    e -> e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive()).isEmpty(),
                    "Cannot walk through another body or wall");
            actor.move(net.minecraft.world.entity.MoverType.SELF, step.add(0, -.08, 0));
            f.h.assertTrue(actor.onGround(), "Every footprint must have support");
        }
        f.h.assertTrue(actor.position().distanceToSqr(end.getBottomCenter()) < 1.0e-6, "Physical arrival");
    }

    @GameTest(template = "empty", batch = "journeyKeepQuarry", timeoutTicks = 2400)
    public static void circlingBehindTheTreeKeepsTheSameAnsweredEncounter(GameTestHelper h) {
        run(h, 2, f -> {
            var a = f.a.p;
            // Preserve the original quarry so Fixture.tree() binds the real site there.
            // Only the scout waypoint changes: the witness starts nine blocks north of the tree.
            var r = f.route;
            var scout = f.at.north(6);
            var route = new JourneyRoute(scout, r.quarry(), r.camp(), r.hearth(), r.rack(), r.cover(), r.pass());
            f.b.p.stand(f.at.west(5).getBottomCenter(), 0);
            a.stand(scout.getBottomCenter(), 0);
            var ctor = IslandJourney.class.getDeclaredConstructor(ServerLevel.class, JourneyRoute.class);
            ctor.setAccessible(true);
            f.director = ctor.newInstance(f.w, route);
            h.assertTrue(f.trips.putIfAbsent(f.w, f.director) == null, "Fresh isolated director");
            f.admit(a);
            f.tick();
            h.assertTrue(IslandJourney.busy(f.w) && Boolean.TRUE.equals(f.get("atStop")), "Reached the scout stop");
            var tree = f.tree();
            var identity = tree.getUUID();
            journeyOpening(f, false);
            var start = f.w.getGameTime();
            walkCaseSegment(f, a, f.at);
            h.assertTrue(tree.hurt(f.w.damageSources().playerAttack(a), 3F)
                    && tree.isAlive() && JourneyTreant.hits(tree) == 1, "Accepted a real opening hit");
            float wounded = tree.getHealth();
            journeyAt(f, start + 10);
            walkCaseSegment(f, a, f.at.east(3));
            walkCaseSegment(f, a, r.quarry().east(3));
            journeyAt(f, start + 20);
            var rear = r.quarry().south(3);
            walkCaseSegment(f, a, rear.east(3));
            walkCaseSegment(f, a, rear);
            h.assertTrue(!scout.closerToCenterThan(a.position(), 11)
                    && r.quarry().closerToCenterThan(a.position(), 28)
                    && Math.abs(a.distanceToSqr(tree) - 9.0) < 1.0e-6,
                    "Behind the tree, twelve from SCOUT but only three from the target");
            for (int elapsed : List.of(30, 40, 50)) {
                journeyAt(f, start + elapsed);
                h.assertTrue(f.get("opponent") == tree && f.w.getEntity(identity) == tree && tree.isAlive()
                        && tree.getHealth() == wounded && JourneyTreant.hits(tree) == 1,
                        "A positioning pass discarded or replaced the wounded tree at +" + elapsed);
            }
            f.checkStep(a, Step.SCOUT);
            // A stronger follow-up also exercises the normal damage cooldown, without changing it.
            h.assertTrue(tree.hurt(f.w.damageSources().playerAttack(a), 100F)
                    && tree.isDeadOrDying() && JourneyTreant.hits(tree) == 2,
                    "The original participant must be able to finish without answering again");
            journeyAt(f, start + 51);
            var saved = JourneyProgress.read(a);
            h.assertTrue(saved.step() == Step.CAMP && saved.opening() == Opening.PLAYER && !tree.isRemoved(),
                    "Only the actual defeat commits the original choice");
            f.deathAnimation(tree);
            f.checkStep(f.b.p, Step.SCOUT);
        });
    }

    @GameTest(template = "empty", batch = "journeyEarlyPass", timeoutTicks = 2400)
    public static void personalPassFootfallSurvivesLeavingBeforeTheGuideSettles(GameTestHelper h) {
        run(h, 4, f -> {
            var a = f.a.p;
            var b = f.b.p;
            var pass = f.route.pass();
            f.seed(a, Step.CLIMB);
            f.seed(b, Step.CLIMB);
            a.stand(pass.north(5).getBottomCenter(), 0);
            b.stand(pass.east(4).north().getBottomCenter(), 0);
            f.open(true);
            f.join();
            f.checkStep(a, Step.CLIMB);
            f.checkStep(b, Step.CLIMB);
            var guide = f.pair().guide();
            var girl = f.pair().eris();
            var cover = f.route.cover();
            var now = f.w.getGameTime();
            // Keep both live actors, but leave one physical step of the guide's order unfinished.
            walkCaseSegment(f, guide, cover.north());
            journeyAt(f, now + 10);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && !guide.blockPosition().equals(cover),
                    "Pair is still approaching before either player arrives");
            walkCaseSegment(f, a, pass);
            h.assertTrue(IslandJourney.atPass(a, pass) && !IslandJourney.atPass(b, pass), "Only A stands at P4");
            // A one-frame visit between the old five-tick checks, not a full positioning interval.
            journeyAt(f, now + 11);
            h.assertTrue(Boolean.FALSE.equals(f.get("atStop")) && f.pair().owns(guide) && f.pair().owns(girl),
                    "The visit cannot depend on an already settled pair");
            f.checkStep(a, Step.VIEWED);
            f.checkStep(b, Step.CLIMB);

            walkCaseSegment(f, a, pass.south());
            walkCaseSegment(f, a, pass.east(4).south());
            journeyAt(f, now + 12);
            h.assertTrue(!IslandJourney.atPass(a, pass) && NpcDialogues.validSpeaker(a, girl)
                    && IslandJourney.interact(a, girl) && !NpcDialogues.reading(a),
                    "A has seen the pass but the pair is not yet ready to speak");
            walkCaseSegment(f, guide, cover);
            journeyAt(f, now + 20);
            h.assertTrue(Boolean.TRUE.equals(f.get("atStop")) && !IslandJourney.atPass(a, pass)
                    && !IslandJourney.atPass(b, pass), "The pair has arrived with both players off the viewpoint");
            f.checkStep(a, Step.VIEWED);
            f.checkStep(b, Step.CLIMB);
            h.assertTrue(NpcDialogues.validSpeaker(b, girl) && IslandJourney.interact(b, girl)
                    && !NpcDialogues.reading(b), "B cannot borrow A's sighting from the same conversation range");
            var finalTurn = f.pass(a);
            b.answer(finalTurn, 0);
            f.checkStep(a, Step.VIEWED);
            f.checkStep(b, Step.CLIMB);
            f.choose(a, NEXT);
            f.checkStep(a, Step.COMPLETE);
            f.checkStep(b, Step.CLIMB);
        });
    }

    @GameTest(template="empty",batch="journeyReturnLogout",timeoutTicks=2400)
    public static void lastAnswerThenLogoutReleasesOnlyTheReturningParty(GameTestHelper h) {
        run(h,4,f -> {
            var a=f.a.p;
            f.seed(a,Step.CLIMB);
            f.open(false);
            var man=f.pair().guide();
            var girl=f.pair().eris();
            f.pass(a);
            f.choose(a,NEXT);
            f.checkStep(a,Step.COMPLETE);
            h.assertTrue(f.pair()==null && !man.isRemoved() && !girl.isRemoved() && f.get("walkBack")!=null,
                    "Last answer transfers the live pair without a gap");
            f.a.close();
            h.assertTrue(man.isRemoved() && girl.isRemoved() && f.get("walkBack")==null,
                    "The speaker who completed the pass disconnected");
        });
    }

    @GameTest(template="empty",batch="journeyReturnBorrow",timeoutTicks=2400)
    public static void returnImmediatelyYieldsToAnActualBorrower(GameTestHelper h) {
        run(h,4,f -> {
            var a=f.a.p;
            f.seed(a,Step.CLIMB);
            f.open(false);
            var man=f.pair().guide();
            var girl=f.pair().eris();
            f.pass(a);
            f.choose(a,NEXT);
            h.assertTrue(!man.isRemoved() && !girl.isRemoved() && !IslandJourney.busy(f.w),
                    "A return is visible without holding the next queue position");
            h.assertTrue(FirstFire.yieldToVillage(f.w) && man.isRemoved() && girl.isRemoved()
                    && f.get("walkBack")==null,"A new borrow can claim the same two identities immediately");
            f.checkStep(a,Step.COMPLETE);
        });
    }

    @GameTest(template="empty",batch="journeyReturnShutdown",timeoutTicks=2400)
    public static void stopCannotStrandEitherActorOnTheWayBack(GameTestHelper h) {
        run(h,4,f -> {
            f.seed(f.a.p,Step.CLIMB);
            f.open(false);
            var man=f.pair().guide();
            var girl=f.pair().eris();
            f.pass(f.a.p);
            f.choose(f.a.p,NEXT);
            h.assertTrue(f.get("walkBack")!=null && !girl.isRemoved() && !man.isRemoved(),"Started walking back");
            IslandJourney.stop(new net.neoforged.neoforge.event.server.ServerStoppingEvent(f.w.getServer()));
            h.assertTrue(!f.trips.containsKey(f.w) && man.isRemoved() && girl.isRemoved() && f.get("walkBack")==null,
                    "Server shutdown releases exactly this same pair");
        });
    }

    @GameTest(template="empty",batch="journeyOutsideLane",timeoutTicks=2400)
    public static void leavingTheRouteWarnsOnlyTheDepartingMemberOnce(GameTestHelper h) {
        run(h,4,f -> {
            var a=f.a.p;
            var b=f.b.p;
            f.seed(a,Step.CLIMB);
            f.seed(b,Step.CLIMB);
            f.open(true);
            f.join();
            var left="message.jobless_reincarnation.migurd.party.left";
            var man=f.pair().guide();
            var girl=f.pair().eris();
            var atlas=new DemonAtlas(f.w.getSeed());
            var top=atlas.marks().get(4);
            var camp=atlas.marks().get(3);
            int dx=top.x()-camp.x(), dz=top.z()-camp.z();
            double length=Math.hypot(dx,dz);
            var inside=new net.minecraft.world.phys.Vec3(top.x()+.5+109.9*dx/length,
                    a.getY(),top.z()+.5+109.9*dz/length);
            var outside=inside.add(.2*dx/length,0,.2*dz/length);
            var old=a.position();
            long initial=a.notices(left), other=b.notices(left);
            long t=f.w.getGameTime();
            try {
                a.stand(inside,0);
                journeyAt(f,t+1);
                h.assertTrue(a.notices(left)==initial && f.pair().owns(man),"Within the road, retain the traveller");
                a.stand(outside,0);
                journeyAt(f,t+2);
                journeyAt(f,t+3);
                h.assertTrue(a.notices(left)==initial+1 && b.notices(left)==other && !IslandJourney.guiding(a)
                        && f.pair().owns(man) && f.pair().owns(girl), "Only the departing traveller receives the notice");
            } finally { a.stand(old,0); }
        });
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel w;
        final BlockPos at;
        final Visitor a, b;
        final JourneyRoute route;
        final Map<ServerLevel, IslandJourney> trips;
        final List<StoneTreantEntity> trees = new ArrayList<>();
        IslandJourney director;

        @SuppressWarnings("unchecked")
        Fixture(GameTestHelper h, BlockPos at, int mark, Visitor a, Visitor b) throws Exception {
            this.h = h;
            this.at = at;
            this.a = a;
            this.b = b;
            w = h.getLevel();
            route = new JourneyRoute(mark == 2 ? at : at.north(40), at.south(3),
                    mark == 3 ? at : at.south(40), at.south(5), at.east(4),
                    at.west(3), mark == 4 ? at : at.south(80));
            trips = (Map<ServerLevel, IslandJourney>) field(IslandJourney.class, "TRIPS").get(null);
            h.assertFalse(trips.containsKey(w) || MigurdVisit.borrowed(w), "Do not replace a real party");
        }

        // Later-stop fixtures use the public persistent state machine solely for setup.
        void seed(CampLessonProbe p, Step target) throws Exception {
            var progress = JourneyProgress.read(p).clear(p, Opening.PLAYER);
            if (target == Step.CAMP) return;
            for (var step : List.of(Step.MEAL, Step.SPEAR, Step.CLIMB)) progress = progress.advance(p, step);
            h.assertTrue(target == progress.step(), "Unexpected starting point");
        }

        void bind(boolean both) throws Exception {
            var ctor = IslandJourney.class.getDeclaredConstructor(ServerLevel.class, JourneyRoute.class);
            ctor.setAccessible(true);
            director = ctor.newInstance(w, route);
            h.assertTrue(trips.putIfAbsent(w, director) == null, "Previous lease not released");
            admit(a.p);
            if (both) admit(b.p);
        }

        void open(boolean both) throws Exception {
            bind(both);
            tick();
            h.assertTrue(IslandJourney.busy(w) && pair() != null && pair().guide() != null && pair().eris() != null,
                    "No physical party at the stop");
        }

        void admit(CampLessonProbe p) throws Exception {
            FirstFire.arrived(p);
            h.assertTrue(FirstFire.canVisitVillage(p), "Current AT_CAMP owner with VILLAGE");
            for (String name : List.of("eligible", "onRoad", "admit")) {
                var method = IslandJourney.class.getDeclaredMethod(name, ServerPlayer.class);
                method.setAccessible(true);
                var result = method.invoke(director, p);
                if (!name.equals("admit")) h.assertTrue(Boolean.TRUE.equals(result), "Rejected: " + name);
            }
        }

        void tick() { IslandJourney.tick(new ServerTickEvent.Post(() -> true, w.getServer())); }

        Object get(String key) throws Exception { return field(IslandJourney.class, key).get(director); }
        JourneyParty pair() throws Exception { return (JourneyParty) get("pair"); }

        void contact(CampLessonProbe p, Mob npc) {
            h.assertTrue(npc != null && NpcDialogues.validSpeaker(p, npc)
                    && IslandJourney.interact(p, npc) && NpcDialogues.reading(p), "Expected private journey turn");
        }

        NpcDialoguePayload choice(CampLessonProbe p, String key) {
            var turn = p.lastTurn();
            h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && NpcDialogues.reading(p)
                    && !turn.choices().isEmpty() && DialogueChannelChecks.contains(turn.choices().getFirst(), key),
                    "Expected " + key);
            return turn;
        }

        void choose(CampLessonProbe p, String key) { p.answer(choice(p, key), 0); }

        void join() throws Exception {
            contact(b.p, pair().eris());
            choose(b.p, JOIN);
            h.assertTrue(!NpcDialogues.reading(b.p), "Join consumed only the invitation");
        }

        void checkStep(ServerPlayer p, Step expected) throws Exception {
            h.assertValueEqual(JourneyProgress.read(p).step(), expected, "Personal checkpoint");
        }

        NpcDialoguePayload pass(CampLessonProbe p) throws Exception {
            contact(p, pair().eris());
            choose(p, NEXT);
            choose(p, LINE+"pass.choice.plan_entry");
            choose(p, NEXT);
            return choice(p, NEXT);
        }

        // Run the director's actual visibility/cleanup decision, substituting only the
        // existing flat-server tree factory for the Fittoa natural-floor lookup.
        void preview(long now) throws Exception {
            var due=IslandJourney.class.getDeclaredMethod("previewDue",long.class);
            due.setAccessible(true);
            if ((boolean)due.invoke(director,now)) tree();
        }

        void sameTree(StoneTreantEntity tree,UUID id,String phase) throws Exception {
            h.assertTrue(get("opponent")==tree && tree.getUUID().equals(id) && trees.size()==1,
                    "Director replaced the original stone at "+phase);
            h.assertTrue(w.getEntity(id)==tree && !tree.isRemoved() && tree.isAlive(),
                    "World lost the original stone at "+phase);
            h.assertTrue(tree.onGround() && tree.position().distanceToSqr(route.quarry().getBottomCenter())<.01,
                    "Unrooted test actor at "+phase+": grounded="+tree.onGround()+" feet="+tree.position());
        }

        boolean participates(ServerPlayer player) throws ReflectiveOperationException {
            var active=IslandJourney.class.getDeclaredMethod("participant",ServerPlayer.class);
            active.setAccessible(true);
            return (boolean)active.invoke(director,player);
        }

        boolean siteWarning(CampLessonProbe p) throws ReflectiveOperationException {
            var hints=(List<?>)field(CampLessonProbe.class,"hints").get(p);
            for (var hint:hints) if (hint instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket msg
                    && DialogueChannelChecks.contains(msg.content(),"message.jobless_reincarnation.migurd.site_unavailable"))
                return true;
            return false;
        }

        void northOfStone(CampLessonProbe p,int distance) {
            var pos=route.quarry().north(distance);
            // Flat fixture only: keep the real actor in a loaded chunk; movement between samples
            // is not a claim about navigation. The director must not request this or any other chunk.
            w.getChunkSource().getChunk(pos.getX()>>4,pos.getZ()>>4,
                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);
            p.stand(pos.getBottomCenter(),0);
        }

        StoneTreantEntity tree() throws Exception {
            var opponent = field(IslandJourney.class, "opponent");
            h.assertTrue(opponent.get(director) == null, "No duplicate encounter");
            var member = IslandJourney.class.getDeclaredMethod("participant", ServerPlayer.class);
            member.setAccessible(true);
            var mob = JourneyDirectorTree.add(w, route.quarry(), player -> {
                try { return (boolean) member.invoke(director, player); }
                catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
            trees.add(mob);
            opponent.set(director, mob);
            return mob;
        }

        StoneTreantEntity lethal() throws Exception {
            open(true);
            join();
            var tree = tree();
            h.assertFalse(tree.hurt(w.damageSources().playerAttack(b.p), 100), "Joining alone is not an answer");
            contact(b.p, pair().eris());
            choose(b.p, NEXT);
            choice(b.p, LINE+"treant.choice.player_first");
            contact(a.p, pair().guide());
            choose(a.p, NEXT);
            choose(a.p, LINE+"treant.choice.player_first");
            h.assertFalse(tree.hurt(w.damageSources().playerAttack(b.p), 100), "No attack before answering");
            h.assertTrue(tree.hurt(w.damageSources().playerAttack(a.p), 100) && tree.isDeadOrDying()
                    && JourneyTreant.hits(tree) == 1 && wood() == 0, "One real lethal hit, no pre-commit wood");
            return tree;
        }

        int wood() {
            return w.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(7)).stream()
                    .map(ItemEntity::getItem).filter(stack -> stack.is(DemonSupplies.get("treant_dry_wood")))
                    .mapToInt(stack -> stack.getCount()).sum();
        }

        void kill() throws Exception {
            var tree = lethal();
            var stale = b.p.lastTurn();
            tick();
            b.p.answer(stale, 0);
            checkStep(a.p, Step.CAMP);
            checkStep(b.p, Step.SCOUT);
            h.assertTrue(!tree.isRemoved() && wood() >= 1 && wood() <= 2,
                    "The director must settle one dry yield after the commit");
            h.assertTrue(journeyLineCount(a.p,"treant.ruijerd_soothe")==1
                    && journeyLineCount(b.p,"treant.ruijerd_soothe")==0,
                    "The dry one-hit cue belongs only to the confirmed player");
            h.assertTrue(a.p.received(NpcDialoguePayload.class).stream().anyMatch(p ->
                    DialogueChannelChecks.hasPage(p, LINE+"treant.eris_upset")), "Missing one-hit reaction");
            int before = wood();
            tick();
            deathAnimation(tree);
            h.assertTrue(before == wood(), "Repeated tick cannot duplicate the yield");
        }

        void deathAnimation(StoneTreantEntity tree) throws Exception {
            h.assertTrue(get("opponent") == null && tree.deathTime == 0 && tree.isDeadOrDying()
                    && !tree.isRemoved() && tree.visualPhase()==StoneTreantEntity.Motion.DEATH
                    && !JourneyTreant.releaseLoot(tree), "A credited corpse belongs to the vanilla death clock");
            int dry=wood(), wet=journeyWetWood(this);
            for (int n=1;n<20;n++) {
                tree.tick();
                h.assertTrue(!tree.isRemoved() && tree.deathTime==n
                        && tree.visualPhase()==StoneTreantEntity.Motion.DEATH, "Truncated death tick "+n);
            }
            tree.tick();
            h.assertTrue(tree.isRemoved() && tree.deathTime==20 && !JourneyTreant.releaseLoot(tree)
                    && dry==wood() && wet==journeyWetWood(this), "Final removal must not duplicate the yield");
        }

        @Override public void close() throws Exception {
            try {
                if (!a.closed) FirstFire.left(a.p);
                if (!b.closed) FirstFire.left(b.p);
                if (director != null && trips.get(w) == director) {
                    var close = IslandJourney.class.getDeclaredMethod("close");
                    close.setAccessible(true);
                    close.invoke(director);
                }
            } finally {
                for (var tree : trees) if (!tree.isRemoved()) tree.discard();
                for (var e : w.getEntities((Entity)null, new AABB(at).inflate(7)))
                    if (e instanceof ItemEntity || e instanceof ExperienceOrb) e.discard();
            }
        }
    }

    private static boolean sawWaitRoute(CampLessonProbe p) {
        return p.received(dev.joblessreincarnation.network.RoaWaypointPayload.class).stream()
                .anyMatch(m -> !m.clear() && DialogueChannelChecks.contains(m.label(),
                        "hint.jobless_reincarnation.journey.wait_rest"));
    }

    @GameTest(template = "empty", batch = "journeySoloFade", timeoutTicks = 2400)
    public static void confirmingAloneDuringGuidanceRefreshDoesNotWaitForASecondReader(GameTestHelper h) {
        run(h,3,f -> {
            var p=f.a.p;
            f.b.close();
            f.seed(p,Step.CAMP);
            f.open(false);
            IslandJourney.served(f.w,f.route.hearth());
            f.contact(p,f.pair().guide());
            f.choose(p,LINE+"camp.choice.eat_up");
            f.contact(p,f.pair().guide());
            f.choose(p,LINE+"camp.choice.rest_for_pass");
            f.choose(p,NEXT);
            f.checkStep(p,Step.CLIMB);
            var rest=(JourneyClock.Rest)f.get("overnight");
            h.assertTrue(rest.holding() && rest.waiting(p) && f.w.getGameTime()%10==0,
                    "The single answer reaches a guidance refresh during the ten-tick fade");
            f.tick();
            h.assertFalse(sawWaitRoute(p), "No wait-for-others hint for a single traveller");
            h.assertTrue(rest.holding() && p.received(dev.joblessreincarnation.network.RoaWaypointPayload.class)
                    .stream().noneMatch(m -> !m.clear() && m.target().equals(f.route.pass())),
                    "During the fade the next destination is still hidden");
        });
    }

    private static List<RoaWaypointPayload> routesFor(CampLessonProbe p) {
        return p.received(RoaWaypointPayload.class);
    }

    private static RoaWaypointPayload campRoute(GameTestHelper h, CampLessonProbe p, BlockPos target, String key) {
        var packets = routesFor(p);
        h.assertFalse(packets.isEmpty(), "Missing personal route: " + key);
        var packet = packets.getLast();
        h.assertTrue(!packet.clear() && packet.kind() == RoaWaypointPayload.Kind.ROUTE
                && packet.target().equals(target)
                && DialogueChannelChecks.contains(packet.label(), "hint.jobless_reincarnation.journey." + key),
                "Wrong destination, hidden or stale label: " + key);
        return packet;
    }

    private static void clearedOnce(GameTestHelper h, CampLessonProbe p, int prior, RoaWaypointPayload route) {
        var packets = routesFor(p);
        h.assertTrue(packets.size() == prior + 1 && packets.getLast().clear()
                && packets.getLast().sessionId().equals(route.sessionId())
                && packets.getLast().revision() > route.revision(),
                "Hide this reader's exact live route once, without refreshing it behind the fire");
    }

    @GameTest(template = "empty", batch = "journeyCampDouse", timeoutTicks = 2400)
    public static void aColdHearthRestoresTheCookingRouteWithoutAwardingDinner(GameTestHelper h) {
        interruptedCooking(h, true);
    }

    @GameTest(template = "empty", batch = "journeyCampEmpty", timeoutTicks = 2400)
    public static void removingTheMeatWhileLitRestoresTheCookingRoute(GameTestHelper h) {
        interruptedCooking(h, false);
    }

    /** One isolated server tick, repeating the real director refresh at distinct input states.
     * NightFlow separately checks the ten-tick bound and all 600 consecutive recipe ticks. */
    private static void interruptedCooking(GameTestHelper h, boolean douse) {
        run(h, 3, true, f -> {
            var w = f.w;
            var a = f.a.p;
            var b = f.b.p;
            f.seed(a, Step.CAMP);
            f.seed(b, Step.CAMP);
            f.open(true);
            f.join();
            var stove = f.route.hearth();
            var far = f.route.camp().south(11);
            var lit = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth")
                    .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true);
            h.assertTrue(w.isPositionEntityTicking(far) && w.getBlockState(far.below()).is(Blocks.AIR)
                    && w.getBlockState(far).isAir() && w.getBlockState(far.above()).isAir()
                    && w.getBlockState(stove).is(Blocks.AIR), "Only use the vacant extension of the night pad");
            h.assertTrue(w.setBlock(far.below(), Blocks.STONE.defaultBlockState(), 2), "Support the distant reader");
            try {
                h.assertTrue(w.setBlock(stove, lit, 3), "Real burning hearth");
                var hearth = (dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity)w.getBlockEntity(stove);
                h.assertTrue(hearth != null && stove.equals(JourneyCamp.find(w, f.route)), "Original hearth in range");
                var near = stove.north(3).getBottomCenter();
                a.stand(near, 0);
                b.stand(far.getBottomCenter(), 180);
                h.assertTrue(!f.route.camp().closerToCenterThan(b.position(),10)
                        && stove.closerToCenterThan(b.position(),10), "Outside ten from camp but within ten of stove");
                f.tick();
                f.tick();
                campRoute(h, a, stove, "light_camp");
                campRoute(h, b, stove, "light_camp");

                // Three non-meat campfire recipes leave the prompt up. The fourth slot must count.
                var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
                var hit = new net.minecraft.world.phys.BlockHitResult(stove.getCenter(), net.minecraft.core.Direction.UP,
                        stove, false);
                for (int slot = 0; slot < 4; slot++) {
                    var ingredient = slot == 3 ? DemonSupplies.get("raw_tortoise_meat") : net.minecraft.world.item.Items.POTATO;
                    a.setItemInHand(hand, new net.minecraft.world.item.ItemStack(ingredient));
                    var before = campRoute(h, a, stove, "light_camp");
                    int count = routesFor(a).size();
                    h.assertTrue(a.gameMode.useItemOn(a, w, a.getMainHandItem(), hand, hit).consumesAction()
                            && a.getMainHandItem().isEmpty() && hearth.food(slot).is(ingredient), "Actual slot " + slot);
                    f.tick();
                    if (slot < 3) campRoute(h, a, stove, "light_camp");
                    else clearedOnce(h, a, count, before);
                }
                campRoute(h, b, stove, "light_camp");
                b.stand(near.add(1,0,0), 0);
                a.stand(far.getBottomCenter(), 180);
                var peerMark = campRoute(h, b, stove, "light_camp");
                int peerCount = routesFor(b).size();
                f.tick();
                clearedOnce(h, b, peerCount, peerMark);
                campRoute(h, a, stove, "light_camp");
                h.assertTrue(hearth.food(3).is(DemonSupplies.get("raw_tortoise_meat")),
                        "Walking away cannot consume the meal");
                if (douse) {
                    h.assertTrue(w.setBlock(stove,lit.setValue(
                            net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT,false),3),
                            "Extinguish the same hearth and let its normal removal hook run");
                } else {
                    // No player operation extracts a portion from a still-burning hearth. Invoke
                    // its real slot-draining operation without touching the route or cached result.
                    var drain = hearth.getClass().getDeclaredMethod("dropUncooked", ServerLevel.class);
                    drain.setAccessible(true);
                    drain.invoke(hearth, w);
                }
                h.assertTrue(w.getBlockEntity(stove) == hearth && hearth.food(3).isEmpty()
                        && dev.joblessreincarnation.worldgen.demon.block.DemonFixtures
                                .hearthBurning(w.getBlockState(stove)) == !douse, "No stale portion or replacement stove");
                f.tick();
                campRoute(h, b, stove, "light_camp");
                campRoute(h, a, stove, "light_camp");
                f.checkStep(a, Step.CAMP);
                f.checkStep(b, Step.CAMP);
            } finally {
                try {
                    if (w.getBlockState(stove).is(lit.getBlock())) w.setBlock(stove, Blocks.AIR.defaultBlockState(), 3);
                } finally {
                    w.setBlock(far.below(), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyNightFlow", timeoutTicks = 3200)
    public static void firstPortionThroughSpearAndMorningUsesRealTicks(GameTestHelper h) {
        new NightFlow(h).begin();
    }

    /** Isolated, real server ticks. RoadClock supplies the pad, admission and actual director.
     * Real block interaction, recipe and dialogue choices. See serveOnFlatPad for the
     * one boundary supplied by the fixture when the GameTest generator has no island. */
    private static final class NightFlow implements GameTestListener {
        private static final String SLEEP = "message.jobless_reincarnation.journey.camp_sleep_narration";
        private final GameTestHelper h;
        private final ServerLevel w;
        private final RoadClock pad;
        private final java.util.function.Consumer<ServerTickEvent.Post> after = this::afterDirector;
        private long originalDay, dawn, placed = -1, accepted = -1, last = -1, postTick = -1, postDay;
        private boolean originalRule, restore, watching, closed, flatPad;
        private BlockPos stove;
        private dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity hearth;
        private Mob guide;
        private RoaWaypointPayload liveCookingRoute;
        private int routeCount;
        private long supplied = -1;

        NightFlow(GameTestHelper h) {
            this.h = h;
            pad = new RoadClock(h, Scene.NIGHT);
            w = pad.w;
        }

        void begin() {
            h.assertTrue(w.players().isEmpty() && w.getServer().getPlayerList().getPlayers().isEmpty(),
                    "Never take over a non-fixture clock");
            h.testInfo.addListener(this);
            var source = w.getChunkSource();
            source.getChunk(pad.chunk.x, pad.chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, pad.chunk, 5, pad.ticket, false);
            pad.held = true;
            h.onEachTick(this::observe);
        }

        // GameTest runs after block entities but before ServerTickEvent.Post. Capture the exact
        // post-director value so the next natural daylight increment does not mask a missed tick.
        private void afterDirector(ServerTickEvent.Post event) {
            if (closed || event.getServer() != w.getServer()) return;
            postTick = w.getGameTime();
            postDay = w.getDayTime();
        }

        private void observe() {
            if (closed) return;
            try {
                if (pad.fixture == null) {
                    h.assertTrue(h.getTick() < 2100, "Night pad did not become hot");
                    if (w.areEntitiesLoaded(pad.chunk.toLong()) && w.isPositionEntityTicking(pad.centre)
                            && w.isPositionEntityTicking(pad.centre.south(6))) setup();
                    return;
                }
                var f = pad.fixture;
                var p = pad.owner.p;
                long now = w.getGameTime();
                h.assertTrue(now - pad.initialTime < 900, "Night flow stalled");
                if (placed < 0) {
                    if (f.pair() == null || !Boolean.TRUE.equals(f.get("atStop"))) return;
                    if (supplied < 0) {
                        requestMeat(f, p);
                        supplied = now;
                        return;
                    }
                    // Sharing the portion commits a checkpoint and retires the PREVIOUS marker.
                    // Observe a fresh light_camp after that, then place just before a real Post refresh.
                    // This also lets the original elapsed=601 conversation see the elapsed=600 MEAL route.
                    if (now < supplied + 10 || now % 10 != 0) return;
                    liveCookingRoute = campRoute(h, p, stove, "light_camp");
                    routeCount = routesFor(p).size();
                    placeFirst(f, p, now);
                    return;
                }
                h.assertTrue(now == last + 1 && postTick == last, "Missed a real server tick");
                last = now;
                int elapsed = Math.toIntExact(now - placed);
                if (elapsed <= 601) {
                    long expected = dawn + 5_000 + 8_500L * (elapsed - 1) / 600;
                    h.assertTrue(postDay == expected, "Dusk after tick " + (elapsed - 1)
                            + " expected " + expected + ", got " + postDay);
                    h.assertTrue(narrations(p) == 0 && !climbMarker(p), "No night end while cooking");
                    // postTick is the previous world tick. At elapsed 600 the real stove has just
                    // finished but the last routing observation was still during cooking.
                    if (elapsed >= 11 && elapsed <= 600) clearedOnce(h, p, routeCount, liveCookingRoute);
                    if (elapsed < 600) {
                        h.assertTrue(w.getBlockEntity(stove) == hearth
                                && hearth.food(0).is(DemonSupplies.get("raw_tortoise_meat")),
                                "First serving disappeared at " + elapsed);
                        if (elapsed == 599) {
                            f.checkStep(p, Step.CAMP);
                            h.assertTrue(cookedCount() == 0, "No early roast");
                        }
                    } else if (elapsed == 600) {
                        h.assertTrue(w.getBlockEntity(stove) == hearth && hearth.food(0).isEmpty()
                                && cookedCount() == 1,
                                "One live recipe result on tick 600");
                        if (flatPad) serveOnFlatPad(f, p);
                        f.checkStep(p, Step.MEAL);
                    } else {
                        h.assertTrue(postDay == dawn + 13_500, "Night reached at precisely 600 ticks");
                        campRoute(h, p, f.route.camp(), "talk_meal");
                        f.checkStep(p, Step.MEAL);
                        f.contact(p, guide);
                        f.choose(p, LINE + "camp.choice.eat_up");
                        f.checkStep(p, Step.SPEAR);
                        f.contact(p, guide);
                        var story = f.choice(p, LINE + "camp.choice.rest_for_pass");
                        h.assertTrue(DialogueChannelChecks.hasPage(story, LINE + "camp.ruijerd_spear_1")
                                && DialogueChannelChecks.hasPage(story, LINE + "camp.ruijerd_spear_2")
                                && narrations(p) == 0, "The spear story comes first");
                    }
                    return;
                }
                if (elapsed == 606) {
                    f.choose(p, LINE + "camp.choice.rest_for_pass");
                    h.assertTrue(DialogueChannelChecks.hasPage(f.choice(p, NEXT), LINE + "camp.ruijerd_dawn"),
                            "The last spoken page must precede the night narration");
                }
                if (accepted < 0) {
                    h.assertTrue(postDay >= dawn + 13_500 && postDay < dawn + 24_000,
                            "The spear conversation must still be at night");
                    h.assertTrue(narrations(p) == 0 && !climbMarker(p), "Still reading the spear story");
                    if (elapsed < 611) return;
                    f.checkStep(p, Step.SPEAR);
                    f.choose(p, NEXT);
                    accepted = now;
                    // The personal receipt may already be saved. Moving the party and
                    // publishing the route must wait for the shared fade.
                    f.checkStep(p, Step.CLIMB);
                }
                h.assertTrue(narrations(p) == 1 && !NpcDialogues.reading(p), "Exactly one private overnight notice");
                h.assertFalse(sawWaitRoute(p), "Never send the solo player a wait-for-others marker");
                long age = now - accepted;
                if (age <= 10) {
                    // At age 10 the Post event for this tick has not yet run.
                    h.assertTrue(postDay < dawn + 24_000 && !climbMarker(p)
                            && "NIGHT".equals(String.valueOf(f.get("movingTo"))),
                            "Left the campsite before the tenth Post");
                    return;
                }
                if (age == 11) {
                    h.assertTrue(postDay == dawn + 24_000, "Morning on the tenth Post, exactly one day boundary");
                    f.checkStep(p, Step.CLIMB);
                    h.assertTrue("PASS".equals(String.valueOf(f.get("movingTo"))),
                            "The director did not clear the night on the tenth Post");
                }
                h.assertTrue(age <= 22, "Missing route after the ordinary ten-tick guidance refresh");
                if (!climbMarker(p)) return;
                h.assertTrue(postDay >= dawn + 24_000 && postDay < dawn + 24_025, "No second morning");
                f.checkStep(p, Step.CLIMB);
                pad.lease.verify();
                release();
                h.succeed();
            } catch (Exception | AssertionError trouble) {
                throw new IllegalStateException("Night flow at game time " + w.getGameTime() + ", placed "
                        + placed + ", accepted " + accepted + ": " + trouble.getMessage(), trouble);
            }
        }

        private void setup() throws Exception {
            // Renew this same test-only pad ticket so the full recipe fits even after a slow warmup.
            w.getChunkSource().addRegionTicket(PAD, pad.chunk, 5, pad.ticket, false);
            pad.admit();
            // MigurdVisitAdmission needs a second registered visitor for its entry proof only.
            pad.peer.close();
            var pos = pad.fixture.route.hearth();
            h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "An empty isolated stove pad");
            var lit = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth")
                    .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true);
            h.assertTrue(w.setBlock(pos, lit, 3), "Place the lit test hearth before the first positioning tick");
            stove = pos;
            hearth = (dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity)w.getBlockEntity(pos);
            h.assertTrue(hearth != null && hearth.food(0).isEmpty(), "Fresh hearth entity");
        }

        private void requestMeat(Fixture f, CampLessonProbe p) throws Exception {
            h.assertTrue(w.players().size() == 1 && w.players().contains(p)
                    && w.getServer().getPlayerList().getPlayers().equals(List.of(p))
                    && ((java.util.Collection<?>)f.get("members")).size() == 1, "Single online owner");
            flatPad = !JourneyCamp.fire(w, stove);
            h.assertTrue(!flatPad || (!(w.getChunkSource().getGenerator()
                    instanceof dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator)
                    && JourneyRoute.resolve(w) == null),
                    "Do not bypass a failed fire check in a world with a real route");
            h.assertTrue(stove.equals(f.get("stove")) && IslandJourney.cookingHere(w, stove)
                    && cookedCount() == 0, "The stop owns this stove and no meal has been produced");
            h.assertTrue(!p.isCreative() && !p.isSpectator(), "Require survival interaction");
            f.checkStep(p, Step.CAMP);
            guide = f.pair().guide();
            p.stand(stove.north(3).getBottomCenter(), 0);
            var arrival = p.received(NpcDialoguePayload.class).stream()
                    .filter(m -> DialogueChannelChecks.hasPage(m, LINE + "camp.arrive_tip")).toList();
            h.assertTrue(arrival.size() == 1 && journeyLineCount(p, "camp.arrive_tip") == 1
                    && arrival.getFirst().speaker().equals(net.minecraft.network.chat.Component.translatable(
                            "entity.jobless_reincarnation.ruijerd_superdia"))
                    && arrival.getFirst().npcId() == -1 && arrival.getFirst().choices().isEmpty()
                    && !NpcDialogues.reading(p), "Automatic arrival remains a single private narration");
            int before = p.received(NpcDialoguePayload.class).size();
            h.assertTrue(p.getMainHandItem().isEmpty() && !JourneyCamp.carrying(p)
                    && NpcDialogues.validSpeaker(p, guide) && IslandJourney.interact(p, guide)
                    && campTalks(p, "camp.ruijerd_give_meat") == 1, "Guide supplies the only portion");
            finishCampReply(f, p, guide, before, "camp.ruijerd_give_meat");
            var raw = DemonSupplies.get("raw_tortoise_meat");
            var bag = p.getInventory();
            for (int slot = 0; slot < 9; slot++) if (bag.getItem(slot).is(raw)) bag.selected = slot;
            h.assertTrue(p.getMainHandItem().is(raw) && bag.countItem(raw) == 1, "Select the actual gift");
        }

        private void placeFirst(Fixture f, CampLessonProbe p, long now) throws Exception {
            var raw = DemonSupplies.get("raw_tortoise_meat");
            h.assertTrue(journeyLineCount(p, "camp.arrive_tip") == 1 && !NpcDialogues.reading(p),
                    "No repeated arrival or lingering turn before the actual hearth interaction");
            h.assertTrue(p.getMainHandItem().is(raw) && stove.equals(f.get("stove"))
                    && w.getBlockEntity(stove) == hearth && hearth.food(0).isEmpty()
                    && f.route.camp().closerToCenterThan(p.position(),10), "Same live owner, portion and empty hearth");

            var daylight = w.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
            originalDay = w.getDayTime();
            originalRule = w.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
            restore = true;
            if (!originalRule) daylight.set(true, w.getServer());
            dawn = originalDay - Math.floorMod(originalDay, 24_000L);
            w.setDayTime(dawn + 5_000);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.bus.api.EventPriority.LOWEST, ServerTickEvent.Post.class, after);
            watching = true;
            var hit = new net.minecraft.world.phys.BlockHitResult(stove.getCenter(), net.minecraft.core.Direction.UP,
                    stove, false);
            var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
            var used = p.gameMode.useItemOn(p, w, p.getMainHandItem(), hand, hit);
            h.assertTrue(used.consumesAction() && p.getMainHandItem().isEmpty() && hearth.food(0).is(raw)
                    && hearth.food(0).getCount() == 1 && narrations(p) == 0, "Actual first portion on the lit hearth");
            h.assertTrue(f.get("cooking") == hearth, "The real placement did not start dusk");
            placed = last = now;
        }

        private int cookedCount() {
            var cooked = DemonSupplies.get("cooked_tortoise_meat");
            return w.getEntitiesOfClass(ItemEntity.class, new AABB(stove).inflate(2),
                    drop -> drop.isAlive() && drop.getItem().is(cooked)).stream()
                    .mapToInt(drop -> drop.getItem().getCount()).sum();
        }

        private void serveOnFlatPad(Fixture f, CampLessonProbe p) throws Exception {
            // JourneyRoute.resolve requires FittoaChunkGenerator. The real flat-world block
            // ticker can finish a real recipe, but its island-only callback cannot fire.
            // Bridge only that boundary, after the empty slot and actual new drop were observed.
            f.checkStep(p, Step.CAMP);
            h.assertTrue(w.getBlockEntity(stove) == hearth && f.get("cooking") == hearth
                    && !JourneyCamp.fire(w, stove) && IslandJourney.cookingHere(w, stove)
                    && dev.joblessreincarnation.worldgen.demon.block.DemonFixtures.hearthBurning(w.getBlockState(stove)),
                    "No replacement, stale oven or absent witness");
            IslandJourney.served(w, stove);
        }

        private long narrations(CampLessonProbe p) {
            var sleep = p.received(NpcDialoguePayload.class).stream()
                    .filter(m -> DialogueChannelChecks.hasPage(m, SLEEP)).toList();
            h.assertTrue(sleep.stream().allMatch(m -> m.mode() == NpcDialoguePayload.Mode.NARRATION
                    && m.npcId() == -1 && m.revision() == 0 && m.npcUuid().equals(new UUID(0, 0))
                    && m.dimension().equals(w.dimension().location())
                    && m.speaker().equals(net.minecraft.network.chat.Component.empty())
                    && m.pages().size() == 1 && m.choices().isEmpty()), "Use the real rest-fade packet route");
            return sleep.size();
        }

        private boolean climbMarker(CampLessonProbe p) {
            return p.received(dev.joblessreincarnation.network.RoaWaypointPayload.class).stream()
                    .anyMatch(m -> !m.clear() && m.target().equals(pad.fixture.route.pass())
                            && DialogueChannelChecks.contains(m.label(), "hint.jobless_reincarnation.journey.climb_pass"));
        }

        private void release() {
            if (closed) return;
            closed = true;
            try {
                if (watching) net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(after);
            } finally {
                try {
                    if (stove != null && hearth != null && w.getBlockEntity(stove) == hearth)
                        w.setBlock(stove, Blocks.AIR.defaultBlockState(), 3);
                } finally {
                    try {
                        pad.release();
                    } finally {
                        if (restore) {
                            w.setDayTime(originalDay);
                            w.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT)
                                    .set(originalRule, w.getServer());
                        }
                    }
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { release(); }
    }

    @GameTest(template = "empty", batch = "journeyMealRange", timeoutTicks = 2400)
    public static void collectingSuppliesWithinTwentyFourBlocksStillCountsForDinner(GameTestHelper h) {
        run(h,3,true,f -> {
            var a=f.a.p;
            var b=f.b.p;
            f.seed(a,Step.CAMP);
            f.seed(b,Step.CAMP);
            f.open(true);
            f.join();
            var pos=f.route.hearth();
            var together=IslandJourney.class.getDeclaredMethod("hereForDinner",BlockPos.class);
            together.setAccessible(true);
            a.stand(pos.north(23).getBottomCenter(),0);
            b.stand(pos.north(25).getBottomCenter(),0);
            h.assertTrue(IslandJourney.cookingHere(f.w,pos) && !(boolean)together.invoke(f.director,pos),
                    "One participant can cook, but the whole party has to be near for dusk");
            b.stand(pos.east(23).getBottomCenter(),0);
            h.assertTrue((boolean)together.invoke(f.director,pos), "Both participants remain close enough for dusk");
            IslandJourney.served(f.w,pos);
            f.checkStep(a,Step.MEAL);
            f.checkStep(b,Step.MEAL);
            h.assertFalse(IslandJourney.cookingHere(f.w,pos),"No second scripted meal");
        });
    }

    @GameTest(template = "empty", batch = "journeyAskForRoom", timeoutTicks = 2400)
    public static void stepAsideReachesNearbyMembersEvenWhenTheLeaderWasNotBlocking(GameTestHelper h) {
        run(h,3,f -> {
            var a=f.a.p;
            var b=f.b.p;
            f.seed(a,Step.CAMP);
            f.seed(b,Step.CAMP);
            f.open(true);
            var actor=f.pair().guide();
            var readers=(Map<?,?>)f.get("reading");
            var leader=readers.get(a);
            var ask=IslandJourney.class.getDeclaredMethod("askForRoom",Mob.class,leader.getClass());
            ask.setAccessible(true);
            h.assertTrue((boolean)ask.invoke(f.director,actor,leader) && asideCount(a)==1 && asideCount(b)==0,
                    "Do not ask an unrelated visitor to move");
            f.join();
            var last=field(leader.getClass(),"lastTip");
            long before=f.w.getGameTime()-61;
            last.setLong(readers.get(b),before);
            b.stand(actor.position().add(16.01,0,0),0);
            h.assertFalse((boolean)ask.invoke(f.director,actor,leader),
                    "A throttled leader and a distant peer cannot start the correction deadline");
            b.stand(actor.position().add(16,0,0),0);
            h.assertTrue((boolean)ask.invoke(f.director,actor,leader) && asideCount(a)==1 && asideCount(b)==1,
                    "The peer on the boundary can be the only warned member");
            last.setLong(readers.get(a),before);
            last.setLong(readers.get(b),before);
            b.stand(actor.position().add(15,0,0),0);
            h.assertTrue((boolean)ask.invoke(f.director,actor,leader) && asideCount(a)==2 && asideCount(b)==2,
                    "Both nearby members should receive the same request");
            a.stand(actor.position().add(16.01,0,0),0);
            last.setLong(leader,before);
            h.assertFalse((boolean)ask.invoke(f.director,actor,leader) || asideCount(a)!=2,
                    "A nearby peer on cooldown must not redirect the prompt to the distant leader");
        });
    }

    private static long asideCount(CampLessonProbe p) throws ReflectiveOperationException {
        var hints=(List<?>)field(CampLessonProbe.class,"hints").get(p);
        return hints.stream().filter(packet -> packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket m
                && m.overlay() && DialogueChannelChecks.contains(m.content(),"message.jobless_reincarnation.journey.step_aside")).count();
    }

    @GameTest(template = "empty", batch = "journeyNightPair", timeoutTicks = 3000)
    public static void earlySleeperWalksTowardVillageWhilePeerFinishesSpear(GameTestHelper h) {
        new NightPair(h, NightCase.WALK).begin();
    }

    @GameTest(template = "empty", batch = "journeyNightReverse", timeoutTicks = 2400)
    public static void peerConfirmsFirstAndBothReceiveTheSameNightCue(GameTestHelper h) {
        new NightPair(h, NightCase.REVERSE).begin();
    }

    @GameTest(template = "empty", batch = "journeyNightDisconnect", timeoutTicks = 2400)
    public static void disconnectDuringNightWaitReleasesOnlyTheConfirmedTraveller(GameTestHelper h) {
        new NightPair(h, NightCase.DISCONNECT).begin();
    }

    @GameTest(template = "empty", batch = "journeyNightFadeDisconnect", timeoutTicks = 2400)
    public static void disconnectDuringSharedNightFadeDoesNotReplayEitherCue(GameTestHelper h) {
        new NightPair(h, NightCase.DISCONNECT_WHILE_HOLDING).begin();
    }

    @GameTest(template = "empty", batch = "journeyNightFrozen", timeoutTicks = 2400)
    public static void sharedNightStillNarratesOnceWhenDaylightIsOff(GameTestHelper h) {
        new NightPair(h, NightCase.FROZEN).begin();
    }

    private enum NightCase { WALK, REVERSE, DISCONNECT, DISCONNECT_WHILE_HOLDING, FROZEN }

    /** Reuse the solo test's real tick observer, registered players, director fixture and teardown.
     * Start at the meal completion callback. NightFlow separately covers the real 600-tick recipe. */
    private static final class NightPair implements GameTestListener {
        private static final String WAIT = "hint.jobless_reincarnation.journey.wait_rest";
        private final GameTestHelper h;
        private final NightCase scenario;
        private final NightFlow night;
        private final RoadClock pad;
        private final ServerLevel w;
        private final List<Vec3> path = new ArrayList<>();
        private Path peerProgress;
        private Mob guide;
        private Vec3 original;
        private int foot;
        private long first = -1, away = -1, second = -1, disconnectAt = -1;
        private long packetTick = -1, earlyAtPost, lateAtPost;
        private final java.util.function.Consumer<ServerTickEvent.Post> packetsAfter = this::afterPackets;
        private boolean watchingPackets;
        private byte[] lateBeforeDisconnect;

        NightPair(GameTestHelper h, NightCase scenario) {
            this.h = h;
            this.scenario = scenario;
            night = new NightFlow(h);
            pad = night.pad;
            w = pad.w;
        }

        void begin() {
            h.assertTrue(w.players().isEmpty() && w.getServer().getPlayerList().getPlayers().isEmpty(),
                    "Isolated two-player clock only");
            h.testInfo.addListener(this);
            if (scenario == NightCase.WALK) {
                var road = dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.plan(pad.atlas);
                h.assertFalse(road.path().isEmpty(), "Need the village entrance bearing");
                var camp = pad.centre.getBottomCenter();
                var direction = road.path().get(road.villageIndex()).getBottomCenter()
                        .subtract(camp).multiply(1, 0, 1).normalize();
                var destination = camp.add(direction.scale(22));
                // Walk around the standing reader, fire and occupied seats before taking the bearing.
                double side = Math.copySign(4, direction.x);
                path.add(camp.add(side, 0, 2));
                if (Math.abs(direction.x * 22) < 4)
                    path.add(camp.add(side, 0, Math.copySign(7, direction.z)));
                path.add(destination);
            }
            var source = w.getChunkSource();
            source.getChunk(pad.chunk.x, pad.chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, pad.chunk, 5, pad.ticket, false);
            pad.held = true;
            h.onEachTick(this::observe);
        }

        private void prepare() throws Exception {
            h.assertTrue(h.getTick() < 2100, "The night pad never became ready");
            var at = pad.centre;
            var to = path.isEmpty() ? at : BlockPos.containing(path.getLast());
            var min = new BlockPos(Math.min(at.getX()-6, to.getX()-2), at.getY()-1, Math.min(at.getZ()-6, to.getZ()-2));
            var max = new BlockPos(Math.max(at.getX()+6, to.getX()+2), at.getY()-1, Math.max(at.getZ()+6, to.getZ()+2));
            for (var corner : List.of(min, max, new BlockPos(min.getX(), min.getY(), max.getZ()),
                    new BlockPos(max.getX(), max.getY(), min.getZ()))) {
                if (!w.isPositionEntityTicking(corner) || !w.areEntitiesLoaded(new ChunkPos(corner).toLong())) return;
            }
            if (!w.isPositionEntityTicking(at) || !w.areEntitiesLoaded(pad.chunk.toLong())) return;
            w.getChunkSource().addRegionTicket(PAD, pad.chunk, 5, pad.ticket, false);
            for (var pos : BlockPos.betweenClosed(min, max)) {
                h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "Only build the temporary walk on empty cells");
                pad.floor.add(pos.immutable());
                w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            pad.owner = new Visitor(w, at.south(2).east());
            pad.peer = new Visitor(w, at.south(3));
            var a = pad.owner.p;
            var b = pad.peer.p;
            pad.lease = MigurdVisitAdmission.open(w, pad.atlas, a, b, MigurdProgress.Step.TRAVEL);
            var f = pad.fixture = new Fixture(h, at, 3, pad.owner, pad.peer);
            pad.progress = admit(a);
            peerProgress = admit(b);
            f.seed(a, Step.CAMP);
            f.seed(b, Step.CAMP);
            var stove = f.route.hearth();
            var lit = dev.joblessreincarnation.worldgen.demon.block.DemonBlocks.get("camp_stone_hearth")
                    .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true);
            h.assertTrue(w.getBlockState(stove).is(Blocks.AIR) && w.setBlock(stove, lit, 3), "Isolated lit fire");
            night.stove = stove;
            night.hearth = (dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity)w.getBlockEntity(stove);
            h.assertTrue(night.hearth != null, "Require the original hearth");
            f.bind(true);
            pad.initialTime = w.getGameTime();
        }

        private Path admit(CampLessonProbe p) throws Exception {
            var file = w.getServer().getWorldPath(LevelResource.ROOT).resolve("data/jobless_journey")
                    .resolve(p.getUUID() + ".dat");
            h.assertTrue(!Files.isSymbolicLink(file.getParent()) && Files.notExists(file, LinkOption.NOFOLLOW_LINKS),
                    "Never touch an existing journey");
            var fire = FirstFireProgress.read(p);
            for (var step : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                    FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                    FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED, FirstFireProgress.Step.VILLAGE))
                fire = fire.advance(p, step);
            var visit = MigurdProgress.read(p).introduce(p, MigurdProgress.Introduction.GUARANTOR);
            for (var step : List.of(MigurdProgress.Step.OVERNIGHT, MigurdProgress.Step.FAREWELL, MigurdProgress.Step.TRAVEL))
                visit = visit.advance(p, step);
            return file;
        }

        private void together(Fixture f, CampLessonProbe a, CampLessonProbe b) throws Exception {
            var readers = (Map<?,?>)f.get("reading");
            var members = (java.util.Collection<?>)f.get("members");
            h.assertTrue(f.trips.get(w) == f.director && members.size() == 2
                    && members.contains(readers.get(a)) && members.contains(readers.get(b))
                    && w.players().size() == 2 && w.players().containsAll(List.of(a,b))
                    && a.notices("message.jobless_reincarnation.migurd.party.left") == 0
                    && b.notices("message.jobless_reincarnation.migurd.party.left") == 0,
                    "Both original readers must stay in the same team");
        }

        private void firstRest(Fixture f, CampLessonProbe a, CampLessonProbe b, long now) throws Exception {
            h.assertTrue(w.getServer().getPlayerList().getPlayers().size() == 2, "No unrelated players");
            guide = f.pair().guide();
            f.join();
            together(f, a, b);
            h.assertTrue(night.stove.equals(f.get("stove")) && NpcDialogues.validSpeaker(a, guide)
                    && NpcDialogues.validSpeaker(b, guide), "Both can reach the same guide at the fire");
            night.originalDay = w.getDayTime();
            var rules = w.getGameRules();
            night.originalRule = rules.getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
            night.restore = true;
            rules.getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(cycle(), w.getServer());
            night.dawn = night.originalDay - Math.floorMod(night.originalDay, 24_000L);
            w.setDayTime(night.dawn + 13_500);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.bus.api.EventPriority.LOWEST, ServerTickEvent.Post.class, night.after);
            night.watching = true;
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.bus.api.EventPriority.LOWEST, ServerTickEvent.Post.class, packetsAfter);
            watchingPackets = true;
            IslandJourney.served(w, night.stove);
            f.checkStep(a, Step.MEAL);
            f.checkStep(b, Step.MEAL);
            var early = early();
            var late = late();
            original = early.position();
            first = night.last = now;
            acceptSpear(f, early, spearPage(f, early));
            f.checkStep(late, Step.MEAL);
            h.assertTrue(night.narrations(early) == 0 && night.narrations(late) == 0,
                    "The first personal choice only begins waiting; neither player gets a fade yet");
        }

        private CampLessonProbe early() { return scenario == NightCase.REVERSE ? pad.peer.p : pad.owner.p; }
        private CampLessonProbe late() { return scenario == NightCase.REVERSE ? pad.owner.p : pad.peer.p; }
        private boolean cycle() { return scenario != NightCase.FROZEN; }

        private void afterPackets(ServerTickEvent.Post event) {
            if (night.closed || first < 0 || event.getServer() != w.getServer()) return;
            packetTick = w.getGameTime();
            earlyAtPost = night.narrations(early());
            lateAtPost = night.narrations(late());
        }

        private NpcDialoguePayload spearPage(Fixture f, CampLessonProbe p) throws Exception {
            f.contact(p, guide);
            f.choose(p, LINE + "camp.choice.eat_up");
            f.checkStep(p, Step.SPEAR);
            f.contact(p, guide);
            var story = f.choice(p, LINE + "camp.choice.rest_for_pass");
            h.assertTrue(DialogueChannelChecks.hasPage(story, LINE + "camp.ruijerd_spear_1")
                    && DialogueChannelChecks.hasPage(story, LINE + "camp.ruijerd_spear_2"), "Hear both spear pages");
            f.choose(p, LINE + "camp.choice.rest_for_pass");
            var page = f.choice(p, NEXT);
            h.assertTrue(DialogueChannelChecks.hasPage(page, LINE + "camp.ruijerd_dawn")
                    && night.narrations(p) == 0, "Finish the story before the overnight notice");
            return page;
        }

        private void acceptSpear(Fixture f, CampLessonProbe p, NpcDialoguePayload page) throws Exception {
            p.answer(page, 0);
            p.answer(page, 0); // Replayed client choice must not confirm or send again.
            f.checkStep(p, Step.CLIMB);
            h.assertFalse(NpcDialogues.reading(p), "Complete the personal overnight dialogue");
        }

        private boolean waitMarker(CampLessonProbe p) {
            var packets = p.received(dev.joblessreincarnation.network.RoaWaypointPayload.class);
            if (packets.isEmpty()) return false;
            var mark = packets.getLast();
            return !mark.clear() && mark.target().equals(pad.fixture.route.camp())
                    && DialogueChannelChecks.contains(mark.label(), WAIT);
        }

        private long waitTips(CampLessonProbe p) throws ReflectiveOperationException {
            var hints = (List<?>)field(CampLessonProbe.class, "hints").get(p);
            return hints.stream().filter(v -> v instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket m
                    && m.overlay() && DialogueChannelChecks.contains(m.content(), WAIT)).count();
        }

        private void walk(CampLessonProbe p) {
            var delta = path.get(foot).subtract(p.position()).multiply(1,0,1);
            if (delta.length() > .20) delta = delta.normalize().scale(.20);
            var box = p.getBoundingBox().expandTowards(delta);
            h.assertTrue(w.noCollision(p, box) && w.getEntities(p, box,
                    e -> e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive()).isEmpty(),
                    "Walk must not cross a wall or either companion");
            var before = p.position();
            p.move(net.minecraft.world.entity.MoverType.PLAYER, delta.add(0, -.08, 0));
            p.connection.resetPosition();
            h.assertTrue(p.onGround() && before.add(delta).distanceToSqr(p.position()) < 1.0e-6,
                    "Only supported, collision-checked player steps");
            if (path.get(foot).distanceToSqr(p.position()) < 1.0e-6) foot++;
        }

        private void observe() {
            if (night.closed) return;
            try {
                if (pad.fixture == null) {
                    prepare();
                    return;
                }
                var f = pad.fixture;
                var a = pad.owner.p;
                var b = pad.peer.p;
                long now = w.getGameTime();
                h.assertTrue(now - pad.initialTime < 500, "Night pair stalled");
                if (first < 0) {
                    if (f.pair() != null && Boolean.TRUE.equals(f.get("atStop"))) firstRest(f, a, b, now);
                    return;
                }
                h.assertTrue(now == night.last + 1 && night.postTick == night.last && packetTick == night.last,
                        "Observe every real Post, including the choice tick");
                night.last = now;
                h.assertTrue(w.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT) == cycle(),
                        "Preserve the exact daylight rule under test");
                var early = early();
                var late = late();
                if (disconnectAt >= 0) {
                    afterDisconnect(f, early, late, now);
                    return;
                }
                together(f, a, b);
                if (second < 0 || now - second <= 10) {
                    // At age 10 this callback still reads Post 9.
                    long nightStart = night.dawn + 13_500;
                    h.assertTrue((cycle() ? night.postDay >= nightStart && night.postDay < night.dawn + 24_000
                                          : night.postDay == nightStart)
                            && !night.climbMarker(a) && !night.climbMarker(b)
                            && "NIGHT".equals(String.valueOf(f.get("movingTo"))),
                            "No early route or jump before both confirmations and the full fade");
                }
                if (second < 0) {
                    h.assertTrue(earlyAtPost == 0 && lateAtPost == 0
                            && night.narrations(early) == 0 && night.narrations(late) == 0 && !waitMarker(late),
                            "No sleep cue to either seat while waiting for the last answer");
                    long age = now - first;
                    if (age < 12) return;
                    h.assertTrue(waitMarker(early), "Only the early sleeper needs the live wait_rest marker");
                    if (age == 12) {
                        h.assertTrue(original.distanceToSqr(early.position()) < 1.0e-6
                                && NpcDialogues.validSpeaker(early, guide),
                                "Still in place, within reach of the original guide");
                        long tips = waitTips(early);
                        h.assertTrue(IslandJourney.interact(early, guide) && waitTips(early) == tips + 1
                                && waitTips(late) == 0 && !NpcDialogues.reading(early)
                                && night.narrations(early) == 0 && night.narrations(late) == 0,
                                "Repeat the private wait hint without a fade or reopened story");
                        return;
                    }
                    if (scenario == NightCase.WALK) {
                        if (foot < path.size()) {
                            walk(early);
                            if (foot == path.size()) away = now;
                            return;
                        }
                        double distance = early.position().distanceTo(f.route.camp().getBottomCenter());
                        h.assertTrue(Math.abs(distance - 22) < .002 && f.pair().owns(guide)
                                && NpcDialogues.validSpeaker(late, guide), "Early traveller 22 blocks out, late one at fire");
                        if (now - away < 12) return;
                    } else if (age < 32) return;

                    f.checkStep(early, Step.CLIMB);
                    f.checkStep(late, Step.MEAL);
                    var lastPage = spearPage(f, late);
                    if (scenario == NightCase.DISCONNECT) {
                        f.checkStep(late, Step.SPEAR);
                        disconnect(late, now);
                    } else {
                        long day = w.getDayTime();
                        second = now;
                        acceptSpear(f, late, lastPage);
                        h.assertTrue(w.getDayTime() == day && !waitMarker(a) && !waitMarker(b),
                                "Clear the wait route on the last answer without jumping yet");
                    }
                    return;
                }
                long age = now - second;
                h.assertTrue(packetTick >= second && earlyAtPost == 1 && lateAtPost == 1
                        && night.narrations(early) == 1 && night.narrations(late) == 1,
                        "The Post of the last answer must contain one cue per seat, with no repeated delivery");
                if (scenario == NightCase.DISCONNECT_WHILE_HOLDING && age == 3) {
                    h.assertTrue(((JourneyClock.Rest)f.get("overnight")).holding(), "Abort inside the shared fade");
                    f.checkStep(late, Step.CLIMB);
                    disconnect(late, now);
                    return;
                }
                if (age <= 10) return;
                long expectedDay = cycle() ? night.dawn + 24_000 + (age - 11) : night.dawn + 13_500;
                h.assertTrue(night.postDay == expectedDay && "PASS".equals(String.valueOf(f.get("movingTo"))),
                        "One morning on the tenth Post, or no clock change with the rule off");
                if (age < 31) return;
                h.assertTrue(night.climbMarker(a) && night.climbMarker(b) && !waitMarker(a) && !waitMarker(b),
                        "Both receive the pass route after the wait");
                f.checkStep(a, Step.CLIMB);
                f.checkStep(b, Step.CLIMB);
                succeed();
            } catch (Exception | AssertionError error) {
                throw new IllegalStateException("Night pair " + scenario + " at " + w.getGameTime()
                        + ", first " + first + ", away " + away + ", second " + second
                        + ", disconnected " + disconnectAt + ": " + error.getMessage(), error);
            }
        }

        private void disconnect(CampLessonProbe late, long now) throws Exception {
            lateBeforeDisconnect = Files.readAllBytes(peerProgress);
            disconnectAt = now;
            long day = w.getDayTime();
            pad.peer.close();
            h.assertTrue(late.isRemoved() && w.getEntity(late.getUUID()) == null
                    && w.getServer().getPlayerList().getPlayer(late.getUUID()) == null
                    && !NpcDialogues.reading(late) && w.getDayTime() == day,
                    "Actually disconnect the second reader without setting morning");
        }

        private void afterDisconnect(Fixture f, CampLessonProbe early, CampLessonProbe late, long now)
                throws Exception {
            var members = (java.util.Collection<?>)f.get("members");
            var readers = (Map<?,?>)f.get("reading");
            h.assertTrue(w.players().equals(List.of(early)) && members.size() == 1
                    && members.contains(readers.get(early)) && !readers.containsKey(late),
                    "Keep only the remaining live reader");
            int lateCues = second < 0 ? 0 : 1;
            h.assertTrue(packetTick >= disconnectAt && earlyAtPost == 1 && lateAtPost == lateCues
                    && night.narrations(early) == 1 && night.narrations(late) == lateCues,
                    "Cancellation flushes an unsent cue without replaying a cue already sent at quorum");
            h.assertTrue(night.postDay == night.dawn + 13_500 + (night.postTick - first),
                    "Cancellation must never jump the clock");
            h.assertTrue(java.util.Arrays.equals(lateBeforeDisconnect, Files.readAllBytes(peerProgress)),
                    "Cancelling the shared rest preserves the disconnected reader's exact personal checkpoint");
            f.checkStep(early, Step.CLIMB);
            if (now - disconnectAt < 25) return;
            h.assertTrue(night.climbMarker(early) && !waitMarker(early)
                    && "PASS".equals(String.valueOf(f.get("movingTo"))) && f.pair().owns(guide),
                    "The confirmed reader continues with the original guide");
            succeed();
        }

        private void succeed() throws Exception {
            pad.lease.verify();
            release();
            h.succeed();
        }

        private void release() {
            if (night.closed) return;
            try {
                if (watchingPackets) net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(packetsAfter);
            } finally {
                releaseNight();
            }
        }

        private void releaseNight() {
            try {
                night.release();
            } finally {
                if (peerProgress != null) {
                    try { Files.deleteIfExists(peerProgress); }
                    catch (java.io.IOException ex) { throw new IllegalStateException("Second night receipt", ex); }
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { release(); }
    }

    @GameTest(template = "empty", batch = "journeyPassFar", timeoutTicks = 2400)
    public static void loneDistantLeaderGetsThePassWarningBeforeTheSameGuideRecovers(GameTestHelper h) {
        run(h, 4, true, f -> {
            var a = f.a.p;
            var b = f.b.p;
            var pass = f.route.pass();
            var cover = f.route.cover();
            var far = pass.east(17); // Still inside the 26-block approach to P4.
            f.seed(a, Step.CLIMB);
            a.stand(pass.north(5).getBottomCenter(), 0);
            f.open(false);
            var pair = f.pair();
            var guide = pair.guide();
            var id = guide.getUUID();
            var viewers = List.<ServerPlayer>of(a);
            var pig = java.util.Objects.requireNonNull(net.minecraft.world.entity.EntityType.PIG.create(f.w));
            var obstacle = cover.west(2).getBottomCenter();
            var notice = "message.jobless_reincarnation.migurd.npc_unstuck_tp";
            h.assertTrue(f.w.isPositionEntityTicking(far) && f.w.getBlockState(far.below()).is(Blocks.AIR),
                    "Use only the vacant, ticking east pad");
            try {
                f.w.setBlock(far.below(), Blocks.STONE.defaultBlockState(), 2);
                a.stand(far.getBottomCenter(), 0);
                walkCaseSegment(f, guide, cover.west(3));
                var from = guide.position();
                pig.moveTo(obstacle);
                h.assertTrue(f.w.addFreshEntity(pig) && JourneyParty.safe(f.w, guide, cover)
                        && ((java.util.Collection<?>) f.get("members")).size() == 1
                        && a.distanceToSqr(guide) > 256 && a.position().distanceToSqr(cover.getBottomCenter()) > 256
                        && b.distanceToSqr(guide) < 256, "Only a non-member is near the obstruction");
                long t = f.w.getGameTime();
                journeyAt(f, t + 10);
                h.assertTrue(pair.tickAt(viewers, t + 140) && guide.position().equals(from)
                        && asideCount(a) == 0 && a.notices(notice) == 0, "No early shortcut or warning");
                long warned = t + 180;
                journeyAt(f, warned); // Real position() must send the tip and arm the deadline itself.
                h.assertTrue(pair.blockedByOccupant(warned) == guide && asideCount(a) == 1 && asideCount(b) == 0
                        && !f.siteWarning(a) && (long) f.get("noticeAfter") == warned + 200,
                        "The distant leader, not the nearby visitor, must receive step_aside");
                h.assertTrue(pair.tickAt(viewers, warned + 199) && guide.position().equals(from)
                        && pair.blockedByOccupant(warned + 199) == guide && a.notices(notice) == 0
                        && JourneyParty.safe(f.w, guide, cover), "Hold through +199 with an empty, safe destination");
                h.assertTrue(pair.tickAt(viewers, warned + 200) && f.pair() == pair && pair.guide() == guide
                        && f.w.getEntity(id) == guide && guide.position().equals(cover.getBottomCenter())
                        && pig.isAlive() && pig.position().equals(obstacle) && a.notices(notice) == 1 && b.notices(notice) == 0,
                        "At +200 recover the same guide without moving the animal");
                var system = (List<?>) field(CampLessonProbe.class, "system").get(a);
                h.assertTrue(system.stream().anyMatch(packet ->
                        packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket m && !m.overlay()
                        && m.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr
                        && notice.equals(tr.getKey()) && tr.getArgs().length == 4
                        && Integer.valueOf(cover.getX()).equals(tr.getArgs()[1])
                        && Integer.valueOf(cover.getY()).equals(tr.getArgs()[2])
                        && Integer.valueOf(cover.getZ()).equals(tr.getArgs()[3])), "Report actual cover XYZ " + cover);
            } finally {
                pig.discard();
                f.w.setBlock(far.below(), Blocks.AIR.defaultBlockState(), 2);
            }
        });
    }
}
