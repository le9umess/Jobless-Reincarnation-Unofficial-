package dev.joblessreincarnation.encounter;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.magic.IcicleWet;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantResourcesGameTests {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final String ASSETS = "assets/" + MOD + "/";
    private static final String LOOT = "data/" + MOD + "/loot_table";
    private static final String TABLE = "entities/stone_treant.json";
    private static final String SUBTITLE = "subtitles." + MOD + ".stone_treant.";
    private static final String BATCH = "treantResources05";
    private static final BlockPos FEET = new BlockPos(6, 2, 6);

    // Protocol 50 approved language inputs, excluding separately checked treant and island names; sorted UTF-8 key/NUL/value/NUL.
    // Includes the approved field gear descriptions and four new block tooltips.
    private static final Map<String, String> OLD_LOCALES = Map.of(
            "zh_cn", "77d6f1c6bd60aad5ea200fe36bd9e4d14218f6cd3100e3fa6eace09ce65a1134",
            "en_us", "c2d35d39eba968faf1d58172713ab259c402af54250bbe13070d87097d3d458c");
    private static final String OLD_LOOT_INDEX = "c594f7fe4ca739605af941362ac3dc69c4025a884fce467db4d5b4dde0d9928b";
    private static final Map<String, String> MUSIC = Map.of(
            "battle", "a7cf0abee174f83c89701f11578a0e219b4164b8f03834eba98295662856f481",
            "buena_village", "10c6e967b294c94c247775896cde4e4dd23365cfaa36833a606e1a9dd5cef2b9",
            "demon_continent", "09bcb056cf10a21627e11122f1046117285ce1fddeb9c073f3ca48141e6edeba",
            "roa_city", "a6aa7d996eff9221bd7f8bf9283b17e1682d9382a0702e580572891c25053c8c",
            "sparring_duel", "8d92969da264fbaad9b24a20445156e84f6fe7229065c93c8726bf990446dca2");
    private static final List<String> AUDIO_SUFFIXES = List.of(".ogg", ".wav", ".mp3", ".flac", ".opus", ".aac", ".m4a");

    // Gemini 7f25a6d1. No runtime dependency on a collaboration folder.
    private record Words(String chinese, String english) {}
    private static final Map<String, Words> WORDS = Map.of(
            "entity." + MOD + ".stone_treant", new Words("石魔木", "Stone Treant"),
            SUBTITLE + "shake", new Words("石魔木：岩粉簌簌抖落", "Stone Treant sheds loose dust"),
            SUBTITLE + "unfold", new Words("石魔木：枝干展开", "Stone Treant unfolds"),
            SUBTITLE + "hurt", new Words("石魔木：干木碎裂", "Stone Treant cracks"),
            SUBTITLE + "death", new Words("石魔木：轰然倾倒", "Stone Treant collapses"));
    private record Layer(String vanillaEvent, double volume, double pitch) {}
    // Gemini a7e3d731. Aliases reference events, not physical sound files.
    private static final Map<String, List<Layer>> TREANT_SFX = Map.of(
            "shake", List.of(new Layer("block.gravel.step", .9, .78), new Layer("block.tuff.step", .8, .75)),
            "unfold", List.of(new Layer("block.rooted_dirt.break", .95, .74)),
            "hurt", List.of(new Layer("block.nether_wood.break", .9, .88), new Layer("block.wood.break", .85, .82)),
            "death", List.of(new Layer("block.deepslate.break", 1, .65), new Layer("block.basalt.break", .95, .68)));

    @GameTest(template = "empty", batch = BATCH)
    public static void stoneTreantSoundsUseOnlyTheApprovedVanillaEvents(GameTestHelper h) throws Exception {
        var soundSheet = json(own(ASSETS + "sounds.json"));
        var expected = new JsonObject();
        var registered = Map.<String, SoundEvent>of(
                "shake", StoneTreantSpawns.SHAKE.get(), "unfold", StoneTreantSpawns.UNFOLD.get(),
                "hurt", StoneTreantSpawns.HURT.get(), "death", StoneTreantSpawns.DEATH.get());
        var names = new HashSet<ResourceLocation>();
        for (var entry : TREANT_SFX.entrySet()) {
            String event = "stone_treant." + entry.getKey();
            var resource = id(event);
            names.add(resource);
            h.assertTrue(BuiltInRegistries.SOUND_EVENT.getOptional(resource).orElse(null) == registered.get(entry.getKey()),
                    "The real Stone Treant holder must be registered at " + resource);
            var alias = new JsonObject();
            alias.addProperty("subtitle", SUBTITLE + entry.getKey());
            var variants = new JsonArray();
            for (var layer : entry.getValue()) {
                var vanilla = ResourceLocation.withDefaultNamespace(layer.vanillaEvent());
                h.assertTrue(BuiltInRegistries.SOUND_EVENT.containsKey(vanilla), "Missing vanilla sound event " + vanilla);
                var sound = new JsonObject();
                sound.addProperty("name", vanilla.toString());
                sound.addProperty("type", "event");
                sound.addProperty("volume", layer.volume());
                sound.addProperty("pitch", layer.pitch());
                variants.add(sound);
            }
            alias.add("sounds", variants);
            expected.add(event, alias);
        }
        var allTreant = BuiltInRegistries.SOUND_EVENT.keySet().stream()
                .filter(key -> MOD.equals(key.getNamespace()) && key.getPath().startsWith("stone_treant.")).toList();
        h.assertTrue(Set.copyOf(allTreant).equals(names), "Exactly four registered Stone Treant events are expected");

        var approvedAudio = new TreeMap<String, String>();
        for (var track : MUSIC.entrySet()) {
            String name = track.getKey();
            var bgm = new JsonObject();
            bgm.addProperty("name", MOD + ":music/" + name);
            bgm.addProperty("stream", true);
            bgm.addProperty("preload", false);
            if (name.equals("sparring_duel")) bgm.addProperty("volume", .707945784);
            var list = new JsonArray();
            list.add(bgm);
            var row = new JsonObject();
            row.add("sounds", list);
            expected.add("music." + name, row);
            approvedAudio.put(ASSETS + "sounds/music/" + name + ".ogg", track.getValue());
        }
        h.assertTrue(expected.equals(soundSheet), "Sound definitions must match the five approved music rows and four Stone Treant aliases");

        var actualAudio = new TreeMap<String, String>();
        for (String top : List.of("assets", "resourcepacks", "data")) {
            Path folder = own(top);
            if (!Files.isDirectory(folder)) continue;
            try (var files = Files.walk(folder)) {
                for (Path path : files.filter(Files::isRegularFile).toList()) {
                    String leaf = path.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (AUDIO_SUFFIXES.stream().anyMatch(leaf::endsWith)) {
                        actualAudio.put(top + "/" + relative(folder, path), fileDigest(path));
                    }
                }
            }
        }
        h.assertTrue(actualAudio.equals(approvedAudio), "Only the five approved music files may ship, with their exact digests");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void stoneTreantAddsOnlyTheFiveApprovedBilingualKeys(GameTestHelper h) throws Exception {
        for (var locale : OLD_LOCALES.entrySet()) {
            boolean chinese = locale.getKey().equals("zh_cn");
            var remaining = language(h, own(ASSETS + "lang/" + locale.getKey() + ".json"));
            // Pin the separately approved names without folding them into the dialogue digest.
            var iron = Map.of(
                    "black_iron_bricks", chinese ? "黑铁砖" : "Black Iron Bricks",
                    "cracked_black_iron_bricks", chinese ? "裂纹黑铁砖" : "Cracked Black Iron Bricks",
                    "black_iron_pillar", chinese ? "黑铁柱" : "Black Iron Pillar",
                    "black_iron_lit_window", chinese ? "黑铁暖光窗" : "Warm-Lit Black Iron Window");
            iron.forEach((id, name) -> h.assertTrue(name.equals(remaining.remove("block." + MOD + "." + id)),
                    locale.getKey() + " missing or changed Rikarisu block " + id));
            // Long journal advice stays byte-for-byte intact when the shorter HUD
            // copy changes. Pin both sets independently.
            var advice = new TreeMap<String,String>();
            for (var suffix : List.of("migurd.enter_gate","migurd.chief_hearth","migurd.farewell_gate",
                    "journey.treant_ahead","journey.light_camp","journey.talk_meal","journey.talk_spear",
                    "journey.climb_pass","journey.talk_pass","journey.chapter_complete_070")) {
                var message = remaining.get("hint." + MOD + "." + suffix);
                String diaryKey = "diary." + MOD + ".hint." + suffix;
                String longForm = remaining.remove(diaryKey);
                h.assertTrue(message != null && !message.isBlank() && longForm != null && !longForm.isBlank(),
                        "Missing advice for " + locale.getKey() + " / " + suffix);
                advice.put(diaryKey, longForm);
            }
            h.assertTrue(indexDigest(advice).equals(chinese
                    ? "ed81b8c579e3aec7bf5400a14584e5c0e0abead1183453ee855dfe33bfe3fd11"
                    : "5e2c6a390cc512557ec5ad6090be38c03e589b3aac321b70191ff711e7a5b7f7"), locale.getKey() + " changed the original diary advice");
            // Verify the one approved question break and "takes" before comparing the original dialogue digest.
            String prompt = "screen." + MOD + ".tp1.single.body";
            String body = remaining.get(prompt);
            String split = chinese ? "？\n推进后" : "?\nAdvancing";
            h.assertTrue(body != null && body.contains(split) && body.chars().filter(ch -> ch == '\n').count() == 1,
                    locale.getKey() + " must start the consequences on a new line");
            if (!chinese) {
                h.assertTrue(body.contains(" takes you to the Demon Continent "), "Keep Demon Continent on one line");
                body = body.replace(" takes you to the Demon Continent ", " carries you to the Demon Continent ");
            }
            remaining.put(prompt, body.replace(split, chinese ? "？推进后" : "? Advancing"));
            // Restore the three external route labels only after checking the new, reviewed wording.
            h.assertTrue((chinese ? "前往罗亚城外草地，发起或继续「转折点一」。" : "Meadow outside Roa: Turning Point 1")
                    .equals(remaining.replace("message." + MOD + ".tp1.find",
                            (chinese ? "请先走到罗亚城外的草地，再由此发起或继续「转折点一」。" : "Head to the meadow outside Roa first to start or continue Turning Point 1."))), "tp1.find route label");
            h.assertTrue((chinese ? "跟着瑞杰路德往%1$s走，聚落在光柱那边。" : "Follow Ruijerd %1$s to the settlement")
                    .equals(remaining.replace("message." + MOD + ".camp_ruijerd.road_follow_dir",
                            (chinese ? "跟着瑞杰路德往%1$s走，聚落在光柱那边。" : "Follow Ruijerd %1$s toward the settlement at the beacon."))), "camp_ruijerd.road_follow_dir route label");
            h.assertTrue((chinese ? "前往商业广场绿白棚摊位" : "Head to the green-white market stall")
                    .equals(remaining.replace("message." + MOD + ".roa_event.market",
                            (chinese ? "前往商业广场绿白棚摊位" : "Head to the green-and-white market stall"))), "roa_event.market route label");
            // The one changed line from the older camp batch is checked separately here.
            // Restore its original value in the temporary map before verifying the old 2,006-key digest.
            String arrival = "message." + MOD + ".camp_ruijerd.village_arrived_stop";
            h.assertTrue((chinese ? "已经走到米格路德村村口了。" : "You have reached the entrance of Migurd Village.")
                    .equals(remaining.replace(arrival, chinese ? "已抵达受瑞杰路德关照的聚落入口，本段引路结束。"
                            : "Reached the entrance of the settlement sheltering Ruijerd. Waypoint guidance has ended.")),
                    locale.getKey() + " village arrival text");
            // Approved bilingual batches for the journey are independent of the old
            // seals below. Pin both the complete key set and the complete text of this delta.
            // Check the new, HUD-only waiting hint independently of the original 157 entries.
            h.assertTrue((chinese ? "等队里其他人歇好，再一同去村口道别。" : "Wait for the party to finish resting")
                    .equals(remaining.remove("hint." + MOD + ".migurd.wait_rest")),
                    locale.getKey() + " village rest waiting hint");
            // The approved roadside and village exchanges add 22 keys. Check every
            // spelling and both final blade replies before comparing the old, unchanged seals.
            h.assertTrue((chinese ? "他们正要回营地，稍后去第一堆火那边找他们。"
                    : "They're heading back to camp. Look for them by the first campfire.")
                    .equals(remaining.remove("message." + MOD + ".camp_ruijerd.back_to_camp")),
                    locale.getKey() + " returning companions hint");
            var exchanges = new TreeMap<String, String>();
            for (String route : List.of("camp_ruijerd.road_talk", "journey.road.scout", "journey.road.camp",
                    "journey.road.pass", "migurd.companion")) {
                for (String who : List.of("ruijerd", "eris")) for (int n = 1; n <= 2; n++) {
                    String key = "dialogue." + MOD + "." + route + "." + who + "." + n;
                    h.assertTrue(remaining.containsKey(key), locale.getKey() + " missing " + key);
                    exchanges.put(key, remaining.remove(key));
                }
            }
            for (String key : List.of("dialogue." + MOD + ".journey.road.choice.continue",
                    "message." + MOD + ".camp_ruijerd.companion_lesson")) {
                h.assertTrue(remaining.containsKey(key), locale.getKey() + " missing " + key);
                exchanges.put(key, remaining.remove(key));
            }
            String blade = "dialogue." + MOD + ".migurd.farewell.blade_already_claimed";
            h.assertTrue(remaining.containsKey(blade), locale.getKey() + " missing blade reply");
            exchanges.put(blade, remaining.get(blade));
            h.assertTrue(exchanges.size() == 23 && indexDigest(exchanges).equals(chinese
                    ? "725d33c2f4a851f96ba4003fd37ea8ffb6d4d9644936adc6025a9d8f206eecf7"
                    : "2294d65dbffc662aaa02bbc9e0f3971751070aef08437fa816b9e197de0a5c22"),
                    locale.getKey() + " changed a reviewed companion line, choice or lesson hint");
            if (chinese) remaining.put(blade, "那把旧短弯刀已经交给你啦，路上仔细收好，一路平安。");
            var journey = new TreeMap<String,String>();
            var vocabulary = Set.of("migurd","journey","crater","rikarisu","journey_camp","rikarisu_pass",
                    "migurd_village","migurd_villager_girl","rowin_migurdia","rokus_migurdia","rokari_migurdia",
                    "rikarisu_guard_snake","rikarisu_guard_boar","rowin_curved_blade","migurd_gate_spear",
                    "rokus_walking_cane");
            for (var key : List.copyOf(remaining.keySet())) {
                var parts = key.split("[.]",4);
                if (parts.length < 3 || !parts[1].equals(MOD)) continue;
                if (vocabulary.contains(parts[2]) || key.startsWith("dialogue." + MOD + ".roxy.migurd_reply_")
                        || key.equals("dialogue." + MOD + ".roxy.choice.tell_migurd_parents")
                        || key.equals("dialogue." + MOD + ".roxy.choice.skip_migurd_parents"))
                    journey.put(key,remaining.remove(key));
            }
            h.assertTrue(journey.size()==157 && indexDigest(journey).equals(chinese
                    ? "5c93da1d64c97c9148bcd03d1e6b47ca6b3aeef7d9ac21d816b88c24212c51fe"
                    : "04c164f5dceedd3d9c6a9a17a79eb985f73797c56f9c3749976fc743e5eff280"),
                    locale.getKey() + " changed a pinned journey name, line, choice or diary entry");
            var foldFailure = remaining.remove("message." + MOD + ".folding_ladder.cannot_fold");
            h.assertTrue((chinese ? "这节攀梯现在收不回来。" : "This ladder section can't be folded back right now.").equals(foldFailure),
                    locale.getKey() + " ladder recovery message changed");
            var underwater = remaining.remove("message." + MOD + ".folding_ladder.underwater");
            h.assertTrue((chinese ? "这节攀梯泡在水里，先把水排掉再收。"
                    : "This ladder section is underwater. Clear the water first.").equals(underwater),
                    locale.getKey() + " underwater ladder recovery message changed");
            var survey = new TreeMap<String, String>();
            for (var key : List.copyOf(remaining.keySet())) {
                if (key.startsWith("tooltip." + MOD + ".island.") || key.equals("block." + MOD + ".island_relief")
                        || key.equals("block." + MOD + ".commemorative_mine_lamp")
                        || Set.of("completed", "first_completed", "pending", "claimed", "selected", "pending_short")
                            .stream().anyMatch(s -> key.equals("message." + MOD + ".island_discovery." + s)))
                    survey.put(key, remaining.remove(key));
            }
            h.assertTrue(survey.size() == 44 && indexDigest(survey).equals(chinese
                    ? "986f260f3ef4e864b9d293339fc259b7ed744e8f22c4f7d5ed0255a4f427bffd"
                    : "6f6454f54589a321773cba2ba45c9e7c1fe026a2474a509559d73bc8fbde5da4"), "Approved completion terms and 256 island names");
            h.assertValueEqual(remaining.size(), 2011, "Exactly five Treant " + locale.getKey() + " values");
            for (var entry : WORDS.entrySet()) {
                String expected = chinese ? entry.getValue().chinese() : entry.getValue().english();
                h.assertTrue(expected.equals(remaining.remove(entry.getKey())),
                        locale.getKey() + " approved name/subtitle differs: " + entry.getKey());
            }
            h.assertTrue(remaining.size() == 2006 && indexDigest(remaining).equals(locale.getValue()),
                    locale.getKey() + " changed an approved translation or added an extra key");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void stoneTreantLootSelectsOneWoodKindAndHasNoSpawnEgg(GameTestHelper h) throws Exception {
        var type = ModContent.STONE_TREANT.get();
        h.assertTrue(SpawnEggItem.byId(type) == null && !BuiltInRegistries.ITEM.containsKey(id("stone_treant_spawn_egg")),
                "Stone Treant must have no registered spawn egg");
        h.assertTrue(BuiltInRegistries.ITEM.stream().noneMatch(item ->
                        item instanceof SpawnEggItem egg && egg.getType(new ItemStack(egg)) == type),
                "No differently named item may provide the Stone Treant egg");

        var expected = JsonParser.parseString("""
                {"type":"minecraft:entity","pools":[{"rolls":1,"entries":[
                  {"type":"minecraft:alternatives","children":[
                    {"type":"minecraft:item","name":"jobless_reincarnation:treant_wet_wood","conditions":[
                      {"condition":"minecraft:damage_source_properties","predicate":{"direct_entity":{"type":"jobless_reincarnation:water_bolt"}}}]},
                    {"type":"minecraft:item","name":"jobless_reincarnation:treant_dry_wood"}
                  ]}
                ],"functions":[{"function":"minecraft:set_count","count":{"type":"minecraft:uniform","min":1,"max":2}}]}],
                "random_sequence":"jobless_reincarnation:entities/stone_treant"}
                """).getAsJsonObject();
        Path folder = own(LOOT);
        var files = new TreeMap<String, String>();
        try (var paths = Files.walk(folder)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                files.put(relative(folder, path), fileDigest(path));
            }
        }
        h.assertTrue("8011fe1502306153321cf6ec60c380fd2080490db8d0c606cec17e8c37ee0798".equals(
                    files.remove("blocks/island_relief.json"))
                && "c1c6d2022c9c5c247cc7fb8c3ae56db35793158292198df5d1a3004af4c073a2".equals(
                    files.remove("blocks/commemorative_mine_lamp.json")), "Only two known keepsake tables");
        h.assertTrue("a9c8e20c7b7168eb81eff0cb857ca7d10a6b852e01a47bb40039068e80c8b400".equals(
                files.remove("entities/pax_coyote.json")), "Wild coyotes drop only hide and raw meat");
        h.assertTrue("facb801e91782fc6f4632ae1caf51d76ad240d69ff981223a34deb7b1a252cb4".equals(
                files.remove("entities/great_tortoise.json")), "Unapproved great_tortoise drops");
        h.assertTrue("eaba9556d9f606a8d4b8a771cac9b4198e4a57f98fc45d4f7cdac861e5a54cce".equals(
                files.remove("entities/great_tortoise_adult.json")), "Unapproved great_tortoise_adult drops");
        h.assertTrue("b1e34c297f913608949b0c71ec297ea372eb412d2c75a7145be6e71a7ab27f63".equals(
                files.remove("entities/acid_wolf.json")), "Unapproved acid_wolf drops");
        var pass = new TreeMap<String,String>();
        for (String id : List.of("black_iron_bricks", "cracked_black_iron_bricks",
                "black_iron_pillar", "black_iron_lit_window")) {
            var table = "blocks/" + id + ".json";
            h.assertTrue(files.containsKey(table), "Missing " + table);
            pass.put(table, files.remove(table));
        }
        h.assertValueEqual(indexDigest(pass), "ef15ffeb3e9c575b44ce2e7bc284b11dba780b64f7f4ef719fbbab23aa72f3bc",
                "Exactly the four approved Rikarisu self drops");
        var wood = new TreeMap<String,String>();
        for (String species : List.of("windbent", "stonebark"))
            for (String product : List.of("door","trapdoor","button","fence_gate","pressure_plate")) {
                var name = "blocks/" + species + "_" + product + ".json";
                h.assertTrue(files.containsKey(name), "Missing wood loot " + name);
                wood.put(name, files.remove(name));
            }
        h.assertValueEqual(indexDigest(wood), "b25c2141a8bc289fcf83f3b98c0314b80d8e83d299a15185aa4f82bc23d9b136", "Two complete wood families");
        h.assertValueEqual(files.replace("blocks/drying_rack.json", "27dbd9b364db7129cb99a82a7b522f86f322430736f429d33813b1435ef1cd23"),
                "ee0ae86e9e0de0c69522e5859799b05d00932f33151f48baf4d2c5834ebdc5d1", "Drying racks return only real inserted wood");
        h.assertTrue(files.remove(TABLE) != null && files.size() == 69 && indexDigest(files).equals(OLD_LOOT_INDEX),
                "Keep the v63 chests, T4 paths and other loot unchanged");
        h.assertTrue(expected.equals(json(folder.resolve(TABLE))), "Mod data must roll only one stack of one or two pieces");
        var active = h.getLevel().getServer().getResourceManager().getResource(id("loot_table/" + TABLE)).orElseThrow();
        try (var reader = active.openAsReader()) {
            h.assertTrue(expected.equals(JsonParser.parseReader(reader)), "The active data pack must load the same wood table");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void playerAndLootingKillsDropOnlyOneOrTwoDryWood(GameTestHelper h) {
        FakePlayer player = player(h);
        killAndCheck(h, "plain player kill", player, target ->
                h.assertTrue(target.hurt(target.damageSources().playerAttack(player), 100), "Player damage was rejected"));

        var looting = h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.LOOTING);
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.enchant(looting, 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, sword);
        h.assertValueEqual(player.getMainHandItem().getEnchantmentLevel(looting), 3, "Real Looting III main hand");
        killAndCheck(h, "Looting III player kill", player, target ->
                h.assertTrue(target.hurt(target.damageSources().playerAttack(player), 100), "Looting attack was rejected"));
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void onlyAFatalDirectWaterBoltSelectsWetWood(GameTestHelper h) {
        FakePlayer caster = player(h);
        killAndCheck(h, "fireball on a burning treant", caster, target -> {
            target.setHealth(1);
            target.igniteForSeconds(3);
            h.assertTrue(target.isOnFire(), "Burning control must be present before the fatal hit");
            var shot = new FireBallProjectile(h.getLevel(), caster);
            shot.setPower(5, 3);
            hitWithProjectile(h, target, shot);
        });
        killAndCheck(h, "fatal first water impact", caster, true, target -> {
            target.setHealth(1);
            hitWithProjectile(h, target, new WaterBolt(h.getLevel(), caster));
        });
        killAndCheck(h, "sword after a nonlethal water bolt", caster, target -> {
            hitWithProjectile(h, target, new WaterBolt(h.getLevel(), caster));
            h.assertTrue(target.isAlive() && IcicleWet.contact(target, caster.getUUID()), "Water control");
            target.invulnerableTime = 0;
            h.assertTrue(target.hurt(target.damageSources().playerAttack(caster), 100), "Sword contact");
        });
        killAndCheck(h, "water bolt on a freshly wetted treant", caster, true, target -> {
            float full = target.getHealth();
            hitWithProjectile(h, target, new WaterBolt(h.getLevel(), caster));
            h.assertTrue(target.isAlive() && target.getHealth() < full && IcicleWet.contact(target, caster.getUUID()),
                    "First native water hit must hurt and leave water contact");
            target.invulnerableTime = 0; // Both controlled hits happen in the same GameTest tick.
            target.setHealth(1);
            hitWithProjectile(h, target, new WaterBolt(h.getLevel(), caster));
        });
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void nonPlayerDeathsDropOnlyDryWood(GameTestHelper h) {
        var level = h.getLevel();
        var attacker = EntityType.HUSK.create(level);
        h.assertTrue(attacker != null, "Could not construct the non-player attacker");
        killAndCheck(h, "unassisted mob attack", null, target ->
                h.assertTrue(target.hurt(level.damageSources().mobAttack(attacker), 100), "Mob attack was rejected"));
        killAndCheck(h, "unassisted environmental drowning damage", null, target ->
                h.assertTrue(target.hurt(level.damageSources().drown(), 100), "Drowning damage was rejected"));
        h.succeed();
    }

    private static void killAndCheck(GameTestHelper h, String label, FakePlayer attacker,
                                     Consumer<StoneTreantEntity> defeat) {
        killAndCheck(h,label,attacker,false,defeat);
    }

    private static void killAndCheck(GameTestHelper h, String label, FakePlayer attacker, boolean wet,
                                     Consumer<StoneTreantEntity> defeat) {
        var level = h.getLevel();
        h.assertTrue(level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT), "Fixture requires the normal mob loot rule");
        for (int dx = -3; dx <= 0; dx++) {
            BlockPos space = FEET.offset(dx, 0, 0);
            h.setBlock(space, Blocks.AIR);
            h.setBlock(space.above(), Blocks.AIR);
        }
        h.setBlock(FEET.below(), Blocks.STONE);
        var mob = ModContent.STONE_TREANT.get().create(level);
        h.assertTrue(mob != null, "Registered Stone Treant must be constructible");
        mob.setNoAi(true);
        mob.setNoGravity(true);
        mob.setPos(Vec3.atBottomCenterOf(h.absolutePos(FEET)));
        var area = new AABB(h.absolutePos(FEET)).inflate(3);
        Set<UUID> existingDrops = entityIds(level.getEntitiesOfClass(ItemEntity.class, area));
        Set<UUID> existingXp = entityIds(level.getEntitiesOfClass(ExperienceOrb.class, area));
        var inventory = new ArrayList<ItemStack>();
        if (attacker != null) {
            for (int slot = 0; slot < attacker.getInventory().getContainerSize(); slot++) {
                inventory.add(attacker.getInventory().getItem(slot).copy());
            }
        }
        try {
            h.assertTrue(level.addFreshEntity(mob), "Fixture treant must be present in the test world");
            h.assertTrue(mob.getLootTable().location().equals(id("entities/stone_treant"))
                            && level.getServer().reloadableRegistries().getLootTable(mob.getLootTable()) != LootTable.EMPTY,
                    "The native entity must use its loaded registered loot table");
            defeat.accept(mob);
            h.assertTrue(mob.isDeadOrDying() && mob.getHealth() == 0, label + " did not defeat the registered entity");
            var expectedWood = DemonSupplies.get(wet ? "treant_wet_wood" : "treant_dry_wood");
            var drops = level.getEntitiesOfClass(ItemEntity.class, area, e -> !existingDrops.contains(e.getUUID()));
            int quantity = 0;
            for (var drop : drops) {
                h.assertTrue(ItemStack.isSameItemSameComponents(drop.getItem(), new ItemStack(expectedWood)),
                        label + " produced an unexpected item or component: " + drop.getItem());
                quantity += drop.getItem().getCount();
            }
            h.assertTrue(quantity >= 1 && quantity <= 2, label + " must emit one or two wood, got " + quantity);
            int experience = 0;
            for (var orb : level.getEntitiesOfClass(ExperienceOrb.class, area, e -> !existingXp.contains(e.getUUID()))) {
                var receipt = orb.saveWithoutId(new net.minecraft.nbt.CompoundTag());
                experience += orb.getValue() * receipt.getInt("Count");
            }
            h.assertValueEqual(experience, attacker == null ? 0 : 5,
                    label + " must follow vanilla player credit even when experience orbs merge");
            for (int slot = 0; slot < inventory.size(); slot++) {
                h.assertTrue(ItemStack.matches(inventory.get(slot), attacker.getInventory().getItem(slot)),
                        label + " gave an extra item directly to the attacker");
            }
        } finally {
            mob.discard();
            level.getEntitiesOfClass(ItemEntity.class, area, e -> !existingDrops.contains(e.getUUID())).forEach(Entity::discard);
            level.getEntitiesOfClass(ExperienceOrb.class, area, e -> !existingXp.contains(e.getUUID())).forEach(Entity::discard);
        }
    }

    private static void hitWithProjectile(GameTestHelper h, StoneTreantEntity target, Projectile projectile) {
        projectile.setPos(target.getBoundingBox().getCenter().add(-2.5, 0, 0));
        projectile.setDeltaMovement(3, 0, 0);
        h.assertTrue(h.getLevel().addFreshEntity(projectile), "Fixture projectile must enter the world");
        try {
            projectile.tick();
            h.assertTrue(projectile.isRemoved(), "Native swept projectile did not resolve on the fixture");
        } finally {
            projectile.discard();
        }
    }

    private static FakePlayer player(GameTestHelper h) {
        var player = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "TreantLootQA"));
        player.setPos(h.absoluteVec(new Vec3(2.5, 2, 6.5)));
        return player;
    }

    private static Set<UUID> entityIds(List<? extends Entity> entities) {
        var ids = new HashSet<UUID>();
        for (Entity entity : entities) ids.add(entity.getUUID());
        return ids;
    }

    private static Map<String, String> language(GameTestHelper h, Path path) throws IOException {
        var rows = new TreeMap<String, String>();
        try (var reader = new JsonReader(Files.newBufferedReader(path, StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                h.assertTrue(reader.peek() == JsonToken.STRING, "Language value must be a string: " + key);
                h.assertTrue(rows.putIfAbsent(key, reader.nextString()) == null, "Duplicate language key " + key);
            }
            reader.endObject();
            h.assertTrue(reader.peek() == JsonToken.END_DOCUMENT, "Unexpected trailing language content");
        }
        return rows;
    }

    private static String indexDigest(Map<String, String> entries) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        for (var entry : new TreeMap<>(entries).entrySet()) {
            sha.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            sha.update(entry.getValue().getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static String fileDigest(Path path) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(path), sha)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static JsonObject json(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String relative(Path base, Path entry) {
        return base.relativize(entry).toString().replace('\\', '/');
    }

    private static Path own(String name) {
        return ModList.get().getModFileById(MOD).getFile().findResource(name);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD, path);
    }

    private StoneTreantResourcesGameTests() {}
}
