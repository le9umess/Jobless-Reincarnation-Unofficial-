package dev.joblessreincarnation.client.shader;

import com.mojang.logging.LogUtils;
import dev.joblessreincarnation.JoblessReincarnation;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.function.Consumer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Which kind of shader pack is drawing the world. Iris is optional and only asked through reflection. Without it, with no
 * pack on, or when it cannot be asked, the answer is {@link Profile#NONE} and every effect keeps its vanilla drawing.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class ShaderPacks {
    public enum Profile {
        /** No pack is drawing. */
        NONE,
        /** Complementary, told by the pack's name. */
        COMPLEMENTARY,
        /** Any other pack, or one whose name cannot be read. */
        OTHER
    }

    /** What the shader mod is asked. Checks put their own in its place. */
    interface Source {
        boolean packInUse() throws ReflectiveOperationException;

        @Nullable String packName() throws ReflectiveOperationException;

        boolean shadowPass() throws ReflectiveOperationException;
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static @Nullable Detector detector;

    /** The answer for this frame; it cannot change halfway through one. */
    public static Profile profile() {
        return detector == null ? Profile.NONE : detector.profile;
    }

    public static boolean active() {
        return profile() != Profile.NONE;
    }

    /**
     * Whether the shadow map is being drawn right now. A pack draws entities, block entities and the terrain layers a second
     * time for it, and the terrain layers bring their {@code RenderLevelStageEvent} stages along.
     */
    public static boolean shadowPass() {
        return detector != null && detector.shadowPass();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private static void beforeFrame(RenderFrameEvent.Pre event) {
        if (detector == null) detector = new Detector(find(), ShaderPacks::warn);
        detector.frame();
    }

    static void use(@Nullable Detector replacement) {
        detector = replacement;
    }

    private static void warn(Throwable failure) {
        LOGGER.warn("Could not ask Iris about the shader pack; effects fall back for the rest of this session", failure);
    }

    private static @Nullable Source find() {
        if (!ModList.get().isLoaded("iris")) return null;
        try {
            return new Iris();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    static final class Detector {
        private final Consumer<Throwable> warn;
        private @Nullable Source source;
        private boolean nameless;
        private Profile profile = Profile.NONE;

        Detector(@Nullable Source source, Consumer<Throwable> warn) {
            this.source = source;
            this.warn = warn;
        }

        void frame() {
            profile = look();
        }

        private Profile look() {
            if (source == null) return Profile.NONE;
            try {
                if (!source.packInUse()) return Profile.NONE;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                giveUp(failure);
                return Profile.NONE;
            }
            if (nameless) return Profile.OTHER;
            try {
                String name = source.packName();
                return name != null && name.toLowerCase(Locale.ROOT).contains("complementary") ? Profile.COMPLEMENTARY : Profile.OTHER;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                nameless = true;
                warn.accept(failure);
                return Profile.OTHER;
            }
        }

        boolean shadowPass() {
            if (source == null) return false;
            try {
                return source.shadowPass();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                giveUp(failure);
                return false;
            }
        }

        /** One report, then never asked again: a failing call every frame would cost more than the effects do. */
        private void giveUp(Throwable failure) {
            source = null;
            if (!nameless) warn.accept(failure);
        }
    }

    private static final class Iris implements Source {
        private final Object api;
        private final Method packInUse, shadowPass, packName;

        Iris() throws ReflectiveOperationException {
            ClassLoader loader = ShaderPacks.class.getClassLoader();
            Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi", true, loader);
            api = type.getMethod("getInstance").invoke(null);
            packInUse = type.getMethod("isShaderPackInUse");
            shadowPass = type.getMethod("isRenderingShadowPass");
            packName = packNameGetter(loader);
        }

        /** The name is not part of the public API, so losing it only costs the pack-specific drawing. */
        private static @Nullable Method packNameGetter(ClassLoader loader) {
            try {
                return Class.forName("net.irisshaders.iris.Iris", false, loader).getMethod("getCurrentPackName");
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }

        @Override public boolean packInUse() throws ReflectiveOperationException {
            return (boolean) packInUse.invoke(api);
        }

        @Override public String packName() throws ReflectiveOperationException {
            if (packName == null) throw new NoSuchMethodException("Iris.getCurrentPackName");
            return (String) packName.invoke(null);
        }

        @Override public boolean shadowPass() throws ReflectiveOperationException {
            return (boolean) shadowPass.invoke(api);
        }
    }

    private ShaderPacks() {}
}
