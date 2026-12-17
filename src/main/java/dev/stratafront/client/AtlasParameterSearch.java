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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Map.Entry;

final class AtlasParameterSearch {
    static final int MARGIN = 12;
    static final int MAP_TOP = 103;
    static final int ROW_HEIGHT = 19;
    static final int SEARCH_HEIGHT = 16;
    static final int VALIDATION_HEIGHT = 16;
    static final Comparator<AtlasParameterSearch.FieldKey> FIELD_ORDER = Comparator.<AtlasParameterSearch.FieldKey, AtlasParameter.Tab>comparing(
            key -> key.parameter().tab()
        )
        .thenComparing(AtlasParameterSearch.FieldKey::parameter)
        .thenComparing(AtlasParameterSearch.FieldKey::biome, Comparator.nullsFirst(Comparator.naturalOrder()));
    private static final List<AtlasParameterSearch.Indexed> INDEX = buildIndex();

    static AtlasParameterSearch.FieldKey nextInvalid(NavigableSet<AtlasParameterSearch.FieldKey> invalid, AtlasParameterSearch.FieldKey previous) {
        if (invalid.isEmpty()) {
            return null;
        }

        AtlasParameterSearch.FieldKey following = previous == null ? null : invalid.higher(previous);
        return following != null ? following : invalid.first();
    }

    private AtlasParameterSearch() {
    }

    static AtlasParameterSearch.LayerBarLayout computeLayerBar(int startX, int mapWidth, int layerCount) {
        if (layerCount <= 0) {
            return new AtlasParameterSearch.LayerBarLayout(false, List.of());
        }

        if (mapWidth >= 390 && mapWidth / layerCount >= 60) {
            int gap = 2;
            int area = mapWidth - (layerCount - 1) * gap;
            List<AtlasParameterSearch.ButtonSlot> slots = new ArrayList<>(layerCount);

            for (int i = 0; i < layerCount; i++) {
                int x = startX + i * gap + i * area / layerCount;
                int w = (i + 1) * area / layerCount - i * area / layerCount;
                slots.add(new AtlasParameterSearch.ButtonSlot(x, w));
            }

            return new AtlasParameterSearch.LayerBarLayout(false, List.copyOf(slots));
        } else {
            return compactLayerBar(startX, mapWidth);
        }
    }

    static AtlasParameterSearch.LayerBarLayout compactLayerBar(int startX, int mapWidth) {
        int navW = 20;
        int gap = 2;
        int midW = Math.max(24, mapWidth - navW * 2 - gap * 2);
        return new AtlasParameterSearch.LayerBarLayout(
            true,
            List.of(
                new AtlasParameterSearch.ButtonSlot(startX, navW),
                new AtlasParameterSearch.ButtonSlot(startX + navW + gap, midW),
                new AtlasParameterSearch.ButtonSlot(startX + navW + gap + midW + gap, navW)
            )
        );
    }

    static AtlasParameterSearch.MapFooterLayout computeMapFooter(int startX, int mapWidth) {
        boolean compact = mapWidth < 280;
        int gap = compact ? 2 : 3;
        int area = Math.max(5, mapWidth - gap * 4);
        int[] xs = new int[5];
        int[] ws = new int[5];

        for (int i = 0; i < 5; i++) {
            xs[i] = startX + i * gap + i * area / 5;
            ws[i] = (i + 1) * area / 5 - i * area / 5;
        }

        return new AtlasParameterSearch.MapFooterLayout(
            new AtlasParameterSearch.ButtonSlot(xs[0], ws[0]),
            new AtlasParameterSearch.ButtonSlot(xs[1], ws[1]),
            new AtlasParameterSearch.ButtonSlot(xs[2], ws[2]),
            new AtlasParameterSearch.ButtonSlot(xs[3], ws[3]),
            new AtlasParameterSearch.ButtonSlot(xs[4], ws[4]),
            compact
        );
    }

    static AtlasParameterSearch.EditorLayout computeLayout(int screenWidth, int screenHeight, boolean biomeTab, boolean searching) {
        int panelWidth = Math.clamp(screenWidth / 3 + 22, 152, 238);
        int panelX = screenWidth - 12 - panelWidth;
        int mapWidth = Math.max(70, panelX - 12 - 10);
        int mapHeight = Math.max(55, screenHeight - 103 - 57);
        int footerY = screenHeight - 27;
        int pagerY = footerY - 40;
        int controlsX = panelX + 6;
        int controlsWidth = panelWidth - 12;
        int searchY = 107;
        int biomeRowY = searchY + 16 + 4;
        int fieldsStartY = biomeTab && !searching ? biomeRowY + 24 : biomeRowY;
        int fit = Math.max(1, (footerY - fieldsStartY - 43) / 19);
        return new AtlasParameterSearch.EditorLayout(
            panelWidth, panelX, mapWidth, mapHeight, controlsX, controlsWidth, searchY, 16, biomeRowY, fieldsStartY, 19, fit, pagerY, footerY
        );
    }

    static List<AtlasParameter> search(String rawQuery) {
        String normalized = normalize(rawQuery);
        if (normalized.isEmpty()) {
            return List.of();
        }

        String[] tokens = normalized.split(" ");
        List<AtlasParameterSearch.Scored> matches = new ArrayList<>();

        for (AtlasParameterSearch.Indexed entry : INDEX) {
            int rank = entry.rank(normalized, tokens);
            if (rank >= 0) {
                matches.add(new AtlasParameterSearch.Scored(entry.parameter(), rank));
            }
        }

        matches.sort(Comparator.comparingInt(AtlasParameterSearch.Scored::rank).thenComparingInt(s -> s.parameter().ordinal()));
        List<AtlasParameter> result = new ArrayList<>(matches.size());

        for (AtlasParameterSearch.Scored scored : matches) {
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
        if (text == null) {
            return "";
        }

        String lower = text.strip().toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (lower.isEmpty()) {
            return "";
        }

        StringBuilder out = new StringBuilder(lower.length());
        boolean prevSpace = false;

        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (!Character.isWhitespace(c) && c != '_' && c != '-' && c != '/' && c != ',' && c != '.') {
                out.append(c);
                prevSpace = false;
            } else if (!prevSpace && !out.isEmpty()) {
                out.append(' ');
                prevSpace = true;
            }
        }

        int len = out.length();
        if (len > 0 && out.charAt(len - 1) == ' ') {
            out.setLength(len - 1);
        }

        return out.toString();
    }

    private static List<AtlasParameterSearch.Indexed> buildIndex() {
        Map<String, String> en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        Map<String, String> ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        List<AtlasParameterSearch.Indexed> entries = new ArrayList<>(AtlasParameter.values().length);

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
            entries.add(new AtlasParameterSearch.Indexed(parameter, enLabel, ruLabel, keyNorm, enAlias, ruAlias, combined));
        }

        return List.copyOf(entries);
    }

    private static Map<String, String> loadLang(String resource) {
        try (InputStream stream = AtlasParameterSearch.class.getResourceAsStream(resource)) {
            if (stream == null) {
                return Map.of();
            }

            JsonObject obj = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            HashMap<String, String> map = new HashMap<>(obj.size());

            for (Entry<String, JsonElement> entry : obj.entrySet()) {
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

    record ButtonSlot(int x, int width) {
    }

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
            return this.footerY - 16 - 2;
        }
    }

    record FieldKey(AtlasParameter parameter, BiomeKind biome) {
    }

    private record Indexed(AtlasParameter parameter, String enLabel, String ruLabel, String keyNorm, String enAlias, String ruAlias, String combined) {
        int rank(String query, String[] tokens) {
            if (this.enLabel.equals(query)
                || this.ruLabel.equals(query)
                || this.keyNorm.equals(query)
                || this.enAlias.equals(query)
                || this.ruAlias.equals(query)) {
                return 0;
            } else if (this.enLabel.startsWith(query) || this.ruLabel.startsWith(query)) {
                return 1;
            } else if (allTokensMatchWordStart(this.enLabel, tokens) || allTokensMatchWordStart(this.ruLabel, tokens)) {
                return 2;
            } else if (allTokensContained(this.enLabel, tokens) || allTokensContained(this.ruLabel, tokens)) {
                return 3;
            } else {
                return allTokensContained(this.combined, tokens) ? 4 : -1;
            }
        }

        private static boolean allTokensContained(String haystack, String[] tokens) {
            if (haystack.isEmpty()) {
                return false;
            }

            for (String token : tokens) {
                if (!haystack.contains(token)) {
                    return false;
                }
            }

            return true;
        }

        private static boolean allTokensMatchWordStart(String haystack, String[] tokens) {
            if (haystack.isEmpty()) {
                return false;
            }

            String[] words = haystack.split(" ");

            for (String token : tokens) {
                boolean hit = false;

                for (String word : words) {
                    if (word.startsWith(token)) {
                        hit = true;
                        break;
                    }
                }

                if (!hit) {
                    return false;
                }
            }

            return true;
        }
    }

    record LayerBarLayout(boolean compact, List<AtlasParameterSearch.ButtonSlot> slots) {
    }

    record MapFooterLayout(
        AtlasParameterSearch.ButtonSlot center,
        AtlasParameterSearch.ButtonSlot measure,
        AtlasParameterSearch.ButtonSlot copy,
        AtlasParameterSearch.ButtonSlot compare,
        AtlasParameterSearch.ButtonSlot cancel,
        boolean compact
    ) {
    }

    private record Scored(AtlasParameter parameter, int rank) {
    }
}
