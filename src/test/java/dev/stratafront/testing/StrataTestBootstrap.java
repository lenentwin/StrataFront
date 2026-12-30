package dev.stratafront.testing;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.trees.WoodParts;
import dev.stratafront.wetland.WetlandBlocks;
import dev.stratafront.world.RegionalPlants;
import dev.stratafront.world.StrataOreBlocks;
import dev.stratafront.world.StrataSpecialBlocks;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Idempotent JVM-wide Minecraft and StrataFront registry bootstrap for JUnit tests.
 * Ensures every test fork sees the complete set of registered StrataFront blocks,
 * populates {@link Block#BLOCK_STATE_REGISTRY}, and restores registry frozen flags
 * in {@code finally} so test order within a shared fork never leaks partial state.
 */
public final class StrataTestBootstrap implements BeforeAllCallback {
    private static volatile boolean bootstrapped;

    public StrataTestBootstrap() {
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        ensureBootstrapped();
    }

    public static void ensureBootstrapped() {
        if (bootstrapped) {
            return;
        }
        synchronized (Bootstrap.class) {
            if (bootstrapped) {
                return;
            }
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();

            RegistryState blockState = unfreeze(BuiltInRegistries.BLOCK, true);
            RegistryState itemState = unfreeze(BuiltInRegistries.ITEM, true);
            RegistryState tabState = unfreeze(BuiltInRegistries.CREATIVE_MODE_TAB, false);
            try {
                WetlandBlocks.initialize();
                ClutterBlocks.initialize();
                StrataOreBlocks.initialize();
                StrataSpecialBlocks.initialize();
                WoodParts.initialize();
                RegionalPlants.initialize();
                registerMissingBlockStates();
            } finally {
                restore(tabState);
                restore(itemState);
                restore(blockState);
            }
            bootstrapped = true;
        }
    }

    private static void registerMissingBlockStates() {
        for (Block block : BuiltInRegistries.BLOCK) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (Block.BLOCK_STATE_REGISTRY.getId(state) == -1) {
                    Block.BLOCK_STATE_REGISTRY.add(state);
                }
            }
        }
    }

    private static RegistryState unfreeze(Object registry, boolean needsIntrusive) {
        Field frozenField = null;
        boolean wasFrozen = false;
        Field intrusiveField = null;
        Object prevIntrusive = null;
        try {
            for (Class<?> cls = registry.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
                for (Field field : cls.getDeclaredFields()) {
                    String lower = field.getName().toLowerCase(Locale.ROOT);
                    if (frozenField == null && field.getType() == boolean.class && lower.contains("frozen")) {
                        field.setAccessible(true);
                        frozenField = field;
                        wasFrozen = field.getBoolean(registry);
                        field.setBoolean(registry, false);
                    } else if (needsIntrusive && intrusiveField == null
                        && Map.class.isAssignableFrom(field.getType()) && lower.contains("intrusive")) {
                        field.setAccessible(true);
                        intrusiveField = field;
                        prevIntrusive = field.get(registry);
                        if (prevIntrusive == null) {
                            field.set(registry, new IdentityHashMap<>());
                        }
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to unfreeze registry " + registry, e);
        }
        return new RegistryState(registry, frozenField, wasFrozen, intrusiveField, prevIntrusive);
    }

    private static void restore(RegistryState state) {
        try {
            if (state.intrusiveField != null) {
                state.intrusiveField.set(state.registry, state.prevIntrusive);
            }
            if (state.frozenField != null) {
                state.frozenField.setBoolean(state.registry, state.wasFrozen);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to restore registry state for " + state.registry, e);
        }
    }

    private record RegistryState(
        Object registry,
        Field frozenField,
        boolean wasFrozen,
        Field intrusiveField,
        Object prevIntrusive
    ) {
    }
}
