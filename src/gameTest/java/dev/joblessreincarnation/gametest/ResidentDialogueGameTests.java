package dev.joblessreincarnation.gametest;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.WaterMagic;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.SylphietteFirstLesson;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.training.SchoolForm;
import dev.joblessreincarnation.training.SwordTrainingProgress;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ResidentDialogueGameTests {
    private static final String PAUL="dialogue.jobless_reincarnation.paul.";
    private static final String SYLPH="message.jobless_reincarnation.sylphiette.";
    private static final Vec3 NPC=new Vec3(5.5,2,4.5);

    private static final class Reader extends SwordLessonGameTests.Actor {
        final List<NpcDialoguePayload> notices=new ArrayList<>();
        final EmbeddedChannel channel;
        Reader(SwordLessonGameTests.Fixture f) {
            super(f.helper,new GameProfile(UUID.randomUUID(),"Reader"+UUID.randomUUID().toString().substring(0,8)));
            var output=connection;
            var link=new Connection(PacketFlow.SERVERBOUND);
            channel=new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection=new ServerGamePacketListenerImpl(server,link,this,CommonListenerCookie.createInitial(getGameProfile(),false)){
                @Override public void send(Packet<?> packet){captureTurn(packet);output.send(packet);}
                @Override public void send(Packet<?> packet,@Nullable PacketSendListener listener){captureTurn(packet);output.send(packet,listener);}
            };
            f.actors.add(this);connect();
        }
        private void captureTurn(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket c && c.payload() instanceof NpcDialoguePayload t
                    && t.mode()==NpcDialoguePayload.Mode.NARRATION) notices.add(t);
        }
        void use(Entity npc) {
            connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(npc,false,InteractionHand.MAIN_HAND));
        }
        NpcDialoguePayload turn(){return talks.getLast();}
        void answer(NpcDialoguePayload turn,int index){
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new NpcDialogueChoicePayload(turn.sessionId(),turn.revision(),index)));
        }
        @Override public void close(){try {super.close();}finally {channel.finishAndReleaseAll();}}
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void paulReadsCourseChoicesAndCommitsOnlyTheSelectedNotebook(GameTestHelper h){
        var f=new SwordLessonGameTests.Fixture(h);
        f.checked(()->{
            var p=new Reader(f);var other=new Reader(f);var paul=f.paul(NPC);
            p.sword();p.use(paul);
            var greeting=p.turn();
            h.assertTrue(greeting.pages().size()==2 && DialogueChannelChecks.hasPage(greeting,"message.jobless_reincarnation.sword_lesson.dialogue.start_2")
                    && greeting.choices().equals(List.of(choice("practice"),choice("progress"),choice("done"))),"Start has two pages and the three approved choices");
            other.answer(greeting,1);
            h.assertTrue(other.talks.isEmpty() && p.turn()==greeting,"Another connection cannot consume this turn");
            p.answer(greeting,0);
            h.assertTrue(DialogueChannelChecks.hasPage(p.turn(),PAUL+"practice.start"),"A real reply selects the first practice instruction");
            p.answer(greeting,1);
            h.assertValueEqual(p.talks.size(),2,"Stale revision cannot reopen progress");
            h.startSequence().thenExecuteAfter(21,()->f.checked(()->{
                p.setData(ModAttachments.SWORD_TRAINING,new SwordTrainingProgress(true,SwordTrainingProgress.GOAL,true));
                p.use(paul);var root=p.turn();p.answer(root,1);
                h.assertTrue(DialogueChannelChecks.hasPage(p.turn(),PAUL+"progress")
                        && DialogueChannelChecks.hasPage(p.turn(),"screen.jobless_reincarnation.journal.courses.yes"),"Progress contains the player's real recognition");
            })).thenExecuteAfter(21,()->f.checked(()->{
                p.use(paul);p.answer(p.turn(),0);
                h.assertTrue(p.turn().pages().size()==2 && DialogueChannelChecks.hasPage(p.turn(),PAUL+"practice.aura_start")
                        && DialogueChannelChecks.hasPage(p.turn(),PAUL+"practice.paper_hint"),"Recognized practice adds the paper hint");
            })).thenExecuteAfter(21,()->f.checked(()->{
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.PAPER,2));p.use(paul);var offer=p.turn();
                h.assertTrue(offer.choices().equals(List.of(SchoolForm.ARM_STRIKE.note().getDescription(),SchoolForm.FLOW_COUNTER.note().getDescription(),
                        SchoolForm.TEAR_POUCH.note().getDescription(),choice("notebook_later"))),"Notebook labels match their actual reward items");
                p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                p.answer(offer,2);
                h.assertFalse(p.getData(ModAttachments.SWORD_TRAINING).firstNoteCopied(),"Changing the paper before answering cancels delivery");
            })).thenExecuteAfter(21,()->f.checked(()->{
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.PAPER,1));p.use(paul);var offer=p.turn();
                other.answer(offer,0);p.answer(offer,2);p.answer(offer,0);
                h.assertTrue(p.getMainHandItem().is(SchoolForm.TEAR_POUCH.note()) && p.getData(ModAttachments.SWORD_TRAINING).firstNoteCopied()
                        && p.getInventory().countItem(SchoolForm.ARM_STRIKE.note())==0,"Exactly the selected book replaces the last sheet");
                h.assertValueEqual(DialogueChannelChecks.chatCount(p.messages,"message.jobless_reincarnation.school.copied"),1L,"One private delivery receipt");
                f.close();
            })).thenSucceed();
        });
    }

    private static Component choice(String key){return Component.translatable(PAUL+"choice."+key);}

    @GameTest(template="empty",timeoutTicks=560)
    public static void waterLessonStartsAtAnswerAndNarratesOnlyToItsStudent(GameTestHelper h){
        var f=new SwordLessonGameTests.Fixture(h);
        f.checked(()->{
            var p=new Reader(f);var other=new Reader(f);
            var sylph=f.admit(ModContent.SYLPHIETTE.get().create(h.getLevel()),NPC);sylph.setNoAi(true);
            p.getData(ModAttachments.KNOWLEDGE).learn(WaterMagic.SPELL);
            p.use(sylph);var declined=p.turn();
            h.assertTrue(p.talks.size()==1 && declined.pages().size()==1 && DialogueChannelChecks.hasPage(declined,SYLPH+"lesson.observe")
                    && declined.choices().size()==2 && !SylphietteFirstLesson.hasActiveSession(sylph),"Invitation is a single private turn with no demonstration timer");
            p.answer(declined,1);
            h.assertTrue(DialogueChannelChecks.hasPage(p.turn(),"dialogue.jobless_reincarnation.sylphiette.lesson.later"),"Declining responds and leaves the lesson available");
            h.startSequence().thenExecuteAfter(21,()->f.checked(()->{p.use(sylph);other.answer(p.turn(),0);}))
                    .thenExecuteAfter(205,()->f.checked(()->{
                        h.assertFalse(SylphietteFirstLesson.hasActiveSession(sylph),"Reading over 200 ticks does not consume the player's window");
                        var offer=p.turn();p.answer(offer,0);p.answer(offer,0);
                        h.assertTrue(SylphietteFirstLesson.observingPlayer(sylph)==p,"Only the affirmative reply starts observation");
                    })).thenExecuteAfter(198,()->f.checked(()->{
                        p.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
                        p.setData(ModAttachments.MANA,ManaData.full(100));
                        h.assertTrue(WaterMagic.cast(p),"A real paid water spell still fits at the end of the window");
                        h.assertTrue(p.notices.size()==1 && p.notices.getFirst().npcUuid().equals(sylph.getUUID())
                                && DialogueChannelChecks.hasPage(p.notices.getFirst(),SYLPH+"lesson.try"),"Her attempt is a private narration by the actual child");
                    })).thenExecuteAfter(73,()->f.checked(()->{
                        h.assertTrue(p.notices.size()==2 && p.notices.getLast().pages().equals(List.of(Component.translatable(SYLPH+"lesson.finish"),
                                Component.translatable(SYLPH+"lesson.finish_2"))) && other.notices.isEmpty(),"Both closing pages reach only the student");
                        h.assertTrue(StoryAdvancements.hasCompleted(p,StoryAdvancements.SYLPHIETTE_FIRST_LESSON)
                                && !StoryAdvancements.hasCompleted(other,StoryAdvancements.SYLPHIETTE_FIRST_LESSON),"Only the student earned the original advancement");
                        h.assertValueEqual(DialogueChannelChecks.chatCount(p.messages,SYLPH+"lesson.try")+DialogueChannelChecks.chatCount(p.messages,SYLPH+"lesson.finish"),0L,"No duplicate lesson chat");
                        f.close();
                    })).thenSucceed();
        });
    }
}
