package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Server-authoritative use lifecycle, shared by real item input and development fixtures. */
public final class SpellCasting {
    /** The new staff is for ordinary use. The exam still requires the original training staff. */
    public static boolean canUseWand(Player player, ItemStack stack) {
        if (!TrainingStaffItem.isWand(stack)) return false;
        if (!TrainingStaffItem.isAquaHeartia(stack)) return true;
        return player instanceof ServerPlayer server
                ? !GraduationStormCasting.active(server) : GraduationStormCasting.prediction(player) == null;
    }

    /** Only the ordinary release gate moves. Water shaping still uses the original elapsed ticks. */
    public static int chantTicks(Player player, SpellCatalog spell, ItemStack stack, boolean overcasting) {
        int base = spell.chantTicks(player);
        return !overcasting && spell != SpellCatalog.CUMULONIMBUS && TrainingStaffItem.isAquaHeartia(stack)
                ? Math.max(1, base - 1) : base;
    }

    public static boolean canBegin(ServerPlayer player) {
        if (dev.joblessreincarnation.roa.RoaEvent.presentingWand(player)
                || !dev.joblessreincarnation.encounter.PaulDuel.canCast(player) || EarthWallDismantling.active(player)) return false;
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.containerMenu != player.inventoryMenu
                || !canUseWand(player, player.getMainHandItem())) return false;
        var storm = GraduationStormCasting.selectedStorm(player);
        if (storm != null) return storm.canStart();
        SpellCatalog spell = GraduationStormCasting.active(player)
                ? SpellCatalog.byId(GraduationStormCasting.effectiveSelection(player)) : SpellCatalog.normalizeSelection(player);
        if (spell == null) return false;
        if (!spell.knows(player)) {
            player.displayClientMessage(Component.translatable("message.jobless_reincarnation.learn_selected", spell.title()), true);
            return false;
        }
        if (spell == SpellCatalog.CUMULONIMBUS && !FieldStorm.canOpen(player)) return false;
        int cost = spell.manaCost(0);
        ManaData mana = ManaGrowth.prepare(player);
        if ((!mana.canCast(cost, player.getAbilities().instabuild) && !ManaDepletion.canOvercast(player, spell))
                || player.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())) {
            if (mana.cooldown() == 0 && !player.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())) {
                player.displayClientMessage(Component.translatable("message.jobless_reincarnation.not_enough_mana", cost), true);
            }
            return false;
        }
        return true;
    }

    /** Called by the actual NeoForge item-use Start event before vanilla assigns its use stack. */
    public static boolean begin(ServerPlayer player, ItemStack stack) {
        if (stack != player.getMainHandItem() || !canBegin(player)) return false;
        var storm = GraduationStormCasting.selectedStorm(player);
        if (storm != null) {
            clearActive(player);
            storm.start(stack);
            return true;
        }
        SpellCatalog spell = SpellCatalog.byId(GraduationStormCasting.effectiveSelection(player));
        if (spell == null) return false;
        player.getData(ModAttachments.CASTING).begin(spell, player, stack);
        player.syncData(ModAttachments.CASTING);
        return true;
    }
    public static void predictBegin(Player player, ItemStack stack) {
        if (player.level().isClientSide && player.isUsingItem() && player.getUseItem() == stack) {
            var trial = GraduationStormCasting.prediction(player);
            if (trial != null && trial.selected().equals(SpellCatalog.CUMULONIMBUS.id())) return;
            SpellCatalog spell = SpellCatalog.byId(GraduationStormCasting.effectiveSelection(player));
            if (spell != null) player.getData(ModAttachments.CASTING).begin(spell, player, stack);
        }
    }
    public static boolean validActive(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.isUsingItem()
                && player.containerMenu == player.inventoryMenu
                && player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && canUseWand(player, player.getUseItem())
                && player.getData(ModAttachments.CASTING).matches(player, player.getUseItem());
    }
    public static void clearActive(Player player) {
        if (player.hasData(ModAttachments.CASTING) && player.getData(ModAttachments.CASTING).clearActive()
                && player instanceof ServerPlayer serverPlayer) serverPlayer.syncData(ModAttachments.CASTING);
    }
    /** Cancellation deliberately never calls releaseUsingItem(), which would resolve the spell. */
    public static void cancel(Player player) {
        if (player instanceof ServerPlayer serverPlayer) EarthWallDismantling.cancel(serverPlayer);
        clearActive(player);
        if (player.isUsingItem() && TrainingStaffItem.isWand(player.getUseItem())) player.stopUsingItem();
    }
    public static boolean release(ServerPlayer player, ItemStack stack, int usedTicks) {
        if (GraduationStormCasting.stopped(player,stack) || GraduationStormCasting.selectedStorm(player) != null) return false;
        CastingData data = player.getData(ModAttachments.CASTING);
        SpellCatalog active = SpellCatalog.active(player);
        boolean overcasting = data.overcasting();
        int formStage = data.activeFormStage();
        boolean valid = dev.joblessreincarnation.encounter.PaulDuel.canCast(player) && validActive(player) && data.matches(player, stack) && !player.isShiftKeyDown();
        // Consume the lock before executing anything that could re-enter the item callback.
        clearActive(player);
        if (!valid || active == null || !active.knows(player)
                || usedTicks < (overcasting ? ManaDepletion.confirmTicks(player, active) : chantTicks(player, active, stack, false))) {
            dev.joblessreincarnation.compat.epic.EpicCastController.finish(player, false);
            return false;
        }
        // An ordinary chant cannot silently become an overdraft. If enough mana returned during a
        // confirmed overdraft chant, pay the normal base cost instead, without exhaustion.
        SpellPayment mode = overcasting && !player.getAbilities().instabuild
                && player.getData(ModAttachments.MANA).mana() < active.manaCost(0)
                ? SpellPayment.OVERCAST : SpellPayment.NORMAL;
        boolean cast = !(overcasting && player.getAbilities().instabuild)
                && active.cast(player, overcasting ? 0 : active.charge(player, usedTicks), mode, formStage);
        if (cast && TrainingStaffItem.isWand(stack)) {
            if (stack.is(ModContent.TRAINING_STAFF.get())) dev.joblessreincarnation.roa.RoaEstate.cast(player);
            dev.joblessreincarnation.roa.lesson.RoaLessons.cast(player, active);
        }
        dev.joblessreincarnation.compat.epic.EpicCastController.finish(player, cast);
        return cast;
    }
    /** A journal may be read empty-handed. Opening cancels only this mod's magic use. */
    public static void openJournal(Player player) {
        cancel(player);
        if (player.isUsingItem() && isMagicUse(player.getUseItem())) player.stopUsingItem();
    }
    public static boolean isMagicUse(ItemStack stack) {
        return TrainingStaffItem.isWand(stack) || isStudyTome(stack);
    }
    public static boolean isStudyTome(ItemStack stack) {
        return stack.is(ModContent.WATER_TOME.get()) || stack.is(ModContent.WATER_SHIELD_TOME.get())
                || stack.is(ModContent.EARTH_TOME.get()) || stack.is(ModContent.AIR_TOME.get())
                || stack.is(ModContent.HEALING_TOME.get()) || stack.is(ModContent.FIRE_TOME.get())
                || stack.is(ModContent.MIRE_TOME.get()) || stack.is(ModContent.STONE_CANNON_TOME.get());
    }
    private static boolean canSelect(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && player.containerMenu == player.inventoryMenu && canUseWand(player, player.getMainHandItem());
    }

    public static boolean select(ServerPlayer player, ResourceLocation id) {
        if (GraduationStormCasting.active(player)) return false;
        SpellCatalog target = SpellCatalog.byId(id);
        if (!canSelect(player) || target == null || !target.knows(player)) return false;
        if (SpellCatalog.normalizeSelection(player) == target) return true;
        cancel(player);
        player.getData(ModAttachments.CASTING).select(target.id());
        player.syncData(ModAttachments.CASTING);
        player.displayClientMessage(Component.translatable("message.jobless_reincarnation.selected_spell", target.title()), true);
        return true;
    }

    public static boolean cycle(ServerPlayer player) {
        if (GraduationStormCasting.active(player)) return false;
        if (!canSelect(player)) return false;
        SpellCatalog.normalizeSelection(player);
        SpellCatalog next = player.getData(ModAttachments.CASTING).previousOrNext(player);
        if (next != null) return select(player, next.id());
        player.displayClientMessage(Component.translatable("message.jobless_reincarnation.no_other_spell"), true);
        return false;
    }

    public static boolean recall(ServerPlayer player, int slot, ResourceLocation expected, int revision) {
        if (GraduationStormCasting.active(player)) return false;
        if (!canSelect(player)) return false;
        CastingData data = player.getData(ModAttachments.CASTING);
        SpellCatalog current = SpellCatalog.normalizeSelection(player);
        if (revision != data.revision()) return false;
        SpellCatalog target = slot == -1 ? data.previousOrNext(player) : data.spellAt(player, slot);
        return target != null && target != current && target.id().equals(expected) && select(player, target.id());
    }

    public static boolean moveSlot(ServerPlayer player, ResourceLocation id, int slot, int revision) {
        if (GraduationStormCasting.active(player)) return false;
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.containerMenu != player.inventoryMenu) return false;
        SpellCatalog spell = SpellCatalog.byId(id);
        if (spell == null || !spell.knows(player)) return false;
        CastingData data = player.getData(ModAttachments.CASTING);
        SpellCatalog.normalizeSelection(player);
        if (revision != data.revision() || !data.moveSlot(spell, slot)) return false;
        player.syncData(ModAttachments.CASTING);
        return true;
    }
    private SpellCasting() {}
}
