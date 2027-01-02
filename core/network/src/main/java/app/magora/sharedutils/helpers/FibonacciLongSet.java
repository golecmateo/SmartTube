package app.magora.sharedutils.helpers;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Open-addressed power-of-2 primitive 64-bit hash set using Knuth Fibonacci hashing
 * ({@code slot = (int)((key * 0x9E3779B97F4A7C15L) >>> shift)}).
 *
 * <p>Uses 1 multiply + 1 shift (zero integer division on 32-bit ARMv7, zero autoboxing, L1 linear
 * probing). Ideal as a compact O(1) fast membership filter in front of string collections.
 */
public final class FibonacciLongSet {
    private static final long FIBONACCI_MULT = 0x9E3779B97F4A7C15L;
    private static final long EMPTY = 0L;

    private long[] table;
    private int shift;
    private int mask;
    private int size;
    private int resizeThreshold;
    private boolean containsZero;

    public FibonacciLongSet() {
        this(16);
    }

    public FibonacciLongSet(int expectedElements) {
        int cap = tableSizeFor(Math.max(8, (int) (expectedElements / 0.65f) + 1));
        initTable(cap);
    }

    private void initTable(int cap) {
        table = new long[cap];
        mask = cap - 1;
        shift = 64 - Integer.numberOfTrailingZeros(cap);
        resizeThreshold = (cap * 2) / 3;
    }

    private static int tableSizeFor(int n) {
        int cap = 1;
        while (cap < n && cap < (1 << 29)) {
            cap <<= 1;
        }
        return cap;
    }

    public boolean add(long key) {
        if (key == EMPTY) {
            if (containsZero) {
                return false;
            }
            containsZero = true;
            size++;
            return true;
        }
        if (size >= resizeThreshold) {
            rehash(table.length << 1);
        }
        return insertInto(table, key);
    }

    private boolean insertInto(long[] dst, long key) {
        int slot = (int) ((key * FIBONACCI_MULT) >>> shift);
        while (true) {
            long existing = dst[slot];
            if (existing == EMPTY) {
                dst[slot] = key;
                size++;
                return true;
            }
            if (existing == key) {
                return false;
            }
            slot = (slot + 1) & mask;
        }
    }

    public boolean contains(long key) {
        if (size == 0) {
            return false;
        }
        if (key == EMPTY) {
            return containsZero;
        }
        long[] t = table;
        int m = mask;
        int slot = (int) ((key * FIBONACCI_MULT) >>> shift);
        while (true) {
            long existing = t[slot];
            if (existing == key) {
                return true;
            }
            if (existing == EMPTY) {
                return false;
            }
            slot = (slot + 1) & m;
        }
    }

    public void clear() {
        Arrays.fill(table, EMPTY);
        size = 0;
        containsZero = false;
    }

    public int size() {
        return size;
    }

    private void rehash(int newCap) {
        long[] old = table;
        boolean hadZero = containsZero;
        initTable(newCap);
        size = hadZero ? 1 : 0;
        containsZero = hadZero;
        for (int i = 0; i < old.length; i++) {
            long k = old[i];
            if (k != EMPTY) {
                insertInto(table, k);
            }
        }
    }

    /** Zero-allocation FNV-1a 64-bit string hash (case-sensitive). */
    public static long hashString64(@Nullable CharSequence s) {
        if (s == null) {
            return 0L;
        }
        long h = 0xcbf29ce484222325L;
        for (int i = 0, n = s.length(); i < n; i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** Zero-allocation case-insensitive ASCII/Unicode FNV-1a 64-bit hash (avoids toLowerCase()). */
    public static long hashStringIgnoreCase64(@Nullable CharSequence s) {
        if (s == null) {
            return 0L;
        }
        long h = 0xcbf29ce484222325L;
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + 32);
            } else if (c > 127) {
                c = Character.toLowerCase(c);
            }
            h ^= c;
            h *= 0x100000001b3L;
        }
        return h;
    }
}
