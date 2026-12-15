package dev.stratafront.eb.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Canonical binary representation "EBS1" and FIPS 180-4 SHA-256 fingerprint
 * per EB-S1 Architecture §2.3 and Validation §7.1.
 *
 * <p>Format:
 * <ul>
 *   <li>4-byte magic: {@code 45 42 53 31} ("EBS1")</li>
 *   <li>{@code uint32} schema version (big-endian)</li>
 *   <li>Top-level record: {@code uint32} field count, followed by {@code (key, tag, value)}
 *       sorted strictly by unsigned UTF-8 byte order of ASCII keys.</li>
 *   <li>Tags ({@code uint8}): {@code 1=bool}, {@code 2=int64}, {@code 3=binary64},
 *       {@code 4=utf8}, {@code 5=record}, {@code 6=array}.</li>
 * </ul>
 */
public final class EbCanonicalRecord {
    public static final byte[] MAGIC = { 0x45, 0x42, 0x53, 0x31 }; // "EBS1"
    public static final int SCHEMA_VERSION_1 = 1;

    public static final byte TAG_BOOL = 1;
    public static final byte TAG_INT64 = 2;
    public static final byte TAG_BINARY64 = 3;
    public static final byte TAG_UTF8 = 4;
    public static final byte TAG_RECORD = 5;
    public static final byte TAG_ARRAY = 6;

    private static final Comparator<byte[]> UNSIGNED_BYTES_ORDER = (a, b) -> {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int cmp = Integer.compare(a[i] & 0xFF, b[i] & 0xFF);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(a.length, b.length);
    };

    public sealed interface Value permits BoolVal, Int64Val, Float64Val, StringVal, RecordVal, ArrayVal {
        byte tag();
        void writeValue(DataOutputStream out) throws IOException;
    }

    public record BoolVal(boolean v) implements Value {
        @Override public byte tag() { return TAG_BOOL; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            out.writeByte(v ? 1 : 0);
        }
    }

    public record Int64Val(long v) implements Value {
        @Override public byte tag() { return TAG_INT64; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            out.writeLong(v);
        }
    }

    public record Float64Val(double v) implements Value {
        public Float64Val {
            v = EbCoords.canonicalFinite(v, "EBS1 binary64");
        }
        @Override public byte tag() { return TAG_BINARY64; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            out.writeLong(Double.doubleToRawLongBits(v));
        }
    }

    public record StringVal(String v) implements Value {
        public StringVal {
            if (v == null) throw new IllegalArgumentException("Null UTF-8 string in EBS1");
        }
        @Override public byte tag() { return TAG_UTF8; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            byte[] bytes = v.getBytes(StandardCharsets.UTF_8);
            out.writeInt(bytes.length);
            out.write(bytes);
        }
    }

    public record RecordVal(List<Entry> sortedEntries) implements Value {
        @Override public byte tag() { return TAG_RECORD; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            out.writeInt(sortedEntries.size());
            for (Entry entry : sortedEntries) {
                out.writeInt(entry.keyBytes().length);
                out.write(entry.keyBytes());
                out.writeByte(entry.value().tag());
                entry.value().writeValue(out);
            }
        }
    }

    public record ArrayVal(List<Value> elements) implements Value {
        @Override public byte tag() { return TAG_ARRAY; }
        @Override public void writeValue(DataOutputStream out) throws IOException {
            out.writeInt(elements.size());
            for (Value elem : elements) {
                out.writeByte(elem.tag());
                elem.writeValue(out);
            }
        }
    }

    public record Entry(String key, byte[] keyBytes, Value value) {}

    private final int schemaVersion;
    private final RecordVal root;

    private EbCanonicalRecord(int schemaVersion, RecordVal root) {
        this.schemaVersion = schemaVersion;
        this.root = root;
    }

    public static Builder builder() {
        return new Builder(SCHEMA_VERSION_1);
    }

    public static Builder builder(int schemaVersion) {
        return new Builder(schemaVersion);
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public RecordVal root() {
        return root;
    }

    public byte[] toBytes() {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(256);
        try (DataOutputStream out = new DataOutputStream(bos)) {
            out.write(MAGIC);
            out.writeInt(schemaVersion);
            root.writeValue(out);
            out.flush();
        } catch (IOException impossible) {
            throw new IllegalStateException("In-memory EBS1 serialization failed", impossible);
        }
        return bos.toByteArray();
    }

    public byte[] sha256() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(toBytes());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public String sha256Hex() {
        return HexFormat.of().formatHex(sha256());
    }

    /** Finds the index of the first differing byte between two canonical EBS1 byte arrays, or -1 if identical. */
    public static int firstDifferingByte(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            if (a[i] != b[i]) return i;
        }
        return a.length == b.length ? -1 : n;
    }

    public static final class Builder {
        private final int schemaVersion;
        private final Map<String, Entry> fields = new LinkedHashMap<>();

        private Builder(int schemaVersion) {
            if (schemaVersion <= 0) {
                throw new IllegalArgumentException("EBS1 schemaVersion must be positive: " + schemaVersion);
            }
            this.schemaVersion = schemaVersion;
        }

        private Builder putValue(String key, Value value) {
            validateAsciiKey(key);
            if (fields.containsKey(key)) {
                throw new IllegalArgumentException("Duplicate EBS1 field key: " + key);
            }
            fields.put(key, new Entry(key, key.getBytes(StandardCharsets.US_ASCII), value));
            return this;
        }

        public Builder putBool(String key, boolean value) {
            return putValue(key, new BoolVal(value));
        }

        public Builder putInt64(String key, long value) {
            return putValue(key, new Int64Val(value));
        }

        public Builder putFloat64(String key, double value) {
            return putValue(key, new Float64Val(value));
        }

        /** Encodes a physical scalar alongside its explicit validity flag per Architecture §2.3 & Contracts §2. */
        public Builder putOptionalFloat64(String key, double value, boolean valid) {
            Builder nested = EbCanonicalRecord.builder(schemaVersion);
            nested.putBool("valid", valid);
            nested.putFloat64("value", valid ? value : 0.0d);
            return putRecord(key, nested.buildRecordVal());
        }

        public Builder putString(String key, String value) {
            return putValue(key, new StringVal(value));
        }

        public Builder putRecord(String key, RecordVal nested) {
            return putValue(key, nested);
        }

        public Builder putRecord(String key, EbCanonicalRecord nested) {
            return putValue(key, nested.root());
        }

        public Builder putFloat64Array(String key, double[] values) {
            List<Value> list = new ArrayList<>(values.length);
            for (double v : values) {
                list.add(new Float64Val(v));
            }
            return putValue(key, new ArrayVal(Collections.unmodifiableList(list)));
        }

        public Builder putInt64Array(String key, long[] values) {
            List<Value> list = new ArrayList<>(values.length);
            for (long v : values) {
                list.add(new Int64Val(v));
            }
            return putValue(key, new ArrayVal(Collections.unmodifiableList(list)));
        }

        public Builder putValuesArray(String key, List<Value> values) {
            return putValue(key, new ArrayVal(List.copyOf(values)));
        }

        public RecordVal buildRecordVal() {
            List<Entry> list = new ArrayList<>(fields.values());
            list.sort((e1, e2) -> UNSIGNED_BYTES_ORDER.compare(e1.keyBytes(), e2.keyBytes()));
            return new RecordVal(Collections.unmodifiableList(list));
        }

        public EbCanonicalRecord build() {
            return new EbCanonicalRecord(schemaVersion, buildRecordVal());
        }

        private static void validateAsciiKey(String key) {
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Empty EBS1 key");
            }
            for (int i = 0; i < key.length(); i++) {
                char ch = key.charAt(i);
                if (ch < 0x20 || ch > 0x7E) {
                    throw new IllegalArgumentException("Non-ASCII EBS1 identifier key: " + key);
                }
            }
        }
    }
}
