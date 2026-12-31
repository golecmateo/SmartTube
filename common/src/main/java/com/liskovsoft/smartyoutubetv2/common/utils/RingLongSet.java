package com.liskovsoft.smartyoutubetv2.common.utils;

import java.util.Arrays;

/**
 * Fixed-size, zero-allocation primitive 64-bit hash ring set for cycle detection
 * (e.g. repeated YouTube pagination continuation tokens in #6630).
 * Uses a flat long[] buffer (1 KB for 128 entries) with zero object boxing.
 */
public final class RingLongSet {
    private static final long FNV1A_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV1A_PRIME = 0x100000001b3L;

    private final long[] mSlots;
    private int mHead;
    private int mCount;

    public RingLongSet(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0");
        }
        mSlots = new long[capacity];
    }

    /**
     * Computes a deterministic, allocation-free 64-bit FNV-1a hash combining a group salt and token.
     */
    public static long hash64(int salt, CharSequence value) {
        long h = FNV1A_OFFSET_BASIS ^ (salt * 0x9e3779b97f4a7c15L);
        if (value != null) {
            for (int i = 0, n = value.length(); i < n; i++) {
                char c = value.charAt(i);
                h ^= (c & 0xff);
                h *= FNV1A_PRIME;
                h ^= (c >>> 8);
                h *= FNV1A_PRIME;
            }
        }
        return h;
    }

    public boolean contains(long hash) {
        for (int i = 0; i < mCount; i++) {
            if (mSlots[i] == hash) {
                return true;
            }
        }
        return false;
    }

    /**
     * Inserts {@code hash} if not already present in the ring window.
     *
     * @return {@code true} if newly inserted, {@code false} if already seen (cycle/duplicate).
     */
    public boolean addIfAbsent(long hash) {
        if (contains(hash)) {
            return false;
        }
        mSlots[mHead] = hash;
        mHead++;
        if (mHead == mSlots.length) {
            mHead = 0;
        }
        if (mCount < mSlots.length) {
            mCount++;
        }
        return true;
    }

    public int size() {
        return mCount;
    }

    public void clear() {
        Arrays.fill(mSlots, 0L);
        mHead = 0;
        mCount = 0;
    }
}
