package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Compact primitive-array secondary subtitle cue store for Dual Subtitles (Original + Secondary stacked).
 * Stores cues in flat parallel primitive arrays (long[] startMs, long[] endMs, String[] text) with
 * O(log n) binary search lookup and zero per-frame allocations.
 */
public final class DualSubtitleHelper {
    private long[] mStartMs = new long[0];
    private long[] mEndMs = new long[0];
    private String[] mTexts = new String[0];
    private int mCount;

    public synchronized void clear() {
        mCount = 0;
        mStartMs = new long[0];
        mEndMs = new long[0];
        mTexts = new String[0];
    }

    public synchronized boolean hasCues() {
        return mCount > 0;
    }

    /**
     * Parses YouTube timedtext XML (<text start="1.23" dur="2.5">...</text>) directly into primitive arrays.
     */
    public synchronized void loadFromTimedTextXml(@Nullable String xml) {
        clear();
        if (xml == null || xml.isEmpty()) {
            return;
        }
        int cap = 64;
        long[] starts = new long[cap];
        long[] ends = new long[cap];
        String[] texts = new String[cap];
        int count = 0;

        int pos = 0;
        final int len = xml.length();
        while (pos < len) {
            int tagStart = xml.indexOf("<text ", pos);
            if (tagStart < 0) break;
            int tagEnd = xml.indexOf('>', tagStart);
            if (tagEnd < 0) break;
            int closeTag = xml.indexOf("</text>", tagEnd);
            if (closeTag < 0) break;

            String attrs = xml.substring(tagStart + 6, tagEnd);
            double startSec = parseAttrDouble(attrs, "start");
            double durSec = parseAttrDouble(attrs, "dur");
            if (startSec >= 0.0) {
                long sMs = Math.round(startSec * 1000.0);
                long eMs = sMs + Math.max(800L, Math.round((durSec > 0 ? durSec : 2.5) * 1000.0));
                String rawText = unescapeXml(xml.substring(tagEnd + 1, closeTag)).trim();
                if (!rawText.isEmpty()) {
                    if (count == cap) {
                        cap *= 2;
                        starts = Arrays.copyOf(starts, cap);
                        ends = Arrays.copyOf(ends, cap);
                        texts = Arrays.copyOf(texts, cap);
                    }
                    starts[count] = sMs;
                    ends[count] = eMs;
                    texts[count] = rawText;
                    count++;
                }
            }
            pos = closeTag + 7;
        }

        mStartMs = count == cap ? starts : Arrays.copyOf(starts, count);
        mEndMs = count == cap ? ends : Arrays.copyOf(ends, count);
        mTexts = count == cap ? texts : Arrays.copyOf(texts, count);
        mCount = count;
    }

    /** O(log n) binary search for the active secondary subtitle line at positionMs. */
    @Nullable
    public synchronized String findCueAt(long positionMs) {
        if (mCount == 0 || positionMs < 0L) {
            return null;
        }
        int lo = 0;
        int hi = mCount - 1;
        int candidate = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (mStartMs[mid] <= positionMs) {
                candidate = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (candidate >= 0 && positionMs <= mEndMs[candidate]) {
            return mTexts[candidate];
        }
        return null;
    }

    private static double parseAttrDouble(String attrs, String name) {
        String key = name + "=\"";
        int idx = attrs.indexOf(key);
        if (idx < 0) return -1.0;
        int start = idx + key.length();
        int end = attrs.indexOf('"', start);
        if (end <= start) return -1.0;
        try {
            return Double.parseDouble(attrs.substring(start, end));
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    private static String unescapeXml(String s) {
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("\n", " ");
    }
}
