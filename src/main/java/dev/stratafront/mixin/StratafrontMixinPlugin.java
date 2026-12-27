package dev.stratafront.mixin;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class StratafrontMixinPlugin implements IMixinConfigPlugin {
    private static final int KEY_SCAN_LIMIT = 8;

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith("LithiumWoodCollisionsMixin")
            || mixinClassName.endsWith("LithiumWoodVoxelSweeperMixin")) {
            return FabricLoader.getInstance().isModLoaded("lithium");
        }
        if (mixinClassName.endsWith("VoxySeedTerrainMixin")) {
            return FabricLoader.getInstance().isModLoaded("voxyseedgen")
                && FabricLoader.getInstance().isModLoaded("voxy");
        }
        if (mixinClassName.endsWith("SgvkLodServerMixin")) {
            return FabricLoader.getInstance().isModLoaded("sgvulkanite");
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (!mixinClassName.endsWith("SerializableChunkDataMixin")) {
            return;
        }
        patchSerializableChunkData(targetClass);
    }

    public static void patchSerializableChunkData(ClassNode targetClass) {
        int parsePatched = 0;
        int writePatched = 0;
        // Widen section "Y" NBT reads (getByteOr -> getIntOr) and writes (i2b + putByte -> StrataHeightBypass.putSectionY)
        // so chunks above Y=2032 or below Y=-2048 save and reload losslessly without signed-byte wraparound.
        for (MethodNode method : targetClass.methods) {
            if ("parse".equals(method.name)) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                        && "net/minecraft/nbt/CompoundTag".equals(call.owner)
                        && "getByteOr".equals(call.name)
                        && "(Ljava/lang/String;B)B".equals(call.desc)
                        && hasPrecedingStringKey(call, "Y", KEY_SCAN_LIMIT)) {
                        call.name = "getIntOr";
                        call.desc = "(Ljava/lang/String;I)I";
                        parsePatched++;
                    }
                }
            } else if ("write".equals(method.name) && "()Lnet/minecraft/nbt/CompoundTag;".equals(method.desc)) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                        && "net/minecraft/nbt/CompoundTag".equals(call.owner)
                        && "putByte".equals(call.name)
                        && "(Ljava/lang/String;B)V".equals(call.desc)) {
                        AbstractInsnNode prev = previousRealInsn(insn);
                        if (prev != null && prev.getOpcode() == Opcodes.I2B
                            && hasPrecedingStringKey(prev, "Y", KEY_SCAN_LIMIT)) {
                            method.instructions.remove(prev);
                            call.setOpcode(Opcodes.INVOKESTATIC);
                            call.owner = "dev/stratafront/world/StrataHeightBypass";
                            call.name = "putSectionY";
                            call.desc = "(Lnet/minecraft/nbt/CompoundTag;Ljava/lang/String;I)V";
                            call.itf = false;
                            writePatched++;
                        }
                    }
                }
            }
        }
        if (parsePatched != 1 || writePatched != 1) {
            throw new IllegalStateException(
                "Expected exactly 1 section-Y read in parse and 1 section-Y write in write of " + targetClass.name
                    + " (patched parse=" + parsePatched + ", write=" + writePatched + ")");
        }
    }

    private static AbstractInsnNode previousRealInsn(AbstractInsnNode insn) {
        AbstractInsnNode cursor = insn.getPrevious();
        while (cursor != null && cursor.getOpcode() == -1) {
            cursor = cursor.getPrevious();
        }
        return cursor;
    }

    private static boolean hasPrecedingStringKey(AbstractInsnNode anchor, String expectedKey, int maxSteps) {
        int steps = 0;
        for (AbstractInsnNode cursor = anchor.getPrevious(); cursor != null && steps < maxSteps; cursor = cursor.getPrevious()) {
            int opcode = cursor.getOpcode();
            if (opcode == -1) {
                continue;
            }
            if (cursor instanceof JumpInsnNode
                || cursor instanceof TableSwitchInsnNode
                || cursor instanceof LookupSwitchInsnNode
                || (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN)
                || opcode == Opcodes.ATHROW) {
                return false;
            }
            if (cursor instanceof MethodInsnNode priorCall
                && ("net/minecraft/nbt/CompoundTag".equals(priorCall.owner) || priorCall.desc.endsWith(")V"))) {
                return false;
            }
            if (cursor instanceof LdcInsnNode ldc && ldc.cst instanceof String key) {
                return expectedKey.equals(key);
            }
            steps++;
        }
        return false;
    }
}
