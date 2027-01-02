package app.magora.sharedutils.helpers;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Lossless 64-bit Base64url bijection for standard 11-character YouTube video IDs.
 *
 * <p>Standard YouTube video IDs encode 64 random bits into 11 Base64url characters (66 bits total
 * with the lowest 2 padding bits of character 10 equal to 0). Packing each ID into a single
 * primitive {@code long} uses 8 bytes instead of ~64 bytes for a {@link String}, with 0% collisions
 * and zero heap allocation on {@link #encodeToLong(String)}.
 */
public final class VideoIdCodec {
    public static final long INVALID = Long.MIN_VALUE;

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final byte[] DECODE = new byte[128];

    static {
        Arrays.fill(DECODE, (byte) -1);
        for (int i = 0; i < ALPHABET.length; i++) {
            DECODE[ALPHABET[i]] = (byte) i;
        }
    }

    private VideoIdCodec() {}

    /**
     * Losslessly packs a standard 11-character Base64url YouTube video ID into 64 bits.
     * Returns {@link #INVALID} if the string is not a canonical 64-bit Base64url ID.
     */
    public static long encodeToLong(@Nullable String videoId) {
        if (videoId == null || videoId.length() != 11) {
            return INVALID;
        }
        long bits = 0L;
        for (int i = 0; i < 10; i++) {
            char c = videoId.charAt(i);
            if (c >= 128) {
                return INVALID;
            }
            int v = DECODE[c];
            if (v < 0) {
                return INVALID;
            }
            bits = (bits << 6) | (v & 0x3FL);
        }
        char lastChar = videoId.charAt(10);
        if (lastChar >= 128) {
            return INVALID;
        }
        int last = DECODE[lastChar];
        if (last < 0 || (last & 0x03) != 0) {
            return INVALID;
        }
        long packed = (bits << 4) | ((last >>> 2) & 0x0FL);
        return packed == INVALID ? INVALID : packed;
    }

    /**
     * Decodes a packed 64-bit value produced by {@link #encodeToLong(String)} back into the exact
     * 11-character YouTube video ID string.
     */
    public static String decodeFromLong(long packed) {
        char[] out = new char[11];
        out[10] = ALPHABET[(int) ((packed & 0x0FL) << 2)];
        long rem = packed >>> 4;
        for (int i = 9; i >= 0; i--) {
            out[i] = ALPHABET[(int) (rem & 0x3FL)];
            rem >>>= 6;
        }
        return new String(out);
    }

    /**
     * Uses the lossless 64-bit bijection for canonical YouTube video IDs and falls back to
     * 64-bit Fibonacci hashing for non-standard IDs (e.g. playlists, channels, custom keys).
     */
    public static long encodeOrHash(@Nullable String id) {
        if (id == null || id.isEmpty()) {
            return 0L;
        }
        long exact = encodeToLong(id);
        if (exact != INVALID) {
            return exact;
        }
        return FibonacciLongSet.hashString64(id);
    }
}
