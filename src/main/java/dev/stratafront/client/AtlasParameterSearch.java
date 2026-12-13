package dev.stratafront.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.stratafront.terrain.BiomeKind;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;

/**
 * Bilingual (English + Russian) search index and responsive layout calculator for Atlas settings.
 * Pure Java so both matching and screen-size layout bounds are verified in headless JUnit tests.
 */
final class AtlasParameterSearch {
    static final int MARGIN = 12;
    static final int MAP_TOP = 103;
    static final int ROW_HEIGHT = 19;
    static final int SEARCH_HEIGHT = 16;
    static final int VALIDATION_HEIGHT = 16;

    record FieldKey(AtlasParameter parameter, BiomeKind biome) {}

    /** Match the visible tab/row order; the same parameter in two biomes is two distinct drafts. */
    static final Comparator<FieldKey> FIELD_ORDER = Comparator
        .comparing((FieldKey key) -> key.parameter().tab())
        .thenComparing(FieldKey::parameter)
        .thenComparing(FieldKey::biome, Comparator.nullsFirst(Comparator.naturalOrder()));

    static FieldKey nextInvalid(NavigableSet<FieldKey> invalid, FieldKey previous) {
        if (invalid.isEmpty()) return null;
        FieldKey following = previous == null ? null : invalid.higher(previous);
        return following != null ? following : invalid.first();
    }

    private static final List<Indexed> INDEX = buildIndex();

    private AtlasParameterSearch() {}

    record EditorLayout(
        int panelWidth,
        int panelX,
        int mapWidth,
        int mapHeight,
        int controlsX,
        int controlsWidth,
        int searchY,
        int searchHeight,
        int biomeRowY,
        int fieldsStartY,
        int rowHeight,
        int fit,
        int pagerY,
        int footerY
    ) {
        int validationY() {
            return footerY - VALIDATION_HEIGHT - 2;
        }
    }

    record ButtonSlot(int x, int width) {}

    record LayerBarLayout(boolean compact, List<ButtonSlot> slots) {}

    record MapFooterLayout(
        ButtonSlot center,
        ButtonSlot measure,
        ButtonSlot copy,
        ButtonSlot compare,
        ButtonSlot cancel,
        boolean compact
    ) {}

    static LayerBarLayout computeLayerBar(int startX, int mapWidth, int layerCount) {
        if (layerCount <= 0) return new LayerBarLayout(false, List.of());
        if (mapWidth < 390) {
            int navW = 20;
            int gap = 2;
            int midW = Math.max(24, mapWidth - navW * 2 - gap * 2);
            return new LayerBarLayout(true, List.of(
                new ButtonSlot(startX, navW),
                new ButtonSlot(startX + navW + gap, midW),
                new ButtonSlot(startX + navW + gap + midW + gap, navW)
            ));
        }
        int gap = 2;
        int area = mapWidth - (layerCount - 1) * gap;
        List<ButtonSlot> slots = new ArrayList<>(layerCount);
        for (int i = 0; i < layerCount; i++) {
            int x = startX + i * gap + i * area / layerCount;
            int w = (i + 1) * area / layerCount - i * area / layerCount;
            slots.add(new ButtonSlot(x, w));
        }
        return new LayerBarLayout(false, List.copyOf(slots));
    }

    static MapFooterLayout computeMapFooter(int startX, int mapWidth) {
        boolean compact = mapWidth < 280;
        int gap = compact ? 2 : 3;
        int area = Math.max(5, mapWidth - gap * 4);
        int[] xs = new int[5];
        int[] ws = new int[5];
        for (int i = 0; i < 5; i++) {
            xs[i] = startX + i * gap + i * area / 5;
            ws[i] = (i + 1) * area / 5 - i * area / 5;
        }
        return new MapFooterLayout(
            new ButtonSlot(xs[0], ws[0]),
            new ButtonSlot(xs[1], ws[1]),
            new ButtonSlot(xs[2], ws[2]),
            new ButtonSlot(xs[3], ws[3]),
            new ButtonSlot(xs[4], ws[4]),
            compact
        );
    }

    static EditorLayout computeLayout(int screenWidth, int screenHeight, boolean biomeTab, boolean searching) {
        int panelWidth = Math.clamp(screenWidth / 3 + 22, 152, 238);
        int panelX = screenWidth - MARGIN - panelWidth;
        int mapWidth = Math.max(70, panelX - MARGIN - 10);
        int mapHeight = Math.max(55, screenHeight - MAP_TOP - 57);
        int footerY = screenHeight - 27;
        int pagerY = footerY - 40;
        int controlsX = panelX + 6;
        int controlsWidth = panelWidth - 12;
        int searchY = MAP_TOP + 4;
        int biomeRowY = searchY + SEARCH_HEIGHT + 4;
        int fieldsStartY = biomeTab && !searching ? biomeRowY + 24 : biomeRowY;
        int fit = Math.max(1, (footerY - fieldsStartY - 43) / ROW_HEIGHT);
        return new EditorLayout(
            panelWidth, panelX, mapWidth, mapHeight,
            controlsX, controlsWidth, searchY, SEARCH_HEIGHT,
            biomeRowY, fieldsStartY, ROW_HEIGHT, fit, pagerY, footerY
        );
    }

    static List<AtlasParameter> search(String rawQuery) {
        String normalized = normalize(rawQuery);
        if (normalized.isEmpty()) return List.of();
        String[] tokens = normalized.split(" ");
        List<Scored> matches = new ArrayList<>();
        for (Indexed entry : INDEX) {
            int rank = entry.rank(normalized, tokens);
            if (rank >= 0) {
                matches.add(new Scored(entry.parameter(), rank));
            }
        }
        matches.sort(Comparator.comparingInt(Scored::rank).thenComparingInt(s -> s.parameter().ordinal()));
        List<AtlasParameter> result = new ArrayList<>(matches.size());
        for (Scored scored : matches) {
            result.add(scored.parameter());
        }
        return List.copyOf(result);
    }

    static int pageOf(AtlasParameter parameter, int pageSize) {
        List<AtlasParameter> params = parameter.tab().parameters();
        int idx = params.indexOf(parameter);
        return idx < 0 ? 0 : idx / Math.max(1, pageSize);
    }

    static String normalize(String text) {
        if (text == null) return "";
        String lower = text.strip().toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (lower.isEmpty()) return "";
        StringBuilder out = new StringBuilder(lower.length());
        boolean prevSpace = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isWhitespace(c) || c == '_' || c == '-' || c == '/' || c == ',' || c == '.') {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
            } else {
                out.append(c);
                prevSpace = false;
            }
        }
        int len = out.length();
        if (len > 0 && out.charAt(len - 1) == ' ') out.setLength(len - 1);
        return out.toString();
    }

    private static List<Indexed> buildIndex() {
        Map<String, String> en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        Map<String, String> ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        List<Indexed> entries = new ArrayList<>(AtlasParameter.values().length);
        for (AtlasParameter parameter : AtlasParameter.values()) {
            String key = "stratafront_wgo.editor." + parameter.key();
            String tabKey = "stratafront_wgo.editor." + parameter.tab().key();
            String enLabel = normalize(en.getOrDefault(key, ""));
            String ruLabel = normalize(ru.getOrDefault(key, ""));
            String enTab = normalize(en.getOrDefault(tabKey, ""));
            String ruTab = normalize(ru.getOrDefault(tabKey, ""));
            String keyNorm = normalize(parameter.key());
            String enAlias = normalize(en.getOrDefault(key + ".search_alias", ""));
            String ruAlias = normalize(ru.getOrDefault(key + ".search_alias", ""));
            String combined = String.join(" ", enLabel, ruLabel, keyNorm, enTab, ruTab, enAlias, ruAlias);
            entries.add(new Indexed(parameter, enLabel, ruLabel, keyNorm, enAlias, ruAlias, combined));
        }
        return List.copyOf(entries);
    }

    private static Map<String, String> loadLang(String resource) {
        try (InputStream stream = AtlasParameterSearch.class.getResourceAsStream(resource)) {
            if (stream == null) return Map.of();
            JsonObject obj = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var map = new java.util.HashMap<String, String>(obj.size());
            for (var entry : obj.entrySet()) {
                JsonElement val = entry.getValue();
                if (val.isJsonPrimitive()) {
                    map.put(entry.getKey(), val.getAsString());
                }
            }
            return Map.copyOf(map);
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private record Scored(AtlasParameter parameter, int rank) {}

    private record Indexed(
        AtlasParameter parameter,
        String enLabel,
        String ruLabel,
        String keyNorm,
        String enAlias,
        String ruAlias,
        String combined
    ) {
        int rank(String query, String[] tokens) {
            if (enLabel.equals(query) || ruLabel.equals(query) || keyNorm.equals(query)
                || enAlias.equals(query) || ruAlias.equals(query)) return 0;
            if (enLabel.startsWith(query) || ruLabel.startsWith(query)) return 1;
            if (allTokensMatchWordStart(enLabel, tokens) || allTokensMatchWordStart(ruLabel, tokens)) return 2;
            if (allTokensContained(enLabel, tokens) || allTokensContained(ruLabel, tokens)) return 3;
            if (allTokensContained(combined, tokens)) return 4;
            return -1;
        }

        private static boolean allTokensContained(String haystack, String[] tokens) {
            if (haystack.isEmpty()) return false;
            for (String token : tokens) {
                if (!haystack.contains(token)) return false;
            }
            return true;
        }

        private static boolean allTokensMatchWordStart(String haystack, String[] tokens) {
            if (haystack.isEmpty()) return false;
            String[] words = haystack.split(" ");
            for (String token : tokens) {
                boolean hit = false;
                for (String word : words) {
                    if (word.startsWith(token)) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) return false;
            }
            return true;
        }
    }
}
