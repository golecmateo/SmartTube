package app.magora.smartyoutubetv2.common.misc;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.magora.mediaserviceinterfaces.data.SponsorSegment;

import java.util.List;

/**
 * Cache-conscious hybrid Structure-of-Arrays (SoA) interval index for playback segments
 * (SponsorBlock segments, chapters, and heatmap peaks).
 *
 * <p>Stores sorted boundaries in contiguous primitive {@code long[]} arrays so small segment sets
 * ({@code N <= 16}, fitting inside 1 to 2 L1 64-byte cache lines) execute a streaming linear scan
 * with zero pointer chasing, while larger sets ({@code N > 16}, e.g. long podcasts/VODs) switch
 * automatically to branchless binary search in {@code O(log N)} with zero allocations.
 */
public final class SegmentIndex {
    /** Crossover threshold where contiguous L1 linear scan beats binary search on ARMv7/ARMv8. */
    public static final int LINEAR_THRESHOLD = 16;

    private final long[] startsMs;
    private final long[] endsMs;
    private final int[] originalIndices;
    private final int size;

    private SegmentIndex(long[] startsMs, long[] endsMs, int[] originalIndices, int size) {
        this.startsMs = startsMs;
        this.endsMs = endsMs;
        this.originalIndices = originalIndices;
        this.size = size;
    }

    @Nullable
    public static SegmentIndex fromSponsorSegments(@Nullable List<SponsorSegment> segments) {
        if (segments == null || segments.isEmpty()) {
            return null;
        }
        int n = segments.size();
        long[] starts = new long[n];
        long[] ends = new long[n];
        int[] indices = new int[n];
        int count = 0;
        for (int i = 0; i < n; i++) {
            SponsorSegment s = segments.get(i);
            if (s == null) {
                continue;
            }
            starts[count] = s.getStartMs();
            ends[count] = s.getEndMs();
            indices[count] = i;
            count++;
        }
        if (count == 0) {
            return null;
        }
        // Insertion sort by startMs (optimal for nearly-sorted or small N; zero allocations).
        for (int i = 1; i < count; i++) {
            long sKey = starts[i];
            long eKey = ends[i];
            int idxKey = indices[i];
            int j = i - 1;
            while (j >= 0 && starts[j] > sKey) {
                starts[j + 1] = starts[j];
                ends[j + 1] = ends[j];
                indices[j + 1] = indices[j];
                j--;
            }
            starts[j + 1] = sKey;
            ends[j + 1] = eKey;
            indices[j + 1] = idxKey;
        }
        return new SegmentIndex(starts, ends, indices, count);
    }

    public static SegmentIndex fromIntervals(@NonNull long[] rawStartsMs, @NonNull long[] rawEndsMs) {
        int n = Math.min(rawStartsMs.length, rawEndsMs.length);
        long[] starts = new long[n];
        long[] ends = new long[n];
        int[] indices = new int[n];
        for (int i = 0; i < n; i++) {
            starts[i] = rawStartsMs[i];
            ends[i] = rawEndsMs[i];
            indices[i] = i;
        }
        for (int i = 1; i < n; i++) {
            long sKey = starts[i];
            long eKey = ends[i];
            int idxKey = indices[i];
            int j = i - 1;
            while (j >= 0 && starts[j] > sKey) {
                starts[j + 1] = starts[j];
                ends[j + 1] = ends[j];
                indices[j + 1] = indices[j];
                j--;
            }
            starts[j + 1] = sKey;
            ends[j + 1] = eKey;
            indices[j + 1] = idxKey;
        }
        return new SegmentIndex(starts, ends, indices, n);
    }

    public int size() {
        return size;
    }

    public long getStartMs(int sortedIdx) {
        return startsMs[sortedIdx];
    }

    public long getEndMs(int sortedIdx) {
        return endsMs[sortedIdx];
    }

    public int getOriginalIndex(int sortedIdx) {
        return originalIndices[sortedIdx];
    }

    /**
     * Returns the sorted index of a segment containing {@code posMs} ({@code start <= pos <= end}),
     * or {@code -1} if none contains {@code posMs}.
     */
    public int findContaining(long posMs) {
        if (size == 0) {
            return -1;
        }
        if (size <= LINEAR_THRESHOLD) {
            for (int i = 0; i < size; i++) {
                long s = startsMs[i];
                if (s > posMs) {
                    return -1;
                }
                if (posMs <= endsMs[i]) {
                    return i;
                }
            }
            return -1;
        }
        // Branchless lower-bound on startsMs > posMs, then scan backward over overlapping candidates.
        int upper = findFirstStartAfterBinary(posMs);
        int candidate = (upper < 0 ? size : upper) - 1;
        while (candidate >= 0) {
            if (posMs <= endsMs[candidate]) {
                return candidate;
            }
            // Stop early once segments are far enough behind (typical non-overlapping case exits in 1 step).
            candidate--;
            if (candidate >= 0 && endsMs[candidate] < posMs && startsMs[candidate] < posMs - 600_000L) {
                break;
            }
        }
        return -1;
    }

    /**
     * Returns the sorted index of the earliest segment whose {@code startMs > posMs}, or {@code -1}
     * if all segments have already started.
     */
    public int findNextStartAfter(long posMs) {
        if (size == 0) {
            return -1;
        }
        if (size <= LINEAR_THRESHOLD) {
            for (int i = 0; i < size; i++) {
                if (startsMs[i] > posMs) {
                    return i;
                }
            }
            return -1;
        }
        return findFirstStartAfterBinary(posMs);
    }

    /**
     * Merges chained adjacent segments separated by {@code <= gapToleranceMs} in a single forward
     * pass over contiguous primitive arrays.
     */
    public long coalesceAdjacentEndMs(long endMs, long gapToleranceMs) {
        long mergedEnd = endMs;
        for (int i = 0; i < size; i++) {
            long s = startsMs[i];
            if (s > mergedEnd + gapToleranceMs) {
                break;
            }
            long e = endsMs[i];
            if (e > mergedEnd) {
                mergedEnd = e;
            }
        }
        return mergedEnd;
    }

    private int findFirstStartAfterBinary(long posMs) {
        int base = 0;
        int len = size;
        while (len > 1) {
            int half = len >>> 1;
            int mid = base + half;
            // Branchless advance: if startsMs[mid] <= posMs, move base to mid.
            base = (startsMs[mid] <= posMs) ? mid : base;
            len -= half;
        }
        if (startsMs[base] > posMs) {
            return base;
        }
        return (base + 1 < size) ? (base + 1) : -1;
    }
}
