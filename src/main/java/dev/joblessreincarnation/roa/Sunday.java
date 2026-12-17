package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

/** A paper exercise. This route never touches the shop inventory, block entities, or the player's purse. */
final class Sunday extends RoaEvent {
    Sunday(ServerPlayer owner, BlockPos city, RoaActor eris, RoaActor guide) {
        super(owner, city, eris, guide);
    }

    @Override void open(RoaActor speaker) {
        dialogue(speaker, List.of(say(speaker == eris ? "sunday.start.eris" : "sunday.start.ghislaine")),
                option("sunday.start.choice_go", () -> {
                    var other = speaker == eris ? guide : eris;
                    travelling(other, say(other == eris ? "sunday.start.eris" : "sunday.start.ghislaine"));
                    go(SceneSite.MARKET, this::market);
                }), option("sunday.start.choice_later", () -> end(false)));
    }

    private boolean knowsBorrowing() {
        return (RoaStudy.read(player).advancedCourses() & RoaLessons.ARITHMETIC) != 0;
    }

    private void market() {
        guide.swing(InteractionHand.MAIN_HAND);
        dialogue(guide, List.of(say("sunday.market.prompt")), option("event.next", this::calculation), leave());
    }

    private void calculation() {
        if (knowsBorrowing()) {
            dialogue(eris, List.of(say("sunday.market.eris_adv_catch")), option("event.next", this::books), leave());
            return;
        }
        dialogue(eris, List.of(say("sunday.market.eris_wrong")),
                option("sunday.market.choice_hint", this::correction),
                option("sunday.market.choice_test_change", () ->
                        dialogue(guide, List.of(say("sunday.market.ghislaine_hint")),
                                option("sunday.market.choice_hint", this::correction), leave())), leave());
    }

    private void correction() {
        dialogue(eris, List.of(say("sunday.market.eris_retry")),
                option("event.next", this::books), leave());
    }

    private void books() {
        travelling(guide, say("sunday.market.ghislaine_praise"));
        go(SceneSite.BOOKSHOP, () -> {
            eris.getLookControl().setLookAt(city.getX()+136.5, city.getY()+5.5, city.getZ()+48.5);
            dialogue(eris, List.of(say("sunday.bookshop.notice"), say("sunday.bookshop.eris_offer")),
                    option("sunday.bookshop.choice_salary", () ->
                            dialogue(eris, List.of(say("sunday.bookshop.eris_realize")),
                                    option("event.next", this::returnHome), leave())), leave());
        });
    }

    private void returnHome() {
        travelling(guide, say("sunday.bookshop.ghislaine"));
        go(SceneSite.STUDY, this::ledger);
    }

    private static Component page(String key) {
        return Component.translatable("book.jobless_reincarnation.roa." + key);
    }

    private void ledger() {
        eris.swing(InteractionHand.MAIN_HAND);
        dialogue(eris, List.of(say("sunday.ledger.eris")),
                option("event.read_ledger", () -> dialogue(eris,
                        List.of(page("eris_ledger.1"), page("eris_ledger.2")),
                        option("sunday.ledger.choice_finish", this::finish), leave())),
                option("sunday.ledger.choice_finish", this::finish), leave());
    }

    private void finish() {
        if (!live() || !SceneSite.STUDY.near(city, player.position(), 6)) { end(true); return; }
        var previous = RoaStudy.read(player);
        var after = previous.ledger(RoaStory.read(player));
        if (previous == after) { end(true); return; }
        player.setData(ModAttachments.ROA_STUDY, after);
        StoryAdvancements.onRoaSunday(player);
        NpcDialogues.narrate(player, guide, List.of(say("sunday.ledger.ghislaine"), msg("sunday.done")));
        end(false);
    }
}
