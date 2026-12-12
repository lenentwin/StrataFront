package dev.stratafront.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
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
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Path file;

    AtlasPresetLibrary(Path file) {
        this.file = file;
    }

    static AtlasPresetLibrary inProfile() {
        return new AtlasPresetLibrary(FabricLoader.getInstance().getConfigDir().resolve("stratafront_wgo-presets.json"));
    }

    List<Entry> read() throws IOException {
        if (Files.notExists(file)) return List.of();
        try (var reader = Files.newBufferedReader(file)) {
            var root = JsonParser.parseReader(reader).getAsJsonObject();
            if (root.get("version").getAsInt() != 1) throw new IOException("Unsupported preset library version");
            var entries = new ArrayList<Entry>();
            for (JsonElement value : root.getAsJsonArray("presets")) {
                JsonObject item = value.getAsJsonObject();
                String name = item.get("name").getAsString();
                if (!validName(name) || contains(entries, name)) throw new IOException("Invalid or duplicate preset name");
                TerrainSettings settings = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, item.get("settings")).getOrThrow();
                entries.add(new Entry(name, settings));
            }
            return List.copyOf(entries);
        } catch (RuntimeException error) {
            throw new IOException("Invalid Stratafront preset library", error);
        }
    }

    Optional<List<Entry>> saveNew(String name, TerrainSettings settings) throws IOException {
        name = name.strip();
        if (!validName(name)) throw new IllegalArgumentException("Invalid preset name");
        List<Entry> entries = new ArrayList<>(read());
        if (contains(entries, name)) return Optional.empty();
        entries.add(new Entry(name, settings));

        var root = new JsonObject();
        root.addProperty("version", 1);
        var values = new JsonArray(entries.size());
        for (Entry entry : entries) {
            var item = new JsonObject();
            item.addProperty("name", entry.name());
            item.add("settings", TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, entry.settings()).getOrThrow());
            values.add(item);
        }
        root.add("presets", values);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "stratafront_wgo-presets-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                JSON.toJson(root, writer);
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        return Optional.of(List.copyOf(entries));
    }

    static boolean validName(String name) {
        return !name.isBlank() && name.length() <= MAX_NAME_LENGTH && name.codePoints().noneMatch(Character::isISOControl);
    }

    /** Encodes a full {@link TerrainSettings} preset into a compact shareable {@code SF1:...} clipboard string. */
    static String encodeShareCode(TerrainSettings settings) throws IOException {
        JsonElement tree = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow();
        byte[] utf8 = tree.toString().getBytes(StandardCharsets.UTF_8);
        var out = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(out)) {
            gz.write(utf8);
        }
        return "SF1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    /** Decodes a shareable {@code SF1:...} preset code back into {@link TerrainSettings}. */
    static TerrainSettings decodeShareCode(String raw) throws IOException {
        if (raw == null) throw new IOException("Empty preset code");
        String trimmed = raw.strip();
        if (!trimmed.startsWith("SF1:")) throw new IOException("Missing SF1: prefix");
        try {
            byte[] compressed = Base64.getUrlDecoder().decode(trimmed.substring(4));
            byte[] utf8;
            try (var gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                utf8 = gz.readAllBytes();
            }
            JsonElement parsed = JsonParser.parseString(new String(utf8, StandardCharsets.UTF_8));
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, parsed).getOrThrow();
        } catch (RuntimeException e) {
            throw new IOException("Invalid StrataFront preset share code", e);
        }
    }

    private static boolean contains(List<Entry> entries, String name) {
        return entries.stream().anyMatch(entry -> entry.name().equalsIgnoreCase(name));
    }

    record Entry(String name, TerrainSettings settings) {}
}
