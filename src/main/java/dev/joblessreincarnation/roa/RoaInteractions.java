package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.ManaReaderItem;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.roa.market.RoaMarket;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoaInteractions {
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void specific(PlayerInteractEvent.EntityInteractSpecific e) { use(e, e.getTarget()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void general(PlayerInteractEvent.EntityInteract e) { use(e, e.getTarget()); }

    private static void use(PlayerInteractEvent e, Entity target) {
        // Their names are presentation only. The active village must own this instance.
        if (target instanceof MigurdActor local) {
            if (ManaReaderItem.inMainHand(e.getEntity())) return;
            consume(e);
            if (e.getHand()==InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer player
                    && RoaStory.eligible(player) && NpcDialogues.validSpeaker(player,local))
                MigurdVisit.interact(player,local);
            return;
        }
        if (target instanceof RikarisuGuard sentry) {
            if (ManaReaderItem.inMainHand(e.getEntity())) return;
            consume(e);
            if (e.getHand()==InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p)
                RikarisuWatch.talk(p,sentry);
            return;
        }
        if (!(target instanceof RoaActor || target instanceof RuijerdActor || target instanceof BoreasHost || target instanceof TownsfolkEntity)
                || ManaReaderItem.inMainHand(e.getEntity())) return;
        if (target instanceof TownsfolkEntity town && !e.getLevel().isClientSide
                && !"roa".equals(town.settlement())) return;
        if (e.getLevel().isClientSide) {
            if (target instanceof RoaActor || target instanceof RuijerdActor || target instanceof BoreasHost || target instanceof TownsfolkEntity town && town.roaResident()) consume(e);
            return;
        }
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getHand() != InteractionHand.MAIN_HAND
                || !RoaStory.eligible(p) || !NpcDialogues.validSpeaker(p, target)) return;
        if (MigurdVisit.interact(p, target) || IslandJourney.interact(p,target)) { consume(e); return; }
        if (target instanceof TownsfolkEntity town) {
            if (!RoaMarket.ownsSlot(p, town)) return;
            if (!NpcDialogues.reading(p)) {
                if (RoaEstate.GUARD_SLOT.equals(town.slot()))
                    RoaEstate.gate(p, town);
                else if (town.slot().endsWith("/coach_01")) RoaTravel.tickets(p, town);
                else RoaMarket.talk(p, town, RoaStory.read(p).tutor());
            }
        } else if (target instanceof BoreasHost host) {
            host.greet(p);
        } else if (target instanceof RuijerdActor || target instanceof RoaActor girl && girl.campTraveller()) {
            if (target instanceof RoaActor pupil && CampCompanion.held(p, pupil))
                dev.joblessreincarnation.roa.lesson.RoaLessons.talk(p, pupil);
            else if (!NpcDialogues.reading(p)) FirstFire.use(p, target);
        } else if (target instanceof RoaActor actor) {
            if (!NpcDialogues.reading(p)) {
                if (CampCompanion.held(p,actor)) dev.joblessreincarnation.roa.lesson.RoaLessons.talk(p,actor);
                else RoaEstate.interact(p, actor);
            }
        }
        consume(e);
    }

    @SubscribeEvent public static void village(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getHand() != InteractionHand.MAIN_HAND
                || !RoaStory.eligible(p) || p.isShiftKeyDown() || p.isPassenger()
                || !p.serverLevel().getBlockState(e.getPos()).is(Blocks.OAK_SIGN) || !atSign(p, e.getPos())) return;
        consume(e);
        if (!NpcDialogues.reading(p)) RoaTravel.tickets(p, null);
    }

    static boolean atSign(ServerPlayer p, BlockPos pos) {
        var env = RoaStory.world(p.serverLevel());
        return env != null && RoaRoutes.villageSign(env).equals(pos) && p.canInteractWithBlock(pos, 0)
                && p.serverLevel().getBlockEntity(pos) instanceof SignBlockEntity sign && sign.isWaxed();
    }

    private static void consume(PlayerInteractEvent e) {
        var result = InteractionResult.sidedSuccess(e.getLevel().isClientSide);
        if (e instanceof PlayerInteractEvent.EntityInteractSpecific specific) specific.setCancellationResult(result);
        else if (e instanceof PlayerInteractEvent.EntityInteract general) general.setCancellationResult(result);
        else if (e instanceof PlayerInteractEvent.RightClickBlock block) block.setCancellationResult(result);
        if (e instanceof net.neoforged.bus.api.ICancellableEvent cancel) cancel.setCanceled(true);
    }
    private RoaInteractions() {}
}
