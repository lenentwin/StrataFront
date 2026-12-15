package dev.stratafront.client;

/**
 * Dynamic tuff-face ore texture rebasing requires the 1.21.5+ BlockStateModel API.
 * On Minecraft 1.21.4 and 1.21.1, StrataFront's 32 dedicated StrataOreBlocks provide full host-matched ores.
 */
final class TuffOreModel {
    private TuffOreModel() {}

    static void register() {
        // Intentional no-op on pre-1.21.5 BlockStateModel runtimes.
    }
}
