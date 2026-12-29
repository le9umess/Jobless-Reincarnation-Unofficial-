package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DialogueSpeakerGameTests {
    private DialogueSpeakerGameTests() {}
    private static final String ID = JoblessReincarnation.MOD_ID;
    private static final String VILLAGE = "dialogue." + ID + ".migurd.";
    private static final Component ROWIN = named("rowin_migurdia");
    private static final Component ROKUS = named("rokus_migurdia");
    private static final Component ROKARI = named("rokari_migurdia");
    private static final Component GIRL = named("migurd_villager_girl");
    private static final Component MAN = named("ruijerd_superdia");
    private static final Component ERIS = named("eris_boreas");

    private static Component named(String entity) {
        return Component.translatable("entity." + ID + "." + entity);
    }

    private static NpcDialoguePayload speech(LivingEntity at, Component name, String key) {
        return new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK,UUID.randomUUID(),1,Level.OVERWORLD.location(),
                at.getId(),at.getUUID(),name,List.of(Component.translatable(VILLAGE+key)),List.of());
    }

    private static void check(GameTestHelper h, @Nullable LivingEntity anchor, NpcDialoguePayload line,
                              @Nullable DialogueSpeaker expected, boolean portrait) {
        var speaker=DialogueSpeaker.resolve(anchor,line);
        h.assertTrue(speaker==expected && (speaker!=null && speaker.matches(anchor))==portrait,
                "Wrong village speaker or portrait: "+line.pages().size()+" pages, revision "+line.revision());
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void migurdSharedAnchorChangesVoiceWithoutChangingReachIdentity(GameTestHelper h) {
        var post=ModContent.ROWIN_MIGURDIA.get().create(h.getLevel());
        var chief=ModContent.ROKUS_MIGURDIA.get().create(h.getLevel());
        var mother=ModContent.ROKARI_MIGURDIA.get().create(h.getLevel());
        h.assertTrue(post!=null && chief!=null && mother!=null,"Missing physical actors");
        post.setCustomName(ROWIN.copy());
        var halt=speech(post,ROWIN,"gate.rowin_halt");
        var defend=new NpcDialoguePayload(halt.mode(),halt.sessionId(),2,halt.dimension(),halt.npcId(),
                halt.npcUuid(),MAN,List.of(Component.translatable(VILLAGE+"gate.ruijerd_defend")),List.of());
        var turn=new DialogueTurn(halt);
        check(h,post,turn.message(),DialogueSpeaker.ROWIN,true);
        h.assertTrue(turn.advance(defend),"The speaker changed, the anchor did not");
        check(h,post,turn.message(),DialogueSpeaker.RUIJERD,false);
        check(h,chief,speech(chief,ROKUS,"gate.rokus_ask"),DialogueSpeaker.ROKUS,true);
        check(h,chief,speech(chief,ROWIN,"gate.branch_a.rowin_shock"),DialogueSpeaker.ROWIN,false);
        check(h,mother,speech(mother,ROKARI,"farewell.kin.rokari_greet"),DialogueSpeaker.ROKARI,true);
        check(h,post,speech(post,ROKARI,"farewell.vouch.rokari_greet"),DialogueSpeaker.ROKARI,false);
        check(h,post,speech(post,ROKUS,"gate.rowin_halt"),DialogueSpeaker.COMMON,false);
        check(h,post,speech(post,ROWIN,"gate.choice.show_amulet"),DialogueSpeaker.COMMON,false);
        var mixed = new NpcDialoguePayload(halt.mode(), halt.sessionId(), 3, halt.dimension(), halt.npcId(),
                halt.npcUuid(), ROWIN, List.of(halt.pages().getFirst(),
                Component.translatable(VILLAGE + "gate.rokus_ask")), List.of());
        check(h,post,mixed,DialogueSpeaker.COMMON,false);
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void migurdReplyAndEmptyRevisitNeverBorrowTheGatekeeper(GameTestHelper h) {
        var post=ModContent.ROWIN_MIGURDIA.get().create(h.getLevel());
        h.assertTrue(post!=null,"Missing gate actor");
        var menu=new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK,UUID.randomUUID(),1,Level.OVERWORLD.location(),
                post.getId(),post.getUUID(),ROWIN,List.of(Component.empty()),
                List.of(Component.translatable(VILLAGE+"revisit.choice.about_teacher"),
                        Component.translatable(VILLAGE+"revisit.choice.not_now")));
        check(h,post,menu,DialogueSpeaker.ROWIN,true);
        for (String reply:List.of("revisit.reply_amulet","revisit.reply_name")) {
            check(h,post,speech(post,Component.literal("Visitor"),reply),DialogueSpeaker.COMMON,false);
            check(h,post,speech(post,Component.literal("Ruijerd"),reply),DialogueSpeaker.COMMON,false);
            check(h,post,speech(post,ROWIN,reply),DialogueSpeaker.COMMON,false);
        }
        check(h,null,speech(post,ROWIN,"farewell.blade_reclaim_prompt"),DialogueSpeaker.ROWIN,false);
        check(h,post,speech(post,Component.empty(),"party.busy_prompt"),DialogueSpeaker.COMMON,false);
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void migurdOnlyAMatchingTravellerCanSupplyTheModel(GameTestHelper h) {
        var guard=ModContent.RUIJERD.get().create(h.getLevel());
        var girl=ModContent.ROA_ERIS.get().create(h.getLevel());
        h.assertTrue(guard!=null && girl!=null && !girl.olderEris(),"Missing guide or child proxy");
        var past=new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK,UUID.randomUUID(),1,Level.OVERWORLD.location(),
                guard.getId(),guard.getUUID(),MAN,List.of(Component.translatable(VILLAGE+"hearth.ruijerd_past_1"),
                Component.translatable(VILLAGE+"hearth.ruijerd_past_2"),
                Component.translatable(VILLAGE+"hearth.ruijerd_past_3")),List.of());
        check(h,guard,past,DialogueSpeaker.RUIJERD,true);
        check(h,null,past,DialogueSpeaker.RUIJERD,false);
        check(h,guard,speech(guard,ERIS,"hearth.eris_nod"),DialogueSpeaker.ERIS_12,false);
        check(h,girl,speech(girl,ERIS,"hearth.eris_nod"),DialogueSpeaker.ERIS_12,false);
        check(h,guard,speech(guard,ROKUS,"hearth.rokus_plan"),DialogueSpeaker.ROKUS,false);
        check(h,guard,speech(guard,MAN,"hearth.rokus_plan"),DialogueSpeaker.COMMON,false);
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void aRelayedTurnUsesTheOnlyNearbySpeakerWithoutMovingTheAnchor(GameTestHelper h) {
        var level = h.getLevel();
        var at = new net.minecraft.world.level.ChunkPos(h.absolutePos(new net.minecraft.core.BlockPos(2,2,2)))
                .getMiddleBlockPosition(level.getMaxBuildHeight()-24);
        var post = ModContent.ROWIN_MIGURDIA.get().create(level);
        var chief = ModContent.ROKUS_MIGURDIA.get().create(level);
        var other = ModContent.ROKUS_MIGURDIA.get().create(level);
        var mother = ModContent.ROKARI_MIGURDIA.get().create(level);
        h.assertTrue(post != null && chief != null && other != null && mother != null, "Village cast");
        try {
            post.moveTo(at.getBottomCenter());
            chief.moveTo(at.west(2).getBottomCenter());
            other.moveTo(at.north(2).getBottomCenter());
            mother.moveTo(at.east(2).getBottomCenter());
            post.setCustomName(ROKUS.copy());
            h.assertTrue(level.addFreshEntity(post), "Host anchor");
            var turn = speech(post, ROKUS, "gate.rokus_ask");
            var voice = DialogueSpeaker.resolve(post, turn);
            h.assertTrue(voice == DialogueSpeaker.ROKUS && voice.portraitActor(post) == null,
                    "An actor's display name cannot substitute for the missing chief");
            h.assertTrue(level.addFreshEntity(chief) && level.addFreshEntity(mother), "Local cast");
            h.assertTrue(voice.portraitActor(post) == chief && turn.npcId() == post.getId()
                    && turn.npcUuid().equals(post.getUUID()), "Show the chief, keep the live post for replies");
            var farewell = speech(post, ROKARI, "farewell.kin.rokari_bye");
            h.assertTrue(DialogueSpeaker.resolve(post, farewell).portraitActor(post) == mother,
                    "The mother speaks through the gatekeeper's farewell turn");
            var reply = speech(post, Component.literal("Rokari"), "revisit.reply_name");
            h.assertTrue(DialogueSpeaker.resolve(post, reply).portraitActor(post) == null,
                    "No family portrait on the player's first-person reply");
            h.assertTrue(level.addFreshEntity(other) && voice.portraitActor(post) == null,
                    "Two local chiefs are ambiguous");
            other.discard();
            chief.discard();
            h.assertTrue(voice.portraitActor(post) == null, "Never retain a removed speaker");
        } finally {
            post.discard();
            chief.discard();
            other.discard();
            mother.discard();
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void portraitFramingUsesWorldHeightsAfterOneRendererScale(GameTestHelper h) {
        for (var speaker : List.of(DialogueSpeaker.ROWIN, DialogueSpeaker.ROKUS, DialogueSpeaker.ROKARI,
                DialogueSpeaker.MIGURD_GIRL, DialogueSpeaker.SNAKE, DialogueSpeaker.BOAR)) {
            // R2 face cube: Y24..31. R3 eye centres already include the authored stance and body scale.
            double face = switch (speaker) {
                case SNAKE -> 1.895195;
                case BOAR -> 1.861741;
                default -> 27.5 * .79 / 16;
            };
            double y = 11.5 + (speaker.medallionFaceMid() - face) * speaker.medallionScale();
            double aboveBottom = (face - speaker.talkFeetOffset()) * speaker.talkScale();
            h.assertTrue(y >= 8 && y <= 15 && aboveBottom >= 80 && aboveBottom <= 105,
                    "Face outside the medallion or conversation frame for " + speaker);
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void theGateKeepsBothFacesDistinctForFirstAndRepeatLines(GameTestHelper h) {
        var snake = ModContent.RIKARISU_GUARD_SNAKE.get().create(h.getLevel());
        var boar = ModContent.RIKARISU_GUARD_BOAR.get().create(h.getLevel());
        h.assertTrue(snake != null && boar != null, "Missing gate actors");
        for (var actor : List.of(snake, boar)) {
            var role = actor == snake ? DialogueSpeaker.SNAKE : DialogueSpeaker.BOAR;
            var other = actor == snake ? boar : snake;
            var id = actor == snake ? "snake" : "boar";
            for (String suffix : List.of(actor == snake ? "snake_halt" : "boar_warn", id + "_repeat")) {
                var payload = new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, UUID.randomUUID(), 1,
                        Level.OVERWORLD.location(), actor.getId(), actor.getUUID(), named("rikarisu_guard_" + id),
                        List.of(Component.translatable("dialogue." + ID + ".rikarisu.gate." + suffix)), List.of());
                check(h, actor, payload, role, true);
                check(h, other, payload, DialogueSpeaker.COMMON, false);
                check(h, null, payload, DialogueSpeaker.COMMON, false);
                h.assertTrue(role.portraitActor(actor) == actor && role.portraitActor(other) == null,
                        "Never relay between the guards");
            }
        }
        h.succeed();
    }

    @GameTest(template="empty",batch="migurdSpeakers")
    public static void migurdNarrationAndOldDialogueStayDistinct(GameTestHelper h) {
        var host=ModContent.PHILIP_BOREAS.get().create(h.getLevel());
        var guard=ModContent.RUIJERD.get().create(h.getLevel());
        var girl=ModContent.ROA_ERIS.get().create(h.getLevel());
        h.assertTrue(host!=null && girl!=null && guard!=null,"Missing actors");
        var silent=new NpcDialoguePayload(NpcDialoguePayload.Mode.NARRATION,UUID.randomUUID(),0,
                Level.OVERWORLD.location(),girl.getId(),girl.getUUID(),named("migurd_villager_girl"),
                List.of(Component.translatable("message."+ID+".migurd.girl_silent_nod")),List.of());
        check(h,girl,silent,DialogueSpeaker.COMMON,false);
        var child = ModContent.MIGURD_VILLAGER_GIRL.get().create(h.getLevel());
        h.assertTrue(child != null, "Missing village child");
        var nod = new NpcDialoguePayload(silent.mode(),UUID.randomUUID(),0,silent.dimension(),
                child.getId(),child.getUUID(),GIRL,silent.pages(),List.of());
        check(h,child,nod,DialogueSpeaker.MIGURD_GIRL,true);
        check(h,null,nod,DialogueSpeaker.COMMON,false);
        check(h,child,speech(child,ERIS,"hearth.eris_nod"),DialogueSpeaker.ERIS_12,false);
        var meal = new NpcDialoguePayload(silent.mode(), UUID.randomUUID(), 0, silent.dimension(), -1,
                new UUID(0,0), ROKUS, List.of(Component.translatable(VILLAGE+"meal.give")), List.of());
        check(h,null,meal,DialogueSpeaker.ROKUS,false);
        h.assertTrue(DialogueSpeaker.ROKUS.portraitActor(null) == null, "No unanchored model lookup");
        var anonymous=new NpcDialoguePayload(NpcDialoguePayload.Mode.NARRATION,UUID.randomUUID(),0,
                Level.OVERWORLD.location(),-1,new UUID(0,0),Component.empty(),
                List.of(Component.translatable("message."+ID+".migurd.sleep_narration")),List.of());
        check(h,null,anonymous,DialogueSpeaker.COMMON,false);
        var legacy=new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK,UUID.randomUUID(),1,Level.OVERWORLD.location(),
                host.getId(),host.getUUID(),host.getName(),List.of(Component.literal("Old estate"),
                        Component.translatable(VILLAGE+"gate.rowin_halt")),List.of());
        check(h,host,legacy,DialogueSpeaker.PHILIP,true);
        var camp=new NpcDialoguePayload(NpcDialoguePayload.Mode.NARRATION,UUID.randomUUID(),0,
                Level.OVERWORLD.location(),guard.getId(),guard.getUUID(),Component.translatable("speaker."+ID+".camp_ruijerd.stranger"),
                List.of(Component.literal("Fire")),List.of());
        check(h,guard,camp,DialogueSpeaker.RUIJERD,true);
        check(h,null,camp,DialogueSpeaker.RUIJERD,false);
        var close=new NpcDialoguePayload(NpcDialoguePayload.Mode.CLOSE,legacy.sessionId(),2,legacy.dimension(),
                host.getId(),host.getUUID(),host.getName(),List.of(),List.of());
        check(h,host,close,DialogueSpeaker.PHILIP,true);
        h.succeed();
    }
}
