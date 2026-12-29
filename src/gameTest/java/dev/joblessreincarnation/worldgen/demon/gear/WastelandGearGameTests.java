package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.training.SchoolForm;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.api.animation.property.AnimationProperty.AttackPhaseProperty;
import yesman.epicfight.api.collider.MultiOBBCollider;
import yesman.epicfight.registry.entries.EpicFightAttributes;
import yesman.epicfight.registry.entries.EpicFightParticles;
import yesman.epicfight.registry.entries.EpicFightSounds;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.item.ArmorCapability;
import yesman.epicfight.world.capabilities.item.CapabilityItem;
import yesman.epicfight.world.capabilities.item.WeaponCapability;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WastelandGearGameTests {
    private static final List<String> GUARDED = List.of("wolf_fang_dagger", "tortoise_maul", "tortoise_shield", "tortoise_cuirass");

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static ItemStack stack(String key) {
        var item = WastelandGear.get(key);
        if (!id(key).equals(BuiltInRegistries.ITEM.getKey(item))) throw new AssertionError("Wrong registry item " + key);
        return item.getDefaultInstance();
    }

    @GameTest(template = "empty")
    public static void wastelandEquipmentRepairsOnlyWithItsOwnMaterial(GameTestHelper h) {
        var iron = DemonSupplies.get("ochre_iron_ingot");
        var shell = DemonSupplies.get("tortoise_scute");
        var pelt = DemonSupplies.get("coyote_pelt");
        var plank = DemonBlocks.get("stonebark_planks").asItem();
        var durability = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolderOrThrow(Enchantments.UNBREAKING);
        record Check(String key, int uses, Item repair, boolean armor) {}
        for (Check row : List.of(new Check("ochre_pickaxe", 320, iron, false),
                new Check("stonebark_spear", 200, plank, false), new Check("ochre_sabre", 500, iron, false),
                new Check("wolf_fang_dagger", 800, iron, false), new Check("tortoise_maul", 1000, shell, false),
                new Check("tortoise_shield", 700, shell, false), new Check("tortoise_cuirass", 420, shell, true),
                new Check("coyote_gaiters", 165, pelt, true))) {
            var gear = stack(row.key());
            h.assertTrue(gear.getMaxStackSize() == 1 && gear.getMaxDamage() == row.uses()
                    && !gear.isDamaged() && !gear.isEnchanted() && gear.isEnchantable()
                    && gear.getEnchantmentValue() == (row.armor() ? ArmorMaterials.IRON.value().enchantmentValue()
                            : Tiers.IRON.getEnchantmentValue())
                    && gear.supportsEnchantment(durability) && gear.has(DataComponents.LORE), row.key());
            gear.setDamageValue(row.uses() / 2);
            for (Item candidate : List.of(iron, shell, pelt, plank, Items.IRON_INGOT, Items.LEATHER, Items.OAK_PLANKS)) {
                h.assertTrue(gear.getItem().isValidRepairItem(gear, new ItemStack(candidate)) == (candidate == row.repair()),
                        row.key() + " repair " + candidate);
            }
        }
        var pack = stack("folding_ladder");
        h.assertTrue(pack.getItem() instanceof FoldingLadderItem && pack.getMaxStackSize() == 1, "Single folding ladder");
        h.succeed();
    }

    private static double bonus(ItemStack stack, EquipmentSlot slot, Holder<Attribute> attribute) {
        return stack.getAttributeModifiers().modifiers().stream().filter(e -> e.slot().test(slot)
                        && e.attribute().equals(attribute) && e.modifier().operation() == AttributeModifier.Operation.ADD_VALUE)
                .mapToDouble(e -> e.modifier().amount()).sum();
    }

    @GameTest(template = "empty")
    public static void wastelandWeaponNumbersIncludeThePlayersBaseAttributes(GameTestHelper h) {
        record Weapon(String key, double damage, double speed) {}
        var level = h.getLevel();
        var sharpness = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.SHARPNESS);
        for (var row : List.of(new Weapon("ochre_pickaxe", 4, 1.2), new Weapon("stonebark_spear", 5, 1.3),
                new Weapon("ochre_sabre", 6.5, 1.6), new Weapon("wolf_fang_dagger", 5, 2.2),
                new Weapon("tortoise_maul", 10, .8))) {
            var weapon = stack(row.key());
            h.assertTrue(Math.abs(1 + bonus(weapon, EquipmentSlot.MAINHAND, Attributes.ATTACK_DAMAGE) - row.damage()) < .00001
                    && Math.abs(4 + bonus(weapon, EquipmentSlot.MAINHAND, Attributes.ATTACK_SPEED) - row.speed()) < .00001
                    && bonus(weapon, EquipmentSlot.OFFHAND, Attributes.ATTACK_DAMAGE) == 0
                    && bonus(weapon, EquipmentSlot.OFFHAND, Attributes.ATTACK_SPEED) == 0, row.key() + " attributes");
            h.assertTrue(SchoolForm.isSword(weapon) == row.key().equals("ochre_sabre"), "School form " + row.key());
            boolean sharp = !row.key().equals("ochre_pickaxe");
            h.assertTrue(weapon.is(ItemTags.WEAPON_ENCHANTABLE) == sharp
                    && weapon.supportsEnchantment(sharpness) == sharp, "Enchantable weapon " + row.key());
            InteractionTestPlayers.run(h, actors -> {
                var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
                player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
                weapon.forEachModifier(EquipmentSlot.MAINHAND, (key, modifier) -> {
                    if (key.equals(Attributes.ATTACK_DAMAGE) || key.equals(Attributes.ATTACK_SPEED))
                        player.getAttribute(key).addTransientModifier(modifier);
                });
                h.assertTrue(Math.abs(player.getAttributeValue(Attributes.ATTACK_DAMAGE) - row.damage()) < .00001
                        && Math.abs(player.getAttributeValue(Attributes.ATTACK_SPEED) - row.speed()) < .00001,
                        row.key() + " player attributes");
                var target = new Zombie(level);
                player.moveTo(h.absolutePos(new BlockPos(2, 2, 2)), 0, 0);
                target.moveTo(player.position().add(0, 0, 1));
                float hp = target.getHealth();
                player.attack(target);
                h.assertTrue(target.getHealth() < hp, row.key() + " melee contact");
                h.assertTrue(weapon.getDamageValue() == (row.key().equals("ochre_pickaxe") ? 2 : 1),
                        row.key() + " melee durability cost");
            });
        }
        var pick = stack("ochre_pickaxe");
        h.assertTrue(pick.getItem() instanceof PickaxeItem && pick.is(ItemTags.PICKAXES)
                && pick.is(Tags.Items.MINING_TOOL_TOOLS) && pick.is(ItemTags.MINING_ENCHANTABLE)
                && pick.get(DataComponents.TOOL).equals(Items.IRON_PICKAXE.getDefaultInstance().get(DataComponents.TOOL))
                && pick.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState())
                && !pick.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState()), "Iron mining tier and speed");
        h.assertTrue(stack("stonebark_spear").is(Tags.Items.TOOLS_SPEAR)
                && !stack("tortoise_maul").canPerformAction(ItemAbilities.AXE_STRIP), "No unrelated tool powers");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void wastelandArmorKeepsItsSlotAndDefense(GameTestHelper h) {
        for (String name : List.of("coyote_gaiters", "tortoise_cuirass")) {
            var piece = stack(name);
            boolean legs = name.equals("coyote_gaiters");
            var slot = legs ? EquipmentSlot.LEGS : EquipmentSlot.CHEST;
            int defense = legs ? 3 : 7;
            double toughness = legs ? 0 : 1.5;
            h.assertTrue(piece.getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == slot
                    && armor.getDefense() == defense && armor.getToughness() == toughness
                    && id(name).equals(BuiltInRegistries.ARMOR_MATERIAL.getKey(armor.getMaterial().value()))
                    && armor.getMaterial().value().layers().getFirst().texture(legs)
                            .equals(id("textures/models/armor/" + name + (legs ? "_layer_2.png" : "_layer_1.png")))
                    && piece.is(legs ? ItemTags.LEG_ARMOR : ItemTags.CHEST_ARMOR)
                    && piece.is(ItemTags.ARMOR_ENCHANTABLE)
                    && bonus(piece, slot, Attributes.ARMOR) == defense
                    && bonus(piece, slot, Attributes.ARMOR_TOUGHNESS) == toughness
                    && bonus(piece, slot, Attributes.KNOCKBACK_RESISTANCE) == 0
                    && bonus(piece, EquipmentSlot.HEAD, Attributes.ARMOR) == 0, name);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void heavyShieldUsesTheVanillaDelayAndFrontHemisphere(GameTestHelper h) {
        var level = h.getLevel();
        var shield = stack("tortoise_shield");
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 2)));
            player.setItemInHand(InteractionHand.OFF_HAND, shield);
            h.assertTrue(shield.getItem() instanceof ShieldItem item && item.getEquipmentSlot() == EquipmentSlot.OFFHAND
                    && shield.is(Tags.Items.TOOLS_SHIELD) && shield.canPerformAction(ItemAbilities.SHIELD_BLOCK)
                    && shield.getUseAnimation() == UseAnim.BLOCK && shield.getUseDuration(player) == 72000
                    && item.use(level, player, InteractionHand.OFF_HAND).getResult().consumesAction()
                    && player.getUsedItemHand() == InteractionHand.OFF_HAND && player.isUsingItem(), "Use shield in off hand");
            player.stopUsingItem();
        });
        // Tick only the item-use action, without spawning or moving actors.
        class Guard extends Zombie {
            Guard() { super(h.getLevel()); }
            void advance() { updateUsingItem(getUseItem()); }
        }
        var guard = new Guard();
        guard.moveTo(h.absolutePos(new BlockPos(1, 2, 1)), 0, 0);
        guard.setYHeadRot(0);
        guard.setItemInHand(InteractionHand.OFF_HAND, shield);
        guard.startUsingItem(InteractionHand.OFF_HAND);
        var attacker = new Zombie(level);
        attacker.moveTo(guard.position().add(0, 0, 2));
        var attack = level.damageSources().mobAttack(attacker);
        for (int i = 0; i < 4; i++) guard.advance();
        h.assertFalse(guard.isBlocking(), "No early block");
        guard.advance();
        h.assertTrue(guard.isBlocking() && guard.isDamageSourceBlocked(attack), "Front hit blocked at tick five");
        attacker.moveTo(guard.position().add(0, 0, -2));
        h.assertFalse(guard.isDamageSourceBlocked(attack), "Cannot block from behind");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void wastelandGearResolvesAllEightEpicFightPresets(GameTestHelper h) {
        for (String key : List.of("ochre_pickaxe", "tortoise_maul", "stonebark_spear",
                "ochre_sabre", "wolf_fang_dagger", "tortoise_shield")) {
            var cap = EpicFightCapabilities.getItemStackCapability(stack(key));
            h.assertTrue(cap instanceof WeaponCapability, key + " must use an actual weapon capability");
            var weapon = (WeaponCapability) cap;
            var style = CapabilityItem.Styles.ONE_HAND;
            h.assertTrue(weapon.getMovesetForStyle(style) != null, key + " missing one-hand move set");
            if (key.equals("ochre_pickaxe") || key.equals("tortoise_maul")) {
                Item reference = key.equals("ochre_pickaxe") ? Items.IRON_PICKAXE : Items.IRON_AXE;
                var base = (WeaponCapability) EpicFightCapabilities.getItemStackCapability(reference.getDefaultInstance());
                h.assertTrue(base.getTags().equals(weapon.getTags())
                        && base.getMovesetForStyle(style).getComboAttackAnimations()
                        .equals(weapon.getMovesetForStyle(style).getComboAttackAnimations()), key + " tool preset");
            } else {
                var category = switch (key) {
                    case "stonebark_spear" -> CapabilityItem.WeaponCategories.SPEAR;
                    case "ochre_sabre" -> CapabilityItem.WeaponCategories.SWORD;
                    case "wolf_fang_dagger" -> CapabilityItem.WeaponCategories.DAGGER;
                    case "tortoise_shield" -> CapabilityItem.WeaponCategories.SHIELD;
                    default -> throw new AssertionError(key);
                };
                h.assertTrue(weapon.getWeaponCategory() == category, key + " category");
            }
            if (key.equals("stonebark_spear") || key.equals("wolf_fang_dagger"))
                h.assertTrue(weapon.getMovesetForStyle(CapabilityItem.Styles.TWO_HAND) != null, key + " alternate style");
        }
        h.assertFalse(EpicFightCapabilities.getItemStackCapability(stack("folding_ladder")) instanceof WeaponCapability,
                "Packing ladders cannot confer a weapon moveset");
        for (String key : List.of("coyote_gaiters", "tortoise_cuirass")) {
            var cap = EpicFightCapabilities.getItemStackCapability(stack(key));
            h.assertTrue(cap instanceof ArmorCapability, key + " armor");
            var attrs = ((ArmorCapability) cap).getAttributeModifiersForArmor();
            boolean legs = key.equals("coyote_gaiters");
            h.assertTrue(attrs.get(EpicFightAttributes.WEIGHT).stream().anyMatch(m -> m.amount() == (legs ? 5 : 21))
                    && attrs.get(EpicFightAttributes.STUN_ARMOR).stream().anyMatch(m -> Math.abs(m.amount() - (legs ? 1.05 : 3.9)) < .00001),
                    key + " EF armor values");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseMaulLoadsItsOwnColliderAndBluntEffects(GameTestHelper h) {
        var cap = EpicFightCapabilities.getItemStackCapability(stack("tortoise_maul"));
        h.assertTrue(cap instanceof WeaponCapability, "Missing loaded maul weapon capability");
        var collider = cap.getWeaponCollider();
        h.assertTrue(collider instanceof MultiOBBCollider, "Expected a multiple OBB sweep");
        // Serialize EF's live collider, not the resource or a freshly constructed preset.
        var tag = collider.serialize(new CompoundTag());
        var size = tag.getList("size", Tag.TAG_DOUBLE);
        var center = tag.getList("center", Tag.TAG_DOUBLE);
        h.assertTrue(tag.getInt("number") == 3 && size.size() == 3 && center.size() == 3,
                "Maul needs three samples and double triples: " + tag);
        h.assertTrue(size.getDouble(0) == 0.45 && size.getDouble(1) == 0.45 && size.getDouble(2) == 0.7
                && center.getDouble(0) == 0 && center.getDouble(1) == 0 && center.getDouble(2) == -0.5,
                "Maul half-extents and center must reach 1.20 blocks forward: " + tag);
        var axe = EpicFightCapabilities.getItemStackCapability(Items.IRON_AXE.getDefaultInstance());
        h.assertFalse(tag.equals(axe.getWeaponCollider().serialize(new CompoundTag())),
                "The maul must not share the ordinary axe sweep");
        h.assertTrue(cap.getSmashingSound() == EpicFightSounds.WHOOSH_BIG.get(), "Maul swing: whoosh_hard");
        h.assertTrue(cap.getHitSound() == EpicFightSounds.BLUNT_HIT_HARD.get(), "Maul hit: blunt_hard");
        h.assertTrue(cap.getHitParticle() == EpicFightParticles.HIT_BLUNT.get(), "Maul particle: hit_blunt");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wastelandGearHands")
    public static void actualOffhandSelectsTheSpearAndMaulStyles(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var patch = EpicFightCapabilities.getPlayerPatch(player);
            h.assertTrue(patch != null && patch.getOriginal() == player, "Need the real Epic Fight player patch");
            patch.toEpicFightMode(false);
            var spear = stack("stonebark_spear");
            var maul = stack("tortoise_maul");
            var spearCap = (WeaponCapability) EpicFightCapabilities.getItemStackCapability(spear);
            var maulCap = (WeaponCapability) EpicFightCapabilities.getItemStackCapability(maul);
            var one = CapabilityItem.Styles.ONE_HAND;
            var two = CapabilityItem.Styles.TWO_HAND;
            for (var shield : List.of(ItemStack.EMPTY, stack("tortoise_shield"), new ItemStack(Items.SHIELD))) {
                player.setItemInHand(InteractionHand.MAIN_HAND, spear);
                player.setItemInHand(InteractionHand.OFF_HAND, shield);
                var style = shield.isEmpty() ? two : one;
                h.assertTrue(spearCap.getStyle(patch) == style && spearCap.getCurrentSet(patch) != null
                        && spearCap.getCurrentSet(patch) == spearCap.getMovesetForStyle(style)
                        && !spearCap.canBePlacedOffhand(), "Spear style with " + shield);
                if (!shield.isEmpty()) h.assertTrue(patch.isOffhandItemValid(), "Spear must allow a shield");
                player.setItemInHand(InteractionHand.MAIN_HAND, maul);
                h.assertTrue(maulCap.getStyle(patch) == one && maulCap.getCurrentSet(patch) != null
                        && maulCap.getCurrentSet(patch) == maulCap.getMovesetForStyle(one),
                        "Axe fallback must use a one-handed stance");
                var hand = InteractionHand.MAIN_HAND;
                h.assertTrue(patch.getColliderMatching(hand) == maulCap.getWeaponCollider(),
                        "Equipped maul uses its own sweep with " + shield);
                h.assertTrue(patch.getSwingSound(hand) == EpicFightSounds.WHOOSH_BIG.get()
                        && patch.getWeaponHitSound(hand) == EpicFightSounds.BLUNT_HIT_HARD.get()
                        && patch.getWeaponHitParticle(hand) == EpicFightParticles.HIT_BLUNT.get(),
                        "Equipped maul resolves hard swing, blunt impact and particle with " + shield);
                // AttackAnimation consults the held weapon only for fields not overridden by a phase.
                var attacks = maulCap.getCurrentSet(patch).getComboAttackAnimations();
                h.assertFalse(attacks.isEmpty(), "Missing axe attacks");
                for (var attack : attacks) {
                    var phases = attack.get().phases;
                    h.assertTrue(phases.length > 0, "Missing attack phases: " + attack);
                    for (var phase : phases) {
                        h.assertTrue(phase.getHand() == hand && phase.effectiveHand(patch) == hand
                                && phase.getColliders().length > 0, "Maul phase must use main hand: " + attack);
                        for (var pair : phase.getColliders()) {
                            h.assertTrue(pair.getSecond() == null, "Phase overrides the maul collider: " + attack);
                        }
                        h.assertTrue(phase.getProperty(AttackPhaseProperty.SWING_SOUND).isEmpty()
                                && phase.getProperty(AttackPhaseProperty.HIT_SOUND).isEmpty()
                                && phase.getProperty(AttackPhaseProperty.PARTICLE).isEmpty(),
                                "Phase overrides the maul feedback: " + attack);
                    }
                }
                h.assertTrue(player.getOffhandItem() == shield, "Switching styles cannot consume the shield");
            }
        }
        h.succeed();
    }

    private static CraftingInput grid(int width, ItemLike... items) {
        var stacks = new ArrayList<ItemStack>();
        for (var item : items) stacks.add(new ItemStack(item));
        return CraftingInput.of(width, items.length / width, stacks);
    }

    private static void craft(GameTestHelper h, String key, int width, ItemLike... inputs) {
        var grid = grid(width, inputs);
        var level = h.getLevel();
        var found = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(found.size() == 1 && found.getFirst().id().equals(id(key)), key + " conflict or missing");
        var result = found.getFirst().value().assemble(grid, level.registryAccess());
        h.assertTrue(result.getCount() == 1 && ItemStack.isSameItemSameComponents(result, stack(key)), key + " output");
    }

    @GameTest(template = "empty")
    public static void wastelandPublicRecipesAreUniqueAndDoNotUnlockStrongholdGear(GameTestHelper h) {
        var ingot = DemonSupplies.get("ochre_iron_ingot");
        var pelt = DemonSupplies.get("coyote_pelt");
        var wood = DemonBlocks.get("stonebark_planks");
        var knot = DemonSupplies.get("travel_knot");
        var spiral = DemonSupplies.get("spiral_fragment");
        var salt = DemonBlocks.get("salt_whisker");
        var ladder = DemonBlocks.get("ochre_iron_ladder");
        var air = Items.AIR;
        craft(h, "ochre_pickaxe", 3, ingot, ingot, ingot, air, wood, air, air, wood, air);
        craft(h, "stonebark_spear", 2, spiral, wood, knot, wood);
        craft(h, "ochre_sabre", 2, pelt, wood, ingot, ingot);
        craft(h, "ochre_sabre", 2, ingot, Items.LEATHER, ingot, wood);
        for (var wool : List.of(Items.RED_WOOL, Items.WHITE_WOOL))
            craft(h, "coyote_gaiters", 3, salt, pelt, wool, pelt, salt, air);
        craft(h, "folding_ladder", 3, ladder, ladder, ladder, knot, ladder, ladder, ladder, air, air);
        for (var bad : List.of(grid(2, spiral, Items.OAK_PLANKS, knot, wood),
                grid(2, Items.RABBIT_HIDE, wood, ingot, ingot),
                grid(3, salt, pelt, Items.STRING, pelt, salt, air),
                grid(3, ladder, ladder, ladder, knot, ladder, ladder))) {
            var level = h.getLevel();
            var matches = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, bad, level);
            h.assertFalse(matches.stream().anyMatch(r -> BuiltInRegistries.ITEM.getKey(
                    r.value().assemble(bad, level.registryAccess()).getItem()).getNamespace()
                    .equals(JoblessReincarnation.MOD_ID)), "Substituted ingredients");
        }
        for (var path : List.of("tools/ochre_pickaxe", "combat/stonebark_spear", "combat/ochre_sabre",
                "combat/coyote_gaiters", "misc/folding_ladder")) {
            var criterion = h.getLevel().getServer().getAdvancements().get(id("recipes/" + path));
            h.assertTrue(criterion != null && criterion.value().rewards().recipes().contains(id(path.substring(path.indexOf('/') + 1))),
                    "Recipe book entry " + path);
        }
        var fang = DemonSupplies.get("acid_wolf_fang");
        var scute = DemonSupplies.get("tortoise_scute");
        var fitting = DemonSupplies.get("ochre_fitting");
        for (var input : List.of(grid(2, ingot, ingot, fang, knot),
                grid(3, scute, scute, fitting, fitting, wood, wood),
                grid(3, scute, scute, fitting, fitting, wood, wood, wood, air, air),
                grid(3, ingot, ingot, ingot, scute, scute, pelt, Items.IRON_INGOT, air, air))) {
            h.assertTrue(h.getLevel().getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, h.getLevel()).isEmpty(),
                    "Stronghold ingredient sets must not collide with an anonymous craft");
        }
        for (var holder : h.getLevel().getRecipeManager().getRecipes()) {
            var recipe = holder.value();
            // Authorized workbench recipes can subclass ShapedRecipe; only inspect vanilla serializers.
            if (recipe.getSerializer() == RecipeSerializer.SHAPELESS_RECIPE
                    || recipe.getSerializer() == RecipeSerializer.SHAPED_RECIPE) {
                var out = recipe.getResultItem(h.getLevel().registryAccess());
                h.assertFalse(GUARDED.stream().anyMatch(key -> out.is(WastelandGear.get(key))),
                        "Stronghold pattern exposed as an ordinary recipe");
            }
        }
        h.succeed();
    }
}
