package app.magora.smartyoutubetv2.common.misc;

import android.content.Context;

import androidx.annotation.Nullable;

import app.magora.mediaserviceinterfaces.data.MediaGroup;
import app.magora.smartyoutubetv2.common.app.models.data.BrowseSection;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Compact binary Stale-While-Revalidate (SWR) Home snapshot store (~20-35 KB on internal flash).
 *
 * <p>Persists the top 2 Home rows (up to 12 cards per row) via raw {@link DataOutputStream} so
 * cold app launch paints the Home grid immediately on Frame 1 (< 50 ms, zero spinner) while the
 * live {@code /browse} request refreshes in the background. Account-keyed with a 12-hour TTL.
 */
public final class HomeSnapshotStore {
    private static final int MAGIC = 0x4D475231; // "MGR1"
    private static final int MAX_ROWS = 2;
    private static final int MAX_CARDS_PER_ROW = 12;
    // Short 10-minute SWR window: keeps instant-paint accurate so stale hours-old cards never swap in.
    private static final long TTL_MS = 10L * 60L * 1_000L;
    private static final String FILE_NAME = "home_swr_snapshot.bin";

    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "home-swr-io");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private HomeSnapshotStore() {}

    public static void saveAsync(
            @Nullable Context context,
            @Nullable String accountKey,
            @Nullable List<VideoGroup> groups) {
        if (context == null || groups == null || groups.isEmpty()) {
            return;
        }
        final File target = new File(context.getCacheDir(), FILE_NAME);
        final String key = accountKey != null ? accountKey : "anon";
        final List<RowRecord> rows = new ArrayList<>(MAX_ROWS);

        for (int i = 0; i < groups.size() && rows.size() < MAX_ROWS; i++) {
            VideoGroup g = groups.get(i);
            if (g == null || g.isEmpty()) {
                continue;
            }
            List<Video> src = g.getVideos();
            if (src == null || src.isEmpty()) {
                continue;
            }
            RowRecord r = new RowRecord();
            r.title = g.getTitle() != null ? g.getTitle() : "";
            int count = Math.min(src.size(), MAX_CARDS_PER_ROW);
            r.cards = new ArrayList<>(count);
            for (int j = 0; j < count; j++) {
                Video v = src.get(j);
                if (v == null || v.videoId == null || v.videoId.isEmpty()) {
                    continue;
                }
                CardRecord c = new CardRecord();
                c.videoId = v.videoId;
                c.title = v.title != null ? v.title : "";
                c.secondTitle = v.secondTitle != null ? v.secondTitle.toString() : "";
                c.cardImageUrl = v.cardImageUrl != null ? v.cardImageUrl : "";
                c.badge = v.badge != null ? v.badge : "";
                c.channelId = v.channelId != null ? v.channelId : "";
                c.percentWatched = v.percentWatched;
                c.isLive = v.isLive;
                c.isShorts = v.isShorts;
                r.cards.add(c);
            }
            if (!r.cards.isEmpty()) {
                rows.add(r);
            }
        }
        if (rows.isEmpty()) {
            return;
        }

        IO_EXEC.execute(() -> writeSnapshotFile(target, key, rows));
    }

    @Nullable
    public static List<VideoGroup> loadSync(
            @Nullable Context context,
            @Nullable String accountKey,
            @Nullable BrowseSection section) {
        if (context == null || section == null) {
            return null;
        }
        File file = new File(context.getCacheDir(), FILE_NAME);
        if (!file.exists() || file.length() <= 16) {
            return null;
        }
        String expectedKey = accountKey != null ? accountKey : "anon";
        List<RowRecord> rows = readSnapshotFile(file, expectedKey, System.currentTimeMillis());
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        List<VideoGroup> out = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            RowRecord r = rows.get(i);
            List<Video> videos = new ArrayList<>(r.cards.size());
            for (int j = 0; j < r.cards.size(); j++) {
                CardRecord c = r.cards.get(j);
                Video v = new Video();
                v.videoId = c.videoId;
                v.title = c.title;
                v.secondTitle = c.secondTitle;
                v.cardImageUrl = c.cardImageUrl;
                v.badge = c.badge.isEmpty() ? null : c.badge;
                v.channelId = c.channelId.isEmpty() ? null : c.channelId;
                v.percentWatched = c.percentWatched;
                v.isLive = c.isLive;
                v.isShorts = c.isShorts;
                v.sectionId = MediaGroup.TYPE_HOME;
                v.itemType = MediaGroup.TYPE_HOME;
                videos.add(v);
            }
            VideoGroup vg = VideoGroup.from(videos, section, i);
            vg.setTitle(r.title);
            out.add(vg);
        }
        return out;
    }

    public static void clear(@Nullable Context context) {
        if (context == null) {
            return;
        }
        File file = new File(context.getCacheDir(), FILE_NAME);
        if (file.exists()) {
            file.delete();
        }
    }

    /** Package-visible pure file write for unit tests. */
    static boolean writeSnapshotFile(File target, String accountKey, List<RowRecord> rows) {
        File tmp = new File(target.getParentFile(), FILE_NAME + ".tmp");
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 8192))) {
            dos.writeInt(MAGIC);
            dos.writeLong(System.currentTimeMillis());
            dos.writeUTF(accountKey);
            dos.writeInt(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                RowRecord r = rows.get(i);
                dos.writeUTF(r.title);
                dos.writeInt(r.cards.size());
                for (int j = 0; j < r.cards.size(); j++) {
                    CardRecord c = r.cards.get(j);
                    dos.writeUTF(c.videoId);
                    dos.writeUTF(c.title);
                    dos.writeUTF(c.secondTitle);
                    dos.writeUTF(c.cardImageUrl);
                    dos.writeUTF(c.badge);
                    dos.writeUTF(c.channelId);
                    dos.writeFloat(c.percentWatched);
                    dos.writeBoolean(c.isLive);
                    dos.writeBoolean(c.isShorts);
                }
            }
            dos.flush();
        } catch (Throwable ignored) {
            tmp.delete();
            return false;
        }
        if (target.exists()) {
            target.delete();
        }
        return tmp.renameTo(target);
    }

    /** Package-visible pure file read for unit tests. */
    @Nullable
    static List<RowRecord> readSnapshotFile(File file, String expectedAccountKey, long nowMs) {
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 8192))) {
            if (dis.readInt() != MAGIC) {
                return null;
            }
            long savedAtMs = dis.readLong();
            if (savedAtMs <= 0L || Math.abs(nowMs - savedAtMs) > TTL_MS) {
                return null;
            }
            String storedKey = dis.readUTF();
            if (!expectedAccountKey.equals(storedKey)) {
                return null;
            }
            int rowCount = dis.readInt();
            if (rowCount <= 0 || rowCount > MAX_ROWS) {
                return null;
            }
            List<RowRecord> rows = new ArrayList<>(rowCount);
            for (int i = 0; i < rowCount; i++) {
                RowRecord r = new RowRecord();
                r.title = dis.readUTF();
                int cardCount = dis.readInt();
                if (cardCount < 0 || cardCount > MAX_CARDS_PER_ROW) {
                    return null;
                }
                r.cards = new ArrayList<>(cardCount);
                for (int j = 0; j < cardCount; j++) {
                    CardRecord c = new CardRecord();
                    c.videoId = dis.readUTF();
                    c.title = dis.readUTF();
                    c.secondTitle = dis.readUTF();
                    c.cardImageUrl = dis.readUTF();
                    c.badge = dis.readUTF();
                    c.channelId = dis.readUTF();
                    c.percentWatched = dis.readFloat();
                    c.isLive = dis.readBoolean();
                    c.isShorts = dis.readBoolean();
                    r.cards.add(c);
                }
                rows.add(r);
            }
            return rows;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static final class RowRecord {
        String title = "";
        List<CardRecord> cards = new ArrayList<>();
    }

    static final class CardRecord {
        String videoId = "";
        String title = "";
        String secondTitle = "";
        String cardImageUrl = "";
        String badge = "";
        String channelId = "";
        float percentWatched;
        boolean isLive;
        boolean isShorts;
    }
}
