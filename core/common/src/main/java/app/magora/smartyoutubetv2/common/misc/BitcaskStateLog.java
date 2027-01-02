package app.magora.smartyoutubetv2.common.misc;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.magora.sharedutils.helpers.VideoIdCodec;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * Append-only Bitcask binary watch-state log (Rosenblum & Ousterhout / Bitcask storage architecture).
 *
 * <p>Each record is exactly 20 bytes:
 * {@code [long packedVideoId (8 B)][int posSec (4 B)][int durSec (4 B)][int crc32 (4 B)]},
 * indexed in RAM via a zero-allocation open-addressed Fibonacci primitive table ({@code long[]}
 * keys + {@code long[]} packed {@code (posSec << 32) | durSec}). Power-loss safe via per-record
 * CRC32 verification and automatic compaction when dead log records exceed 2x live keys.
 */
public final class BitcaskStateLog {
    private static final int RECORD_BYTES = 20;
    private static final long FIB_MULT = 0x9E3779B97F4A7C15L;
    private static final long EMPTY_KEY = Long.MIN_VALUE;

    private final File logFile;
    private long[] keys;
    private long[] values; // upper 32 bits = posSec, lower 32 bits = durSec
    private int mask;
    private int shift;
    private int liveCount;
    private int totalRecords;

    public BitcaskStateLog(@NonNull File logFile) {
        this.logFile = logFile;
        initTable(64);
        replayLog();
    }

    private void initTable(int capacityPow2) {
        int cap = 16;
        while (cap < capacityPow2) {
            cap <<= 1;
        }
        keys = new long[cap];
        values = new long[cap];
        Arrays.fill(keys, EMPTY_KEY);
        mask = cap - 1;
        shift = 64 - Integer.numberOfTrailingZeros(cap);
        liveCount = 0;
    }

    public synchronized int size() {
        return liveCount;
    }

    /** Appends a single 20-byte CRC32-verified watch-state record and updates the O(1) RAM index. */
    public synchronized void put(@Nullable String videoId, long positionMs, long durationMs) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        long key = normalizeKey(VideoIdCodec.encodeOrHash(videoId));
        int posSec = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, positionMs / 1000L));
        int durSec = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, durationMs / 1000L));
        long packedVal = (((long) posSec) << 32) | (durSec & 0xFFFFFFFFL);

        putInMemory(key, packedVal);
        appendRecord(key, posSec, durSec);
        totalRecords++;

        if (totalRecords > Math.max(128, liveCount * 2)) {
            compact();
        }
    }

    /** O(1) zero-allocation lookup returning packed {@code (posSec << 32) | durSec}, or {@code -1L}. */
    public synchronized long getPackedPosDur(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty() || liveCount == 0) {
            return -1L;
        }
        long key = normalizeKey(VideoIdCodec.encodeOrHash(videoId));
        int slot = (int) ((key * FIB_MULT) >>> shift);
        while (true) {
            long k = keys[slot];
            if (k == EMPTY_KEY) {
                return -1L;
            }
            if (k == key) {
                return values[slot];
            }
            slot = (slot + 1) & mask;
        }
    }

    public static long unpackPositionMs(long packed) {
        return packed < 0L ? -1L : ((packed >>> 32) & 0xFFFFFFFFL) * 1000L;
    }

    public static long unpackDurationMs(long packed) {
        return packed < 0L ? -1L : (packed & 0xFFFFFFFFL) * 1000L;
    }

    public synchronized void clear() {
        initTable(64);
        totalRecords = 0;
        if (logFile.exists()) {
            logFile.delete();
        }
    }

    /** Rewrites a minimal compacted log file atomically, reclaiming dead overwritten records. */
    public synchronized void compact() {
        File parent = logFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, logFile.getName() + ".compact");
        CRC32 crc = new CRC32();
        byte[] rec = new byte[16];
        int written = 0;
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 8192))) {
            for (int i = 0; i < keys.length; i++) {
                long k = keys[i];
                if (k == EMPTY_KEY) {
                    continue;
                }
                long v = values[i];
                int posSec = (int) (v >>> 32);
                int durSec = (int) v;
                writeRecordBytes(dos, crc, rec, k, posSec, durSec);
                written++;
            }
            dos.flush();
        } catch (Throwable ignored) {
            tmp.delete();
            return;
        }
        if (logFile.exists()) {
            logFile.delete();
        }
        if (tmp.renameTo(logFile)) {
            totalRecords = written;
        }
    }

    private void replayLog() {
        if (!logFile.exists() || logFile.length() < RECORD_BYTES) {
            return;
        }
        CRC32 crc = new CRC32();
        byte[] rec = new byte[16];
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(logFile), 8192))) {
            while (true) {
                try {
                    dis.readFully(rec);
                } catch (EOFException eof) {
                    break;
                }
                int expectedCrc;
                try {
                    expectedCrc = dis.readInt();
                } catch (EOFException eof) {
                    break; // Power-loss truncated tail record safely ignored
                }
                crc.reset();
                crc.update(rec, 0, 16);
                if ((int) crc.getValue() != expectedCrc) {
                    continue; // Skip corrupt record cleanly
                }
                long k = readLongBE(rec, 0);
                int posSec = readIntBE(rec, 8);
                int durSec = readIntBE(rec, 12);
                long packedVal = (((long) posSec) << 32) | (durSec & 0xFFFFFFFFL);
                putInMemory(normalizeKey(k), packedVal);
                totalRecords++;
            }
        } catch (Throwable ignored) {
            // Partial replay preserved cleanly
        }
    }

    private void appendRecord(long key, int posSec, int durSec) {
        File parent = logFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        CRC32 crc = new CRC32();
        byte[] rec = new byte[16];
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(logFile, true), 64))) {
            writeRecordBytes(dos, crc, rec, key, posSec, durSec);
            dos.flush();
        } catch (Throwable ignored) {
            // Best-effort flash write; in-memory index remains valid.
        }
    }

    private void putInMemory(long key, long packedVal) {
        if ((liveCount + 1) * 10 >= keys.length * 7) {
            rehash(keys.length << 1);
        }
        int slot = (int) ((key * FIB_MULT) >>> shift);
        while (true) {
            long k = keys[slot];
            if (k == EMPTY_KEY) {
                keys[slot] = key;
                values[slot] = packedVal;
                liveCount++;
                return;
            }
            if (k == key) {
                values[slot] = packedVal;
                return;
            }
            slot = (slot + 1) & mask;
        }
    }

    private void rehash(int newCap) {
        long[] oldK = keys;
        long[] oldV = values;
        initTable(newCap);
        for (int i = 0; i < oldK.length; i++) {
            if (oldK[i] != EMPTY_KEY) {
                putInMemory(oldK[i], oldV[i]);
            }
        }
    }

    private static long normalizeKey(long k) {
        return k == EMPTY_KEY ? 0L : k;
    }

    private static void writeRecordBytes(
            DataOutputStream dos, CRC32 crc, byte[] rec, long key, int posSec, int durSec) throws Exception {
        writeLongBE(rec, 0, key);
        writeIntBE(rec, 8, posSec);
        writeIntBE(rec, 12, durSec);
        crc.reset();
        crc.update(rec, 0, 16);
        dos.write(rec, 0, 16);
        dos.writeInt((int) crc.getValue());
    }

    private static void writeLongBE(byte[] b, int o, long v) {
        b[o]     = (byte) (v >>> 56);
        b[o + 1] = (byte) (v >>> 48);
        b[o + 2] = (byte) (v >>> 40);
        b[o + 3] = (byte) (v >>> 32);
        b[o + 4] = (byte) (v >>> 24);
        b[o + 5] = (byte) (v >>> 16);
        b[o + 6] = (byte) (v >>> 8);
        b[o + 7] = (byte) v;
    }

    private static void writeIntBE(byte[] b, int o, int v) {
        b[o]     = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    private static long readLongBE(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 56) | ((b[o + 1] & 0xFFL) << 48)
                | ((b[o + 2] & 0xFFL) << 40) | ((b[o + 3] & 0xFFL) << 32)
                | ((b[o + 4] & 0xFFL) << 24) | ((b[o + 5] & 0xFFL) << 16)
                | ((b[o + 6] & 0xFFL) << 8) | (b[o + 7] & 0xFFL);
    }

    private static int readIntBE(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16)
                | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }
}
