package app.magora.smartyoutubetv2.common.misc;

import android.content.Context;

import androidx.annotation.Nullable;

import app.magora.mediaserviceinterfaces.data.MediaGroup;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Calendar;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * On-device Order-1 Markov transition matrix conditioned on 4 time-of-day buckets (512 bytes total).
 *
 * <p>Learns personal living-room navigation habits (e.g. Home -> Subscriptions in the evening) with
 * zero cloud tracking. When Laplace-smoothed transition probability {@code P(next | cur, timeBucket)}
 * exceeds {@code 0.55} with {@code >= 4} observations, returns the predicted next section so Browse
 * can speculatively warm its transport/endpoint right after Home paints.
 */
public final class LocalMarkovPrefetcher {
    private static final int MAGIC = 0x4D4B5631; // "MKV1"
    private static final int TIME_BUCKETS = 4; // 0: night, 1: morning, 2: afternoon, 3: evening
    private static final int[] TRACKED_SECTIONS = new int[] {
            MediaGroup.TYPE_HOME,
            MediaGroup.TYPE_SUBSCRIPTIONS,
            MediaGroup.TYPE_SHORTS,
            MediaGroup.TYPE_HISTORY,
            MediaGroup.TYPE_USER_PLAYLISTS,
            MediaGroup.TYPE_MUSIC,
            MediaGroup.TYPE_LIVE,
            MediaGroup.TYPE_GAMING
    };
    private static final int N = TRACKED_SECTIONS.length;
    private static final String FILE_NAME = "markov_nav_v1.bin";
    private static final int MIN_OBSERVATIONS = 4;
    private static final double CONFIDENCE_THRESHOLD = 0.55;

    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "markov-io");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static volatile LocalMarkovPrefetcher sInstance;

    // Flat 3D matrix [timeBucket * N * N + fromIdx * N + toIdx] (4 * 8 * 8 = 256 shorts = 512 B).
    private final short[] counts = new short[TIME_BUCKETS * N * N];
    @Nullable private final File backingFile;
    private int lastSectionIdx = -1;

    public static LocalMarkovPrefetcher instance(@Nullable Context context) {
        if (sInstance == null) {
            synchronized (LocalMarkovPrefetcher.class) {
                if (sInstance == null) {
                    File f = context != null ? new File(context.getCacheDir(), FILE_NAME) : null;
                    sInstance = new LocalMarkovPrefetcher(f);
                }
            }
        }
        return sInstance;
    }

    /** Package-visible constructor for isolated unit tests. */
    LocalMarkovPrefetcher(@Nullable File backingFile) {
        this.backingFile = backingFile;
        loadSync();
    }

    public synchronized void recordTransition(int fromSectionId, int toSectionId, int timeBucket) {
        int fromIdx = indexOfSection(fromSectionId);
        int toIdx = indexOfSection(toSectionId);
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) {
            return;
        }
        int tb = Math.max(0, Math.min(TIME_BUCKETS - 1, timeBucket));
        int cell = (tb * N + fromIdx) * N + toIdx;
        if (counts[cell] < Short.MAX_VALUE - 1) {
            counts[cell]++;
        } else {
            // Exponential decay halving prevents integer overflow while keeping recency bias.
            int rowBase = (tb * N + fromIdx) * N;
            for (int j = 0; j < N; j++) {
                counts[rowBase + j] = (short) (counts[rowBase + j] >>> 1);
            }
            counts[cell]++;
        }
        persistAsync();
    }

    public synchronized void onSectionVisited(int sectionId) {
        int curIdx = indexOfSection(sectionId);
        if (curIdx < 0) {
            return;
        }
        if (lastSectionIdx >= 0 && lastSectionIdx != curIdx) {
            recordTransition(TRACKED_SECTIONS[lastSectionIdx], sectionId, currentTimeBucket());
        }
        lastSectionIdx = curIdx;
    }

    /**
     * Predicts the highest-probability next section ID from {@code fromSectionId} in {@code timeBucket},
     * or returns {@code -1} if below confidence threshold.
     */
    public synchronized int predictNextSection(int fromSectionId, int timeBucket) {
        int fromIdx = indexOfSection(fromSectionId);
        if (fromIdx < 0) {
            return -1;
        }
        int tb = Math.max(0, Math.min(TIME_BUCKETS - 1, timeBucket));
        int rowBase = (tb * N + fromIdx) * N;
        int total = 0;
        int bestIdx = -1;
        int bestCount = 0;
        for (int j = 0; j < N; j++) {
            int c = counts[rowBase + j] & 0xFFFF;
            total += c;
            if (c > bestCount) {
                bestCount = c;
                bestIdx = j;
            }
        }
        if (total < MIN_OBSERVATIONS || bestIdx < 0) {
            return -1;
        }
        // Laplace-smoothed probability P(best | from, timeBucket)
        double prob = (bestCount + 1.0) / (total + (N - 1.0));
        return prob >= CONFIDENCE_THRESHOLD ? TRACKED_SECTIONS[bestIdx] : -1;
    }

    public int predictNextSectionNow(int fromSectionId) {
        return predictNextSection(fromSectionId, currentTimeBucket());
    }

    public static int currentTimeBucket() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return (hour / 6) & 3;
    }

    private static int indexOfSection(int sectionId) {
        for (int i = 0; i < N; i++) {
            if (TRACKED_SECTIONS[i] == sectionId) {
                return i;
            }
        }
        return -1;
    }

    private void loadSync() {
        if (backingFile == null || !backingFile.exists()) {
            return;
        }
        try (DataInputStream dis = new DataInputStream(new FileInputStream(backingFile))) {
            if (dis.readInt() != MAGIC) {
                return;
            }
            int len = dis.readInt();
            if (len != counts.length) {
                return;
            }
            for (int i = 0; i < len; i++) {
                counts[i] = dis.readShort();
            }
        } catch (Throwable ignored) {
            // Corrupt or partial cache file: start fresh cleanly.
        }
    }

    private void persistAsync() {
        if (backingFile == null) {
            return;
        }
        final short[] snap = counts.clone();
        IO_EXEC.execute(() -> {
            File tmp = new File(backingFile.getParentFile(), FILE_NAME + ".tmp");
            try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(tmp))) {
                dos.writeInt(MAGIC);
                dos.writeInt(snap.length);
                for (short c : snap) {
                    dos.writeShort(c);
                }
                dos.flush();
            } catch (Throwable ignored) {
                tmp.delete();
                return;
            }
            if (backingFile.exists()) {
                backingFile.delete();
            }
            tmp.renameTo(backingFile);
        });
    }
}
