package dev.joblessreincarnation.mixin.unload;

import java.util.List;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/** Only used by the optional 1.21.1 unload fix. Do not load a game class during transformation. */
public final class UnloadCompatibility implements IMixinConfigPlugin {
    private static final String METHOD = "scheduleUnload";
    private static final String DESCRIPTOR = "(JLnet/minecraft/server/level/ChunkHolder;)V";
    private static final String MAP = "Lit/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap;";

    private static boolean skip() {
        LogManager.getLogger("jobless_reincarnation").warn(
                "ChunkMap unload internals changed. Skipping optional stale unload guard.");
        return false;
    }

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        try {
            // ModLauncher only serves the transformed class for bytecode inspection.
            ClassNode node = MixinService.getService().getBytecodeProvider().getClassNode(target, true);
            if (node.fields.stream().noneMatch(f -> f.name.equals("pendingUnloads") && f.desc.equals(MAP)
                    && (f.access & Opcodes.ACC_STATIC) == 0)) return skip();
            for (var method : node.methods) {
                if (!METHOD.equals(method.name) || !DESCRIPTOR.equals(method.desc)
                        || (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
                for (var insn : method.instructions)
                    if (insn instanceof MethodInsnNode call && call.name.equals("getSaveSyncFuture")
                            && call.owner.equals("net/minecraft/server/level/ChunkHolder")) return true;
            }
        } catch (Exception | LinkageError unavailable) {
            // Mod loaders may not expose bytecode for a replacement implementation.
        }
        return skip();
    }

    @Override
    public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
        for (var method : node.methods) {
            if (!method.name.equals(METHOD) || !method.desc.equals(DESCRIPTOR)) continue;
            for (var insn : method.instructions)
                if (insn instanceof MethodInsnNode call && call.owner.equals(node.name)
                        && call.name.contains("jobless$dropStaleUnload")) return;
        }
        skip();
    }

    @Override public void onLoad(String name) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> selected, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
