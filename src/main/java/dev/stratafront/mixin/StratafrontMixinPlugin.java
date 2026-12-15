package dev.stratafront.mixin;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.MappingResolver;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class StratafrontMixinPlugin implements IMixinConfigPlugin {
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
        // Resolve runtime names (named in dev, intermediary in production remapped JARs)
        MappingResolver mr = FabricLoader.getInstance().getMappingResolver();
        String compoundTag = mr.mapClassName("intermediary", "net.minecraft.class_2487").replace('.', '/');
        String getByteOr = mr.mapMethodName("intermediary", "net.minecraft.class_2487", "method_68562", "(Ljava/lang/String;B)B");
        String getIntOr = mr.mapMethodName("intermediary", "net.minecraft.class_2487", "method_68083", "(Ljava/lang/String;I)I");
        String putByte = mr.mapMethodName("intermediary", "net.minecraft.class_2487", "method_10567", "(Ljava/lang/String;B)V");
        String writeDesc = "()L" + compoundTag + ";";
        String bypassDesc = "(L" + compoundTag + ";Ljava/lang/String;I)V";

        // Widen section "Y" NBT reads (getByteOr -> getIntOr) and writes (i2b + putByte -> StrataHeightBypass.putSectionY)
        // so chunks above Y=2032 or below Y=-2048 save and reload losslessly without signed-byte wraparound.
        for (MethodNode method : targetClass.methods) {
            if ("parse".equals(method.name) || "method_61794".equals(method.name)) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                        && compoundTag.equals(call.owner)
                        && getByteOr.equals(call.name)
                        && "(Ljava/lang/String;B)B".equals(call.desc)) {
                        call.name = getIntOr;
                        call.desc = "(Ljava/lang/String;I)I";
                    }
                }
            } else if (("write".equals(method.name) || "method_12410".equals(method.name)) && writeDesc.equals(method.desc)) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                        && compoundTag.equals(call.owner)
                        && putByte.equals(call.name)
                        && "(Ljava/lang/String;B)V".equals(call.desc)) {
                        AbstractInsnNode prev = insn.getPrevious();
                        if (prev != null && prev.getOpcode() == Opcodes.I2B) {
                            method.instructions.remove(prev);
                            call.setOpcode(Opcodes.INVOKESTATIC);
                            call.owner = "dev/stratafront/world/StrataHeightBypass";
                            call.name = "putSectionY";
                            call.desc = bypassDesc;
                            call.itf = false;
                        }
                    }
                }
            }
        }
    }
}
