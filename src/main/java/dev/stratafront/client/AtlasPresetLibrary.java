package dev.stratafront.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
import static dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.fabricmc.loader.api.FabricLoader;

final class AtlasPresetLibrary {
    static final int MAX_NAME_LENGTH = 48;
    static final int MAX_SHARE_CHARS = 65_536;
    static final int MAX_PRESET_BYTES = 512 * 1024;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Path file;
    private boolean backupWriteFailed;

    boolean backupWriteFailed() {
        return backupWriteFailed;
    }

    AtlasPresetLibrary(Path file) {
        this.file = file;
    }

    static AtlasPresetLibrary inProfile() {
        return new AtlasPresetLibrary(FabricLoader.getInstance().getConfigDir().resolve("stratafront_wgo-presets.json"));
    }

    Path backupFile() {
        return file.resolveSibling(file.getFileName().toString() + ".bak");
    }

    List<Entry> read() throws IOException {
        if (Files.notExists(file)) {
            if (Files.isRegularFile(backupFile())) {
                throw new IOException("Missing primary preset library. Restore the backup before editing.");
            }
            return List.of();
        }
        List<Entry> entries = readFrom(file);
        if (Files.exists(file) && Files.notExists(backupFile())) {
            try {
                writeAtomically(backupFile(), entries);
            } catch (IOException ignored) {
                // Best-effort seed of backup file on first valid read.
            }
        }
        return entries;
    }

    boolean canRestoreBackup() {
        Path backup = backupFile();
        if (Files.notExists(backup)) return false;
        try {
            readFrom(backup);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    List<Entry> restoreLastValid() throws IOException {
        Path backup = backupFile();
        if (Files.notExists(backup)) throw new IOException("No preset backup available");
        List<Entry> entries = readFrom(backup);
        writeAtomically(file, entries);
        return entries;
    }

    private static final long MAX_LIBRARY_BYTES = 8L * 1024L * 1024L;
    private static final int MAX_JSON_DEPTH = 32;
    private static final int MAX_DELTA_DEPTH = 16;

    private static List<Entry> readFrom(Path source) throws IOException {
        if (Files.size(source) > MAX_LIBRARY_BYTES) {
            throw new IOException("Preset library exceeds maximum size limit");
        }
        try {
            String raw = Files.readString(source, StandardCharsets.UTF_8);
            validateJsonNestingDepth(raw, MAX_JSON_DEPTH);
            var root = JsonParser.parseString(raw).getAsJsonObject();
            int version = root.get("version").getAsInt();
            if (version != 1 && version != 2) throw new IOException("Unsupported preset library version");
            var entries = new ArrayList<Entry>();
            for (JsonElement value : root.getAsJsonArray("presets")) {
                JsonObject item = value.getAsJsonObject();
                String name = item.get("name").getAsString();
                if (!validName(name) || contains(entries, name)) throw new IOException("Invalid or duplicate preset name");
                entries.add(new Entry(name, readPreset(item, version == 2 && item.has("height_tier"))));
            }
            return List.copyOf(entries);
        } catch (RuntimeException error) {
            throw new IOException("Invalid Stratafront preset library", error);
        }
    }

    Optional<List<Entry>> saveNew(String name, TerrainSettings settings, AtlasHeightTier tier) throws IOException {
        return saveNew(name, new AtlasLivingEffects(settings, false), tier);
    }

    Optional<List<Entry>> saveNew(String name, AtlasLivingEffects effects, AtlasHeightTier tier) throws IOException {
        name = name == null ? "" : name.strip();
        if (!validName(name)) throw new IllegalArgumentException("Invalid preset name");
        List<Entry> entries = new ArrayList<>(read());
        if (contains(entries, name)) return Optional.empty();
        entries.add(new Entry(name, new Preset(effects, Optional.of(tier))));
        writeWithBackup(entries);
        return Optional.of(List.copyOf(entries));
    }

    Optional<List<Entry>> rename(String currentName, String newName) throws IOException {
        String stripped = newName == null ? "" : newName.strip();
        if (!validName(stripped)) throw new IllegalArgumentException("Invalid preset name");
        List<Entry> entries = new ArrayList<>(read());
        int index = indexOf(entries, currentName);
        if (index < 0) throw new IOException("Preset not found");
        for (int i = 0; i < entries.size(); i++) {
            if (i != index && entries.get(i).name().equalsIgnoreCase(stripped)) {
                return Optional.empty();
            }
        }
        entries.set(index, new Entry(stripped, entries.get(index).preset()));
        writeWithBackup(entries);
        return Optional.of(List.copyOf(entries));
    }

    List<Entry> duplicate(String sourceName) throws IOException {
        List<Entry> entries = new ArrayList<>(read());
        int index = indexOf(entries, sourceName);
        if (index < 0) throw new IOException("Preset not found");
        Entry source = entries.get(index);
        String copyName = uniqueCopyName(entries, source.name());
        entries.add(index + 1, new Entry(copyName, source.preset()));
        writeWithBackup(entries);
        return List.copyOf(entries);
    }

    List<Entry> delete(String name) throws IOException {
        List<Entry> entries = new ArrayList<>(read());
        int index = indexOf(entries, name);
        if (index < 0) throw new IOException("Preset not found");
        entries.remove(index);
        writeWithBackup(entries);
        return List.copyOf(entries);
    }

    static String uniqueCopyName(List<Entry> entries, String baseName) {
        String stem = baseName.strip().replaceFirst("\\s+\\(\\d+\\)$", "");
        if (stem.isBlank()) stem = baseName.strip();
        for (int n = 2; n < 10_000; n++) {
            String suffix = " (" + n + ")";
            int maxStem = MAX_NAME_LENGTH - suffix.length();
            int end = Math.min(maxStem, stem.length());
            if (end > 0 && Character.isHighSurrogate(stem.charAt(end - 1))) end--;
            String prefix = stem.substring(0, end).stripTrailing();
            if (prefix.isBlank()) prefix = "Preset";
            String candidate = prefix + suffix;
            if (validName(candidate) && !contains(entries, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate unique preset copy name");
    }

    private void writeWithBackup(List<Entry> entries) throws IOException {
        writeAtomically(file, entries);
        // The primary file is already committed. Reporting a failed edit here would
        // leave stale UI entries and turn a retry into a second mutation.
        try {
            writeAtomically(backupFile(), entries);
            backupWriteFailed = false;
        } catch (IOException error) {
            backupWriteFailed = true;
            System.getLogger("StrataFront").log(System.Logger.Level.WARNING, "Could not refresh preset backup", error);
        }
    }

    private static void writeAtomically(Path target, List<Entry> entries) throws IOException {
        var root = new JsonObject();
        root.addProperty("version", 2);
        var values = new JsonArray(entries.size());
        for (Entry entry : entries) {
            var item = writePreset(entry.preset());
            item.addProperty("name", entry.name());
            values.add(item);
        }
        root.add("presets", values);
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, "stratafront_wgo-presets-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                JSON.toJson(root, writer);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static boolean validName(String name) {
        return name != null && !name.isBlank() && name.length() <= MAX_NAME_LENGTH
            && name.codePoints().noneMatch(c -> Character.isISOControl(c)
                || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
    }

    // A missing tier means a legacy preset. Preserve the active height on load,
    // including entries carried over from a version 1 library during the next save.
    record Preset(AtlasLivingEffects effects, Optional<AtlasHeightTier> heightTier) {
        TerrainSettings settings() {
            return effects.effective();
        }

        AtlasHeightTier resolveHeight(AtlasHeightTier active) {
            return heightTier.orElse(active);
        }
    }

    private static JsonObject writePreset(Preset preset) throws IOException {
        var item = new JsonObject();
        item.add("settings", TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, preset.settings()).result()
            .orElseThrow(() -> new IOException("Invalid terrain settings")));
        preset.heightTier().ifPresent(tier -> item.addProperty("height_tier", tier.dimensionPath()));
        // Older SF2/library readers use only the effective settings above. Keep this sparse:
        // a missing flag is distinct from an explicit zero, and ON is meaningful even at 7/7.
        if (preset.effects().enabled()) {
            var overlay = new JsonObject();
            var base = new JsonObject();
            for (var flag : AtlasLivingEffects.FLAGS) {
                Double value = preset.effects().base().options().get(flag.key());
                if (value != null) base.addProperty(flag.key(), value);
            }
            overlay.addProperty("enabled", true);
            overlay.add("base", base);
            // Keep the original seven-key base readable by .50. New readers can
            // now tell an inherited 1 from an identical, explicitly pinned 1.
            if (preset.effects().automaticBoulders()) overlay.addProperty("auto_local_boulders", true);
            item.add("living_effects", overlay);
        }
        return item;
    }

    private static Preset readPreset(JsonObject item, boolean requireTier) throws IOException {
        Optional<AtlasHeightTier> tier = Optional.empty();
        if (requireTier) {
            String id = item.get("height_tier").getAsString();
            AtlasHeightTier match = AtlasHeightTier.fromDimensionPath(id);
            if (!match.dimensionPath().equals(id)) throw new IOException("Unknown height tier");
            tier = Optional.of(match);
        }
        var raw = item.getAsJsonObject("settings");
        var settings = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        if (!item.has("living_effects")) return new Preset(new AtlasLivingEffects(settings, false), tier);

        var overlay = item.getAsJsonObject("living_effects");
        var saved = overlay.getAsJsonObject("base");
        if (!new JsonPrimitive(true).equals(overlay.get("enabled")) || saved == null) {
            throw new IOException("Invalid Living World effects");
        }
        var original = raw.deepCopy();
        var options = original.getAsJsonObject("world_options");
        if (options == null) throw new IOException("Missing Living World options");
        int restored = 0;
        for (var flag : AtlasLivingEffects.FLAGS) {
            options.remove(flag.key());
            if (saved.has(flag.key())) {
                options.add(flag.key(), saved.get(flag.key()));
                restored++;
            }
        }
        if (restored != saved.size()) throw new IOException("Unknown Living World effect");
        boolean legacyOff = !options.has(LOCAL_BOULDERS.key());
        if (overlay.has("auto_local_boulders")) {
            if (!new JsonPrimitive(true).equals(overlay.get("auto_local_boulders"))
                || settings.option(LOCAL_BOULDERS) != 1) {
                throw new IOException("Inconsistent automatic local boulders");
            }
            options.remove(LOCAL_BOULDERS.key());
        }
        var base = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, original).getOrThrow();
        var effects = new AtlasLivingEffects(base, true, legacyOff);
        if (!effects.effective().equals(settings)) throw new IOException("Inconsistent Living World effects");
        return new Preset(effects, tier);
    }

    static String encodeShareCode(TerrainSettings settings, AtlasHeightTier tier) throws IOException {
        return encodeShareCode(new AtlasLivingEffects(settings, false), tier);
    }

    static String encodeShareCode(AtlasLivingEffects effects, AtlasHeightTier tier) throws IOException {
        var tree = writePreset(new Preset(effects, Optional.of(tier)));
        byte[] utf8 = tree.toString().getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_PRESET_BYTES) throw new IOException("Preset exceeds byte limit");
        var out = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(out)) {
            gz.write(utf8);
        }
        String code = "SF2:" + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
        if (code.length() > MAX_SHARE_CHARS) throw new IOException("Preset code too long");
        return code;
    }

    /**
     * Compact delta-compressed share code ({@code SF13-...}) relative to the nearest built-in {@link AtlasPreset},
     * yielding ~20-120 char codes for typical worlds while staying lossless and decodable by {@link #decodeShareCode}.
     */
    static String encodeShortShareCode(TerrainSettings settings, AtlasHeightTier tier) throws IOException {
        return encodeShortShareCode(new AtlasLivingEffects(settings, false), tier);
    }

    static String encodeShortShareCode(AtlasLivingEffects effects, AtlasHeightTier tier) throws IOException {
        var fullTree = writePreset(new Preset(effects, Optional.of(tier)));
        JsonObject targetSettings = fullTree.getAsJsonObject("settings");

        AtlasPreset[] builtins = AtlasPreset.values();
        int bestBase = 0;
        JsonObject bestDelta = null;
        int bestLen = Integer.MAX_VALUE;
        for (int i = 0; i < builtins.length; i++) {
            JsonObject baseSettings = TerrainSettings.CODEC
                .encodeStart(JsonOps.INSTANCE, builtins[i].settings())
                .result()
                .orElseThrow(() -> new IOException("Invalid built-in preset"))
                .getAsJsonObject();
            JsonObject delta = computeJsonDelta(baseSettings, targetSettings);
            int len = delta.toString().length();
            if (len < bestLen) {
                bestLen = len;
                bestBase = i;
                bestDelta = delta;
            }
        }

        JsonObject compact = new JsonObject();
        compact.addProperty("b", builtins[bestBase].name());
        compact.addProperty("t", tier.dimensionPath());
        if (bestDelta != null && !bestDelta.isEmpty()) {
            compact.add("d", bestDelta);
        }
        if (fullTree.has("living_effects")) {
            compact.add("l", fullTree.get("living_effects"));
        }

        byte[] utf8 = compact.toString().getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_PRESET_BYTES) throw new IOException("Preset exceeds byte limit");
        byte[] deflated = deflateRaw(utf8);
        String code = "SF13-" + Base64.getUrlEncoder().withoutPadding().encodeToString(deflated);
        if (code.length() > MAX_SHARE_CHARS) throw new IOException("Preset code too long");
        return code;
    }

    static Preset decodeShareCode(String raw) throws IOException {
        if (raw == null) throw new IOException("Empty preset code");
        if (raw.length() > MAX_SHARE_CHARS) throw new IOException("Preset code too long");
        String trimmed = raw.strip();
        if (trimmed.startsWith("SF13-")) {
            return decodeSf13(trimmed.substring(5));
        }
        boolean legacy = trimmed.startsWith("SF1:");
        if (!legacy && !trimmed.startsWith("SF2:")) throw new IOException("Unknown share code");
        try {
            byte[] compressed = Base64.getUrlDecoder().decode(trimmed.substring(4));
            byte[] utf8;
            try (var gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                utf8 = gz.readNBytes(MAX_PRESET_BYTES + 1);
                if (utf8.length > MAX_PRESET_BYTES) throw new IOException("Preset exceeds byte limit");
            }
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(utf8)).toString();
            validateJsonNestingDepth(text, MAX_JSON_DEPTH);
            JsonElement parsed = JsonParser.parseString(text);
            if (legacy) {
                var old = new JsonObject();
                old.add("settings", parsed);
                return readPreset(old, false);
            }
            return readPreset(parsed.getAsJsonObject(), true);
        } catch (RuntimeException e) {
            throw new IOException("Invalid StrataFront preset share code", e);
        }
    }

    private static Preset decodeSf13(String payload) throws IOException {
        try {
            byte[] compressed = Base64.getUrlDecoder().decode(payload);
            byte[] utf8 = inflateRaw(compressed, MAX_PRESET_BYTES);
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(utf8)).toString();
            validateJsonNestingDepth(text, MAX_JSON_DEPTH);
            JsonObject compact = JsonParser.parseString(text).getAsJsonObject();

            AtlasPreset basePreset = resolveSf13BasePreset(compact.get("b"));
            AtlasHeightTier heightTier = resolveSf13HeightTier(compact.get("t"));

            JsonObject reconstructed = TerrainSettings.CODEC
                .encodeStart(JsonOps.INSTANCE, basePreset.settings())
                .result()
                .orElseThrow(() -> new IOException("Invalid built-in preset"))
                .getAsJsonObject()
                .deepCopy();
            if (compact.has("d")) {
                applyJsonDelta(reconstructed, compact.getAsJsonObject("d"), 0);
            }

            JsonObject item = new JsonObject();
            item.add("settings", reconstructed);
            item.addProperty("height_tier", heightTier.dimensionPath());
            if (compact.has("l")) {
                item.add("living_effects", compact.get("l"));
            }
            return readPreset(item, true);
        } catch (RuntimeException e) {
            throw new IOException("Invalid StrataFront SF13 share code", e);
        }
    }

    private static AtlasPreset resolveSf13BasePreset(JsonElement elem) throws IOException {
        if (elem == null || !elem.isJsonPrimitive()) {
            throw new IOException("Missing base preset identifier");
        }
        var prim = elem.getAsJsonPrimitive();
        if (prim.isString()) {
            String name = prim.getAsString();
            try {
                return AtlasPreset.valueOf(name);
            } catch (IllegalArgumentException e) {
                throw new IOException("Unknown base preset name: " + name, e);
            }
        }
        int baseIdx = prim.getAsInt();
        AtlasPreset[] builtins = AtlasPreset.values();
        if (baseIdx < 0 || baseIdx >= builtins.length) {
            throw new IOException("Unknown base preset index: " + baseIdx);
        }
        return builtins[baseIdx];
    }

    private static AtlasHeightTier resolveSf13HeightTier(JsonElement elem) throws IOException {
        if (elem == null || !elem.isJsonPrimitive()) {
            throw new IOException("Missing height tier identifier");
        }
        var prim = elem.getAsJsonPrimitive();
        if (prim.isString()) {
            String path = prim.getAsString();
            for (AtlasHeightTier t : AtlasHeightTier.values()) {
                if (t.dimensionPath().equals(path) || t.name().equals(path)) {
                    return t;
                }
            }
            throw new IOException("Unknown height tier id: " + path);
        }
        int tierIdx = prim.getAsInt();
        AtlasHeightTier[] tiers = AtlasHeightTier.values();
        if (tierIdx < 0 || tierIdx >= tiers.length) {
            throw new IOException("Unknown height tier index: " + tierIdx);
        }
        return tiers[tierIdx];
    }

    private static JsonObject computeJsonDelta(JsonObject base, JsonObject target) {
        JsonObject delta = new JsonObject();
        for (var entry : target.entrySet()) {
            String key = entry.getKey();
            JsonElement tv = entry.getValue();
            JsonElement bv = base.get(key);
            if (bv == null) {
                delta.add(key, tv);
            } else if (!bv.equals(tv)) {
                if (bv.isJsonObject() && tv.isJsonObject()) {
                    JsonObject sub = computeJsonDelta(bv.getAsJsonObject(), tv.getAsJsonObject());
                    if (!sub.isEmpty()) {
                        delta.add(key, sub);
                    }
                } else {
                    delta.add(key, tv);
                }
            }
        }
        for (String key : base.keySet()) {
            if (!target.has(key)) {
                delta.add(key, com.google.gson.JsonNull.INSTANCE);
            }
        }
        return delta;
    }

    private static void validateJsonNestingDepth(String text, int maxDepth) throws IOException {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                if (++depth > maxDepth) {
                    throw new IOException("JSON nesting depth exceeds limit");
                }
            } else if (c == '}' || c == ']') {
                depth = Math.max(0, depth - 1);
            }
        }
    }

    private static void applyJsonDelta(JsonObject target, JsonObject delta, int depth) throws IOException {
        if (depth > MAX_DELTA_DEPTH) {
            throw new IOException("Delta nesting depth exceeds limit");
        }
        for (var entry : delta.entrySet()) {
            String key = entry.getKey();
            JsonElement dv = entry.getValue();
            if (dv.isJsonNull()) {
                target.remove(key);
            } else if (dv.isJsonObject() && target.has(key) && target.get(key).isJsonObject()) {
                applyJsonDelta(target.getAsJsonObject(key), dv.getAsJsonObject(), depth + 1);
            } else {
                target.add(key, dv.deepCopy());
            }
        }
    }

    private static byte[] deflateRaw(byte[] input) throws IOException {
        java.util.zip.Deflater deflater = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(32, input.length / 2));
            byte[] buf = new byte[256];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                if (n <= 0) break;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static byte[] inflateRaw(byte[] compressed, int limit) throws IOException {
        java.util.zip.Inflater inflater = new java.util.zip.Inflater(true);
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limit, compressed.length * 3));
            byte[] buf = new byte[512];
            while (!inflater.finished()) {
                int n = inflater.inflate(buf);
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw new IOException("Truncated SF13 payload");
                    }
                    break;
                }
                if (out.size() + n > limit) {
                    throw new IOException("Preset exceeds byte limit");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (java.util.zip.DataFormatException e) {
            throw new IOException("Corrupt SF13 payload", e);
        } finally {
            inflater.end();
        }
    }

    private static int indexOf(List<Entry> entries, String name) {
        if (name == null) return -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private static boolean contains(List<Entry> entries, String name) {
        return indexOf(entries, name) >= 0;
    }

    record Entry(String name, Preset preset) {}
}
