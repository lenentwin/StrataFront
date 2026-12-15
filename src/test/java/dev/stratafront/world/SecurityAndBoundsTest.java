package dev.stratafront.world;

import dev.stratafront.clutter.BiomeShowcaseArena;
import dev.stratafront.mixin.StratafrontMixinPlugin;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import static org.junit.jupiter.api.Assertions.*;

final class SecurityAndBoundsTest {
    private static final String COMPOUND_TAG = "net/minecraft/nbt/CompoundTag";
    private static final String BYPASS_OWNER = "dev/stratafront/world/StrataHeightBypass";

    @Test
    void biomeShowcaseAndCliffArenaDoNotOverlapAndPreserve15BlockMargin() {
        assertEquals(-210, TreeStudioGenerator.BIOME_SHOWCASE_Z0);
        assertEquals(-72, TreeStudioGenerator.CLIFF_ARENA_Z0);

        int biomeMinZ = TreeStudioGenerator.BIOME_SHOWCASE_Z0 + BiomeShowcaseArena.CLEAR_MIN_DZ;
        int biomeMaxZ = TreeStudioGenerator.BIOME_SHOWCASE_Z0 + BiomeShowcaseArena.CLEAR_MAX_DZ;
        int cliffMinZ = TreeStudioGenerator.CLIFF_ARENA_Z0 + TreeStudioGenerator.CLIFF_CLEAR_MIN_DZ;
        int cliffMaxZ = TreeStudioGenerator.CLIFF_ARENA_Z0 + TreeStudioGenerator.CLIFF_CLEAR_MAX_DZ;

        assertEquals(-214, biomeMinZ);
        assertEquals(-93, biomeMaxZ);
        assertEquals(-78, cliffMinZ);
        assertEquals(-30, cliffMaxZ);

        assertTrue(biomeMaxZ < cliffMinZ, "Biome showcase must stay completely north of cliff arena");
        assertTrue(cliffMinZ - biomeMaxZ >= 15,
            "Expected at least 15-block margin between biome showcase and cliff arena, got " + (cliffMinZ - biomeMaxZ));
        assertTrue(cliffMaxZ < -12, "Cliff arena must stay north of studio hub platform (z >= -12)");
        assertTrue(TreeStudioGenerator.SHRUB_SHOWCASE_Z0 - 3 > 44,
            "Shrub showcase must stay south of studio hub platform (z < 44)");
    }

    @Test
    void biomeShowcaseClearFootprintFullyContainsCampAndValidatesVerticalBounds() {
        int campMinDx = BiomeShowcaseArena.CAMP_OFFSET_X - BiomeShowcaseArena.CAMP_RADIUS;
        int campMaxDx = BiomeShowcaseArena.CAMP_OFFSET_X + BiomeShowcaseArena.CAMP_RADIUS;
        int campMinDz = BiomeShowcaseArena.CAMP_OFFSET_Z - BiomeShowcaseArena.CAMP_RADIUS;
        int campMaxDz = BiomeShowcaseArena.CAMP_OFFSET_Z + BiomeShowcaseArena.CAMP_RADIUS;

        assertTrue(campMinDx >= BiomeShowcaseArena.CLEAR_MIN_DX,
            "Camp min X (" + campMinDx + ") exceeds clear min X (" + BiomeShowcaseArena.CLEAR_MIN_DX + ")");
        assertTrue(campMaxDx <= BiomeShowcaseArena.CLEAR_MAX_DX,
            "Camp max X (" + campMaxDx + ") exceeds clear max X (" + BiomeShowcaseArena.CLEAR_MAX_DX + ")");
        assertTrue(campMinDz >= BiomeShowcaseArena.CLEAR_MIN_DZ,
            "Camp min Z (" + campMinDz + ") exceeds clear min Z (" + BiomeShowcaseArena.CLEAR_MIN_DZ + ")");
        assertTrue(campMaxDz <= BiomeShowcaseArena.CLEAR_MAX_DZ,
            "Camp max Z (" + campMaxDz + ") exceeds clear max Z (" + BiomeShowcaseArena.CLEAR_MAX_DZ + ")");

        // Vertical bounds validation: baseY >= minY + 19 && baseY + 34 <= maxY
        int minY = -64;
        int maxY = 2031;
        assertTrue(BiomeShowcaseArena.hasValidVerticalBounds(minY + 19, minY, maxY));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(minY + 18, minY, maxY));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(minY + 16, minY, maxY));
        assertTrue(BiomeShowcaseArena.hasValidVerticalBounds(maxY - 34, minY, maxY));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(maxY - 33, minY, maxY));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(0, -10, 20));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE));
        assertFalse(BiomeShowcaseArena.hasValidVerticalBounds(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE));

        // Any valid baseY also guarantees HighlandTerraceDecorator.renderCamp vertical checks pass.
        int lowestValidBaseY = minY + BiomeShowcaseArena.MIN_BASE_Y_ABOVE_MIN;
        int highestValidBaseY = maxY - BiomeShowcaseArena.CLEAR_TOP_DY;
        assertTrue(lowestValidBaseY + BiomeShowcaseArena.CAMP_OFFSET_Y - 17 >= minY + 2);
        assertTrue(highestValidBaseY + BiomeShowcaseArena.CAMP_OFFSET_Y + 22 <= maxY - 3);
    }

    @Test
    void standaloneBiomeshowcaseCommandIsRemovedFromTreeStudioGenerator() throws Exception {
        ClassNode node = readClass("/dev/stratafront/world/TreeStudioGenerator.class");
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && "biomeshowcase".equals(ldc.cst)) {
                    fail("Standalone /biomeshowcase command must not be registered in TreeStudioGenerator." + method.name);
                }
            }
        }
    }

    @Test
    void horizontalBoundsMatchSafePackedRangeAndAvoidOverflow() {
        assertEquals(7_500_000, StrataHeightBypass.PACKED_HORIZONTAL_BOUND);
        assertEquals(8_000_000, StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
        assertEquals(7_999_600, StrataHeightBypass.SPAWN_LIMIT);
        assertEquals(16_000_000.0, StrataHeightBypass.SAFE_BORDER_DIAMETER);

        int limit = StrataHeightBypass.SAFE_HORIZONTAL_LIMIT;
        assertTrue(StrataHeightBypass.withinHorizontalBounds(0, 0));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(-limit, -limit));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(limit - 1, limit - 1));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(-limit, limit - 1));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(limit - 1, -limit));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(StrataHeightBypass.SPAWN_LIMIT, StrataHeightBypass.SPAWN_LIMIT));
        assertTrue(StrataHeightBypass.withinHorizontalBounds(-StrataHeightBypass.SPAWN_LIMIT, -StrataHeightBypass.SPAWN_LIMIT));

        assertFalse(StrataHeightBypass.withinHorizontalBounds(limit, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(0, limit));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(-limit - 1, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(0, -limit - 1));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(30_000_000, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(-30_000_000, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(Integer.MIN_VALUE, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(Integer.MAX_VALUE, 0));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(0, Integer.MIN_VALUE));
        assertFalse(StrataHeightBypass.withinHorizontalBounds(0, Integer.MAX_VALUE));
    }

    @Test
    void patchSerializableChunkDataRewritesOnlySectionYAndPreservesOtherKeys() {
        ClassNode node = new ClassNode();
        node.name = "test/SyntheticSerializableChunkData";

        MethodNode parse = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
            "parse", "(Lnet/minecraft/nbt/CompoundTag;)I", null, null);
        // Unrelated getByteOr("Flags", 0) must stay untouched
        addGetByteOr(parse, "Flags");
        parse.instructions.add(new InsnNode(Opcodes.POP));
        // Section "Y" read must be widened to getIntOr
        addGetByteOr(parse, "Y");
        parse.instructions.add(new InsnNode(Opcodes.IRETURN));
        node.methods.add(parse);

        MethodNode write = new MethodNode(Opcodes.ACC_PUBLIC,
            "write", "()Lnet/minecraft/nbt/CompoundTag;", null, null);
        // Unrelated putByte("Flags", (byte) x) must stay untouched
        addPutByteWithI2b(write, "Flags", false);
        // Section "Y" write with intervening line number node must be rewritten and I2B removed
        addPutByteWithI2b(write, "Y", true);
        // Dynamic-key putByte(varKey, (byte) x) right after "Y" must stay untouched
        write.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        write.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        write.instructions.add(new VarInsnNode(Opcodes.ILOAD, 3));
        write.instructions.add(new InsnNode(Opcodes.I2B));
        write.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, COMPOUND_TAG, "putByte", "(Ljava/lang/String;B)V", false));
        write.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        write.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(write);

        StratafrontMixinPlugin.patchSerializableChunkData(node);

        List<MethodInsnNode> parseCalls = methodCalls(parse);
        assertEquals(2, parseCalls.size());
        assertEquals("getByteOr", parseCalls.get(0).name);
        assertEquals("(Ljava/lang/String;B)B", parseCalls.get(0).desc);
        assertEquals("getIntOr", parseCalls.get(1).name);
        assertEquals("(Ljava/lang/String;I)I", parseCalls.get(1).desc);

        List<MethodInsnNode> writeCalls = methodCalls(write);
        assertEquals(3, writeCalls.size());
        assertEquals("putByte", writeCalls.get(0).name);
        assertEquals(COMPOUND_TAG, writeCalls.get(0).owner);
        assertEquals(Opcodes.INVOKESTATIC, writeCalls.get(1).getOpcode());
        assertEquals(BYPASS_OWNER, writeCalls.get(1).owner);
        assertEquals("putSectionY", writeCalls.get(1).name);
        assertEquals("(Lnet/minecraft/nbt/CompoundTag;Ljava/lang/String;I)V", writeCalls.get(1).desc);
        assertEquals("putByte", writeCalls.get(2).name);
        assertEquals(COMPOUND_TAG, writeCalls.get(2).owner);

        // Exactly 2 I2B instructions remain (Flags and dynamic key); the "Y" I2B was removed.
        int i2bCount = 0;
        for (AbstractInsnNode insn = write.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() == Opcodes.I2B) i2bCount++;
        }
        assertEquals(2, i2bCount);
    }

    @Test
    void patchSerializableChunkDataFailsFastOnMissingOrDuplicateSectionYSites() {
        // 1. Missing "Y" in parse (only "Other")
        ClassNode missingParseY = syntheticChunkData("Other", "Y", true, 1, 1);
        assertThrows(IllegalStateException.class, () -> StratafrontMixinPlugin.patchSerializableChunkData(missingParseY));

        // 2. Missing "Y" in write (only "Other")
        ClassNode missingWriteY = syntheticChunkData("Y", "Other", true, 1, 1);
        assertThrows(IllegalStateException.class, () -> StratafrontMixinPlugin.patchSerializableChunkData(missingWriteY));

        // 3. Missing I2B before putByte("Y", ...)
        ClassNode missingI2b = syntheticChunkData("Y", "Y", false, 1, 1);
        assertThrows(IllegalStateException.class, () -> StratafrontMixinPlugin.patchSerializableChunkData(missingI2b));

        // 4. Duplicate "Y" read in parse
        ClassNode dupParse = syntheticChunkData("Y", "Y", true, 2, 1);
        assertThrows(IllegalStateException.class, () -> StratafrontMixinPlugin.patchSerializableChunkData(dupParse));

        // 5. Duplicate "Y" write in write
        ClassNode dupWrite = syntheticChunkData("Y", "Y", true, 1, 2);
        assertThrows(IllegalStateException.class, () -> StratafrontMixinPlugin.patchSerializableChunkData(dupWrite));
    }

    @Test
    void patchSerializableChunkDataMatchesRealMinecraft26_3Bytecode() throws Exception {
        ClassNode real = readClass("/net/minecraft/world/level/chunk/storage/SerializableChunkData.class");
        assertDoesNotThrow(() -> StratafrontMixinPlugin.patchSerializableChunkData(real));
    }

    private static ClassNode syntheticChunkData(String parseKey, String writeKey, boolean includeI2b,
                                                int parseCount, int writeCount) {
        ClassNode node = new ClassNode();
        node.name = "test/SyntheticSerializableChunkData";

        MethodNode parse = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
            "parse", "(Lnet/minecraft/nbt/CompoundTag;)I", null, null);
        for (int i = 0; i < parseCount; i++) {
            addGetByteOr(parse, parseKey);
            parse.instructions.add(new InsnNode(Opcodes.POP));
        }
        parse.instructions.add(new InsnNode(Opcodes.ICONST_0));
        parse.instructions.add(new InsnNode(Opcodes.IRETURN));
        node.methods.add(parse);

        MethodNode write = new MethodNode(Opcodes.ACC_PUBLIC,
            "write", "()Lnet/minecraft/nbt/CompoundTag;", null, null);
        for (int i = 0; i < writeCount; i++) {
            if (includeI2b) {
                addPutByteWithI2b(write, writeKey, false);
            } else {
                write.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
                write.instructions.add(new LdcInsnNode(writeKey));
                write.instructions.add(new InsnNode(Opcodes.ICONST_0));
                write.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, COMPOUND_TAG, "putByte", "(Ljava/lang/String;B)V", false));
            }
        }
        write.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        write.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(write);
        return node;
    }

    private static void addGetByteOr(MethodNode method, String key) {
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new LdcInsnNode(key));
        method.instructions.add(new InsnNode(Opcodes.ICONST_0));
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, COMPOUND_TAG, "getByteOr", "(Ljava/lang/String;B)B", false));
    }

    private static void addPutByteWithI2b(MethodNode method, String key, boolean withLineNumber) {
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        method.instructions.add(new LdcInsnNode(key));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        method.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, "test/SectionData", "y", "I"));
        method.instructions.add(new InsnNode(Opcodes.I2B));
        if (withLineNumber) {
            LabelNode label = new LabelNode();
            method.instructions.add(label);
            method.instructions.add(new LineNumberNode(42, label));
        }
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, COMPOUND_TAG, "putByte", "(Ljava/lang/String;B)V", false));
    }

    private static List<MethodInsnNode> methodCalls(MethodNode method) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                calls.add(call);
            }
        }
        return calls;
    }

    private static ClassNode readClass(String resourcePath) throws Exception {
        try (InputStream in = SecurityAndBoundsTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing class resource on test classpath: " + resourcePath);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }
}
