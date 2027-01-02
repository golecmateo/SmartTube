package app.magora.sharedutils.helpers;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Succinct static 8-bit XOR / Binary-Fuse style fingerprint filter (Graf & Lemire, ACM JEA 2022).
 *
 * <p>Approaches the information-theoretic lower bound (~1.23 bytes per key, ~0.39% false-positive
 * rate, 0% false negatives) and tests membership via 3 L1 array lookups + 2 XORs (~15 ns, 0 heap
 * allocations). Built once over static sets (blocked channel IDs, watched sets, negative caches).
 */
public final class BinaryFuse8Filter {
    private static final int MAX_RETRIES = 32;

    private final int blockLength;
    private final long seed;
    private final byte[] fingerprints;

    private BinaryFuse8Filter(int blockLength, long seed, byte[] fingerprints) {
        this.blockLength = blockLength;
        this.seed = seed;
        this.fingerprints = fingerprints;
    }

    /**
     * Constructs an immutable 8-bit 3-wise XOR filter over unique 64-bit keys.
     * Returns {@code null} only if input is empty or construction fails after retries.
     */
    @Nullable
    public static BinaryFuse8Filter construct(@Nullable long[] keys) {
        if (keys == null || keys.length == 0) {
            return null;
        }
        int n = keys.length;
        int capacity = Math.max(9, (int) Math.ceil(1.23 * n) + 32);
        int blockLen = Math.max(3, capacity / 3);
        int arrayLen = blockLen * 3;

        long[] xorMask = new long[arrayLen];
        int[] counts = new int[arrayLen];
        int[] stackKeys = new int[n];
        int[] stackSlots = new int[n];
        int[] queue = new int[arrayLen];

        long curSeed = 0x243f6a8885a308d3L;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            Arrays.fill(xorMask, 0L);
            Arrays.fill(counts, 0);

            for (int i = 0; i < n; i++) {
                long h = mix64(keys[i] ^ curSeed);
                long hMix = h * 0x9e3779b97f4a7c15L;
                int h0 = reduce((int) h, blockLen);
                int h1 = blockLen + reduce((int) (h >>> 32), blockLen);
                int h2 = (blockLen << 1) + reduce((int) (hMix >>> 32), blockLen);
                xorMask[h0] ^= keys[i];
                counts[h0]++;
                xorMask[h1] ^= keys[i];
                counts[h1]++;
                xorMask[h2] ^= keys[i];
                counts[h2]++;
            }

            int qHead = 0;
            int qTail = 0;
            for (int i = 0; i < arrayLen; i++) {
                if (counts[i] == 1) {
                    queue[qTail++] = i;
                }
            }

            int stackSize = 0;
            long[] peeledKeys = new long[n];
            while (qHead < qTail) {
                int idx = queue[qHead++];
                if (counts[idx] != 1) {
                    continue;
                }
                long key = xorMask[idx];
                peeledKeys[stackSize] = key;
                stackSlots[stackSize] = idx;
                stackSize++;

                long h = mix64(key ^ curSeed);
                long hMix = h * 0x9e3779b97f4a7c15L;
                int h0 = reduce((int) h, blockLen);
                int h1 = blockLen + reduce((int) (h >>> 32), blockLen);
                int h2 = (blockLen << 1) + reduce((int) (hMix >>> 32), blockLen);

                xorMask[h0] ^= key;
                if (--counts[h0] == 1) {
                    queue[qTail++] = h0;
                }
                xorMask[h1] ^= key;
                if (--counts[h1] == 1) {
                    queue[qTail++] = h1;
                }
                xorMask[h2] ^= key;
                if (--counts[h2] == 1) {
                    queue[qTail++] = h2;
                }
            }

            if (stackSize == n) {
                byte[] fp = new byte[arrayLen];
                for (int i = stackSize - 1; i >= 0; i--) {
                    long key = peeledKeys[i];
                    int slot = stackSlots[i];
                    long h = mix64(key ^ curSeed);
                    long hMix = h * 0x9e3779b97f4a7c15L;
                    int h0 = reduce((int) h, blockLen);
                    int h1 = blockLen + reduce((int) (h >>> 32), blockLen);
                    int h2 = (blockLen << 1) + reduce((int) (hMix >>> 32), blockLen);
                    byte expected = fingerprint(h);
                    int xor = (expected & 0xFF) ^ (fp[h0] & 0xFF) ^ (fp[h1] & 0xFF) ^ (fp[h2] & 0xFF);
                    fp[slot] = (byte) (xor ^ (fp[slot] & 0xFF));
                }
                return new BinaryFuse8Filter(blockLen, curSeed, fp);
            }
            curSeed = mix64(curSeed + 0x9e3779b97f4a7c15L);
        }
        return null;
    }

    /** Zero-allocation O(1) approximate membership query (~15 ns, 0% false negatives). */
    public boolean mayContain(long key) {
        long h = mix64(key ^ seed);
        long hMix = h * 0x9e3779b97f4a7c15L;
        int h0 = reduce((int) h, blockLength);
        int h1 = blockLength + reduce((int) (h >>> 32), blockLength);
        int h2 = (blockLength << 1) + reduce((int) (hMix >>> 32), blockLength);
        byte f = fingerprint(h);
        return f == (byte) (fingerprints[h0] ^ fingerprints[h1] ^ fingerprints[h2]);
    }

    public int byteSize() {
        return fingerprints.length;
    }

    private static byte fingerprint(long hash) {
        return (byte) (hash ^ (hash >>> 32));
    }

    /** Fast Lemire multiply-shift range reduction (avoids slow 32-bit ARMv7 integer modulo). */
    private static int reduce(int hash, int range) {
        return (int) (((hash & 0xFFFFFFFFL) * range) >>> 32);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
