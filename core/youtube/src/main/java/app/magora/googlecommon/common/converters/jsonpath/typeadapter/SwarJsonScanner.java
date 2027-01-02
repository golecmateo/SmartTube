package app.magora.googlecommon.common.converters.jsonpath.typeadapter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * High-throughput JSON pre-scanner combining:
 * <ul>
 *   <li><strong>SWAR (SIMD Within A Register)</strong> 8-byte-per-cycle branchless structural
 *       scanning over UTF-8 byte arrays (Langdale & Lemire, simdjson / VLDB 2019).</li>
 *   <li><strong>Streaming {@link JsonReader} dead-subtree pruner</strong> that skips known dead
 *       YouTube ad/telemetry subtrees ({@code adPlacements}, {@code playerAds}, {@code adSlots},
 *       {@code loggingDirectives}, {@code playerAttestationRenderer}, etc.) without allocating
 *       any intermediate Gson DOM nodes.</li>
 * </ul>
 */
public final class SwarJsonScanner {
    private static final long LO_ONES = 0x0101010101010101L;
    private static final long HI_BITS = 0x8080808080808080L;

    private static final long MASK_QUOTE = broadcast((byte) '"');
    private static final long MASK_LBRACE = broadcast((byte) '{');
    private static final long MASK_RBRACE = broadcast((byte) '}');
    private static final long MASK_LBRACKET = broadcast((byte) '[');
    private static final long MASK_RBRACKET = broadcast((byte) ']');

    private SwarJsonScanner() {}

    public static long broadcast(byte target) {
        return (target & 0xFFL) * LO_ONES;
    }

    /** Branchless SWAR zero-byte detector: sets bit 7 (0x80) in each lane equal to 0x00. */
    public static long hasZeroByte(long word) {
        return (word - LO_ONES) & ~word & HI_BITS;
    }

    /**
     * Scans a UTF-8 JSON byte array 8 bytes per loop iteration using branchless SWAR arithmetic
     * and returns the count of structural delimiter bytes ({@code " { } [ ]}).
     */
    public static int countStructuralBytesSwar(byte[] utf8, int offset, int length) {
        if (utf8 == null || length <= 0 || offset < 0 || offset + length > utf8.length) {
            return 0;
        }
        int end = offset + length;
        int i = offset;
        int count = 0;
        int limit8 = end - 8;
        while (i <= limit8) {
            long w = ((utf8[i] & 0xFFL))
                    | ((utf8[i + 1] & 0xFFL) << 8)
                    | ((utf8[i + 2] & 0xFFL) << 16)
                    | ((utf8[i + 3] & 0xFFL) << 24)
                    | ((utf8[i + 4] & 0xFFL) << 32)
                    | ((utf8[i + 5] & 0xFFL) << 40)
                    | ((utf8[i + 6] & 0xFFL) << 48)
                    | ((utf8[i + 7] & 0xFFL) << 56);
            long hits = hasZeroByte(w ^ MASK_QUOTE)
                    | hasZeroByte(w ^ MASK_LBRACE)
                    | hasZeroByte(w ^ MASK_RBRACE)
                    | hasZeroByte(w ^ MASK_LBRACKET)
                    | hasZeroByte(w ^ MASK_RBRACKET);
            count += Long.bitCount(hits);
            i += 8;
        }
        while (i < end) {
            byte b = utf8[i++];
            if (b == '"' || b == '{' || b == '}' || b == '[' || b == ']') {
                count++;
            }
        }
        return count;
    }

    /**
     * Perfect length + first-char switch identifying heavy YouTube ad/telemetry subtrees that
     * zero application models ever read, allowing {@link JsonReader#skipValue()} to bypass them
     * with zero Gson DOM allocations.
     */
    static boolean isSkippableDeadKey(String name) {
        int len = name.length();
        if (len < 6 || len > 26) {
            return false;
        }
        switch (len) {
            case 6:
                return "topbar".equals(name);
            case 7:
                return "adSlots".equals(name);
            case 9:
                return "playerAds".equals(name);
            case 11:
                return "attestation".equals(name);
            case 12:
                return "adPlacements".equals(name);
            case 13:
                return "adBreakParams".equals(name);
            case 15:
                return "heartbeatParams".equals(name);
            case 17:
                return "loggingDirectives".equals(name);
            case 22:
                return "adBreakHeartbeatParams".equals(name);
            case 25:
                return "playerAttestationRenderer".equals(name);
            default:
                return false;
        }
    }

    /**
     * Streams a JSON {@link InputStream} into a slim Gson {@link JsonElement} tree, skipping dead
     * ad/telemetry subtrees via {@link JsonReader#skipValue()} without allocating DOM objects.
     */
    public static JsonElement parseFiltered(InputStream is) throws IOException {
        JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        reader.setLenient(true);
        return readElement(reader);
    }

    private static JsonElement readElement(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        switch (token) {
            case BEGIN_OBJECT: {
                JsonObject obj = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (isSkippableDeadKey(name)) {
                        reader.skipValue();
                    } else {
                        obj.add(name, readElement(reader));
                    }
                }
                reader.endObject();
                return obj;
            }
            case BEGIN_ARRAY: {
                JsonArray arr = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    arr.add(readElement(reader));
                }
                reader.endArray();
                return arr;
            }
            case STRING:
                return new JsonPrimitive(reader.nextString());
            case NUMBER:
                return new JsonPrimitive(new com.google.gson.internal.LazilyParsedNumber(reader.nextString()));
            case BOOLEAN:
                return new JsonPrimitive(reader.nextBoolean());
            case NULL:
                reader.nextNull();
                return JsonNull.INSTANCE;
            default:
                reader.skipValue();
                return JsonNull.INSTANCE;
        }
    }
}
