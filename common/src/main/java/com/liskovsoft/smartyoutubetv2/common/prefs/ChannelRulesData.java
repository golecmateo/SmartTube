package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-Channel Intelligence Engine (#6531, #6680, #4220, #6726, #6172).
 * Persists compact per-channel bitflags + optional subtitle preference in one atomic file
 * (zero SharedPreferences XML churn, zero extra background threads).
 */
public final class ChannelRulesData {
    private static final String TAG = ChannelRulesData.class.getSimpleName();
    private static final String FILE_NAME = "channel_rules_v1.dat";
    private static final int MAX_CHANNELS = 512;

    /** #6531: Anti-AI-dub lock — force original audio track over dubbed tracks on this channel. */
    public static final int FLAG_ORIGINAL_AUDIO_LOCK = 1;
    /** #4220: 1-click SponsorBlock whitelist for this channel. */
    public static final int FLAG_SPONSORBLOCK_WHITELIST = 1 << 1;
    /** #6726: DeArrow Casual Mode — skip DeArrow title/thumbnail replacement on this channel. */
    public static final int FLAG_DEARROW_CASUAL_SKIP = 1 << 2;
    /** #6680: Remember last manually chosen subtitle language on this channel. */
    public static final int FLAG_REMEMBER_SUBTITLES = 1 << 3;

    public static final String SUB_OFF = "off";

    public static final class Rule {
        public int flags;
        public String subtitleLang; // null = global default, "off" = disabled, else ISO/title prefix

        Rule(int flags, String subtitleLang) {
            this.flags = flags;
            this.subtitleLang = subtitleLang;
        }

        boolean isEmpty() {
            return flags == 0 && (subtitleLang == null || subtitleLang.isEmpty());
        }
    }

    @SuppressLint("StaticFieldLeak")
    private static ChannelRulesData sInstance;
    private final File mStoreFile;
    private final Map<String, Rule> mRules = new HashMap<>();

    private ChannelRulesData(Context context) {
        mStoreFile = context != null ? new File(context.getFilesDir(), FILE_NAME) : null;
        load();
    }

    // Package-private for unit tests without Android Context
    ChannelRulesData(File storeFile) {
        mStoreFile = storeFile;
        load();
    }

    public static synchronized ChannelRulesData instance(Context context) {
        if (sInstance == null) {
            sInstance = new ChannelRulesData(context.getApplicationContext());
        }
        return sInstance;
    }

    public synchronized boolean hasFlag(String channelId, int flag) {
        if (channelId == null || channelId.isEmpty()) {
            return false;
        }
        Rule r = mRules.get(channelId);
        return r != null && (r.flags & flag) != 0;
    }

    public synchronized void setFlag(String channelId, int flag, boolean enabled) {
        if (channelId == null || channelId.isEmpty()) {
            return;
        }
        Rule r = mRules.get(channelId);
        if (r == null) {
            if (!enabled) {
                return;
            }
            if (mRules.size() >= MAX_CHANNELS) {
                mRules.remove(mRules.keySet().iterator().next());
            }
            r = new Rule(0, null);
            mRules.put(channelId, r);
        }
        if (enabled) {
            r.flags |= flag;
        } else {
            r.flags &= ~flag;
        }
        if (r.isEmpty()) {
            mRules.remove(channelId);
        }
        persist();
    }

    public boolean isOriginalAudioLocked(String channelId) {
        return hasFlag(channelId, FLAG_ORIGINAL_AUDIO_LOCK);
    }

    public void setOriginalAudioLocked(String channelId, boolean locked) {
        setFlag(channelId, FLAG_ORIGINAL_AUDIO_LOCK, locked);
    }

    public boolean isSponsorBlockWhitelisted(String channelId) {
        return hasFlag(channelId, FLAG_SPONSORBLOCK_WHITELIST);
    }

    public void setSponsorBlockWhitelisted(String channelId, boolean whitelisted) {
        setFlag(channelId, FLAG_SPONSORBLOCK_WHITELIST, whitelisted);
    }

    public boolean isDeArrowSkipped(String channelId) {
        return hasFlag(channelId, FLAG_DEARROW_CASUAL_SKIP);
    }

    public void setDeArrowSkipped(String channelId, boolean skipped) {
        setFlag(channelId, FLAG_DEARROW_CASUAL_SKIP, skipped);
    }

    public boolean isRememberSubtitlesEnabled(String channelId) {
        return hasFlag(channelId, FLAG_REMEMBER_SUBTITLES);
    }

    public void setRememberSubtitlesEnabled(String channelId, boolean enabled) {
        setFlag(channelId, FLAG_REMEMBER_SUBTITLES, enabled);
        if (!enabled) {
            setSubtitleLanguage(channelId, null);
        }
    }

    public synchronized String getSubtitleLanguage(String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return null;
        }
        Rule r = mRules.get(channelId);
        return r != null ? r.subtitleLang : null;
    }

    public synchronized void setSubtitleLanguage(String channelId, String lang) {
        if (channelId == null || channelId.isEmpty()) {
            return;
        }
        String clean = lang != null ? lang.replace('\t', ' ').replace('\n', ' ').trim() : null;
        if (clean != null && clean.isEmpty()) {
            clean = null;
        }
        Rule r = mRules.get(channelId);
        if (r == null) {
            if (clean == null) {
                return;
            }
            if (mRules.size() >= MAX_CHANNELS) {
                mRules.remove(mRules.keySet().iterator().next());
            }
            r = new Rule(FLAG_REMEMBER_SUBTITLES, clean);
            mRules.put(channelId, r);
        } else {
            r.subtitleLang = clean;
            if (r.isEmpty()) {
                mRules.remove(channelId);
            }
        }
        persist();
    }

    /**
     * #6531: Picks the best non-dubbed ("original") audio track from available formats.
     * Prefers explicit "original" tags, then rejects "dubbed" / "auto-dubbed" tracks.
     */
    public static FormatItem pickOriginalAudioFormat(List<FormatItem> audioFormats) {
        if (audioFormats == null || audioFormats.isEmpty()) {
            return null;
        }
        FormatItem bestOriginal = null;
        FormatItem bestNonDub = null;
        for (FormatItem item : audioFormats) {
            if (item == null || item.isDefault()) {
                continue;
            }
            String lang = item.getLanguage();
            String lower = lang != null ? lang.toLowerCase() : "";
            boolean isOrig = lower.contains("original");
            boolean isDub = lower.contains("dubbed") || lower.contains("dub");
            if (isOrig) {
                if (bestOriginal == null) {
                    bestOriginal = item;
                }
            } else if (!isDub) {
                if (bestNonDub == null) {
                    bestNonDub = item;
                }
            }
        }
        return bestOriginal != null ? bestOriginal : bestNonDub;
    }

    /**
     * #6680: Matches a remembered channel subtitle language using manual-first -> auto-generated fallback.
     */
    public static FormatItem pickSubtitleForLanguage(List<FormatItem> subtitleFormats, String preferredLang) {
        if (subtitleFormats == null || preferredLang == null || preferredLang.isEmpty()) {
            return null;
        }
        if (SUB_OFF.equalsIgnoreCase(preferredLang)) {
            return FormatItem.SUBTITLE_NONE;
        }
        String target = preferredLang.toLowerCase();
        FormatItem autoMatch = null;
        for (FormatItem item : subtitleFormats) {
            if (item == null || item.isDefault()) {
                continue;
            }
            String lang = item.getLanguage();
            if (lang == null) {
                continue;
            }
            String lower = lang.toLowerCase();
            if (lower.startsWith(target) || lower.contains(target)) {
                boolean isAuto = lower.contains("auto") || lower.contains("generated");
                if (!isAuto) {
                    return item; // Manual track wins immediately
                }
                if (autoMatch == null) {
                    autoMatch = item;
                }
            }
        }
        return autoMatch;
    }

    private synchronized void load() {
        if (mStoreFile == null || !mStoreFile.exists()) {
            return;
        }
        try {
            String raw = FileHelpers.getFileContents(mStoreFile);
            if (raw == null || raw.isEmpty()) {
                return;
            }
            int start = 0;
            int len = raw.length();
            while (start < len) {
                int end = raw.indexOf('\n', start);
                if (end < 0) {
                    end = len;
                }
                String line = raw.substring(start, end);
                start = end + 1;
                if (line.isEmpty()) {
                    continue;
                }
                int t1 = line.indexOf('\t');
                if (t1 <= 0) {
                    continue;
                }
                int t2 = line.indexOf('\t', t1 + 1);
                String chId = line.substring(0, t1);
                int flags = Integer.parseInt(t2 > t1 ? line.substring(t1 + 1, t2) : line.substring(t1 + 1));
                String sub = (t2 > t1 && t2 + 1 < line.length()) ? line.substring(t2 + 1) : null;
                Rule rule = new Rule(flags, sub);
                if (!rule.isEmpty()) {
                    mRules.put(chId, rule);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to load channel rules: %s", e.getMessage());
        }
    }

    private synchronized void persist() {
        if (mStoreFile == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder(mRules.size() * 32);
            for (Map.Entry<String, Rule> entry : mRules.entrySet()) {
                Rule r = entry.getValue();
                if (r.isEmpty()) {
                    continue;
                }
                sb.append(entry.getKey()).append('\t').append(r.flags);
                if (r.subtitleLang != null && !r.subtitleLang.isEmpty()) {
                    sb.append('\t').append(r.subtitleLang);
                }
                sb.append('\n');
            }
            FileHelpers.streamToFile(
                    new java.io.ByteArrayInputStream(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    mStoreFile);
        } catch (Exception e) {
            Log.e(TAG, "Failed to persist channel rules: %s", e.getMessage());
        }
    }
}
