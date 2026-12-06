package dev.joblessreincarnation.npc;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Development command for trying the passers-by: {@code /jr_townsfolk place <role> <look> [radius] [slot]},
 * {@code list [range]} and {@code check [range]}. Registered only in a development run, or when the JVM is started
 * with {@code -Djobless_reincarnation.devCommands=true}; never in a player's normal game. Operators can always use
 * {@code /summon jobless_reincarnation:townsfolk ~ ~ ~ {JR_Townsfolk:{role:"woman",variant:"b"}}} instead.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class TownsfolkCommands {
    public static final String PROPERTY = "jobless_reincarnation.devCommands";
    /** Placed by this command, so no template slot can collide with it. */
    public static final String DEV_SETTLEMENT = "dev";
    private static final int DEFAULT_RANGE = 64, MAX_RANGE = 256, MAX_LINES = 20;
    private static final DynamicCommandExceptionType UNKNOWN_ROLE = new DynamicCommandExceptionType(
            role -> Component.literal("Unknown role " + role + "; use child, man, woman or guard_traveler"));
    private static final DynamicCommandExceptionType UNKNOWN_LOOK = new DynamicCommandExceptionType(
            look -> Component.literal("Unknown look " + look + "; use a or b"));
    private static final SimpleCommandExceptionType NOT_PLACED = new SimpleCommandExceptionType(
            Component.literal("The passer-by could not be added here"));

    public static boolean enabled() { return !FMLEnvironment.production || Boolean.getBoolean(PROPERTY); }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!enabled()) return;
        List<String> roles = Arrays.stream(TownsfolkEntity.Role.values()).map(TownsfolkEntity.Role::id).toList();
        List<String> looks = Arrays.stream(TownsfolkEntity.Variant.values()).map(TownsfolkEntity.Variant::id).toList();
        event.getDispatcher().register(Commands.literal("jr_townsfolk").requires(source -> source.hasPermission(2))
                .then(Commands.literal("place").then(Commands.argument("role", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(roles, builder))
                        .then(Commands.argument("look", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(looks, builder))
                                .executes(context -> place(context, -1, ""))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(0, TownsfolkEntity.MAX_HOME_RADIUS))
                                        .executes(context -> place(context, IntegerArgumentType.getInteger(context, "radius"), ""))
                                        .then(Commands.argument("slot", StringArgumentType.word())
                                                .executes(context -> place(context, IntegerArgumentType.getInteger(context, "radius"),
                                                        StringArgumentType.getString(context, "slot"))))))))
                .then(Commands.literal("list").executes(context -> list(context, DEFAULT_RANGE))
                        .then(Commands.argument("range", IntegerArgumentType.integer(1, MAX_RANGE))
                                .executes(context -> list(context, IntegerArgumentType.getInteger(context, "range")))))
                .then(Commands.literal("check").executes(context -> check(context, DEFAULT_RANGE))
                        .then(Commands.argument("range", IntegerArgumentType.integer(1, MAX_RANGE))
                                .executes(context -> check(context, IntegerArgumentType.getInteger(context, "range"))))));
    }

    private static int place(CommandContext<CommandSourceStack> context, int radius, String slot) throws CommandSyntaxException {
        String roleId = StringArgumentType.getString(context, "role"), lookId = StringArgumentType.getString(context, "look");
        TownsfolkEntity.Role role = TownsfolkEntity.Role.byId(roleId.toLowerCase(Locale.ROOT));
        if (role == null) throw UNKNOWN_ROLE.create(roleId);
        TownsfolkEntity.Variant look = TownsfolkEntity.Variant.byId(lookId.toLowerCase(Locale.ROOT));
        if (look == null) throw UNKNOWN_LOOK.create(lookId);
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        TownsfolkEntity entity = ModContent.TOWNSFOLK.get().create(level);
        if (entity == null) throw NOT_PLACED.create();
        entity.setLook(role, look);
        entity.setPlacement(DEV_SETTLEMENT, slot, radius);
        Vec3 at = source.getPosition();
        entity.moveTo(at.x, at.y, at.z, source.getRotation().y, 0.0F);
        entity.setYHeadRot(entity.getYRot());
        entity.setYBodyRot(entity.getYRot());
        if (!level.addFreshEntity(entity)) throw NOT_PLACED.create();
        source.sendSuccess(() -> Component.literal("Placed " + entity.describe() + " (home is set once it stands)"), true);
        return 1;
    }

    private static List<TownsfolkEntity> around(CommandSourceStack source, int range) {
        Vec3 at = source.getPosition();
        List<TownsfolkEntity> found = new ArrayList<>(source.getLevel().getEntitiesOfClass(TownsfolkEntity.class,
                new AABB(at, at).inflate(range), entity -> entity.isAlive()));
        found.sort(Comparator.comparingDouble(entity -> entity.distanceToSqr(at)));
        return found;
    }

    private static int list(CommandContext<CommandSourceStack> context, int range) {
        CommandSourceStack source = context.getSource();
        List<TownsfolkEntity> found = around(source, range);
        source.sendSuccess(() -> Component.literal(found.size() + " passers-by within " + range + " blocks"), false);
        for (TownsfolkEntity entity : found.subList(0, Math.min(found.size(), MAX_LINES))) {
            String line = String.format(Locale.ROOT, "%s at %s%s", entity.describe(), entity.blockPosition().toShortString(),
                    entity.home() != null && !entity.insideHome(entity.position(), 0.75) ? " [away from home]" : "");
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return found.size();
    }

    /** Problems a template author or tester should look at: no home yet, away from home, home in a zone, duplicates. */
    private static int check(CommandContext<CommandSourceStack> context, int range) {
        CommandSourceStack source = context.getSource();
        List<TownsfolkEntity> found = around(source, range);
        TownsfolkBounds.Zones zones = TownsfolkBounds.zones(source.getLevel());
        List<String> problems = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            TownsfolkEntity entity = found.get(index);
            if (entity.home() == null) problems.add("no home yet: " + entity.describe() + " at " + entity.blockPosition().toShortString());
            else {
                if (!entity.insideHome(entity.position(), 0.75)) problems.add("away from home: " + entity.describe() + " at " + entity.blockPosition().toShortString());
                if (zones.excluded(entity.home())) problems.add("home in an exclusion zone: " + entity.describe());
            }
            for (int other = index + 1; other < found.size(); other++)
                if (entity.sameSlot(found.get(other))) problems.add("duplicate slot: " + entity.describe());
        }
        source.sendSuccess(() -> Component.literal(found.size() + " passers-by within " + range + " blocks, " + problems.size() + " problems"), false);
        for (String line : problems.subList(0, Math.min(problems.size(), MAX_LINES))) source.sendSuccess(() -> Component.literal(line), false);
        return problems.size();
    }

    private TownsfolkCommands() {}
}
