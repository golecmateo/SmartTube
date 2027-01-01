package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AboutSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AccountSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AutoFrameRateSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.BackupSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.DeArrowSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.GeneralSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.LanguageSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.MainUISettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.PlayerSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.RemoteControlSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.SearchSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.SponsorBlockSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.SubtitleSettingsPresenter;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * #5412: Lazy flat fuzzy settings search index (< 35 KB while searching, 0 B pinned during playback).
 * Uses a zero-allocation ASCII subsequence scorer with prefix, word-boundary, and consecutive-run bonuses.
 */
public final class FuzzySettingsIndex {
    public interface Action {
        void open(Context context);
    }

    public static final class Entry {
        public final String title;
        public final String category;
        public final String keywords;
        public final Action action;

        public Entry(String title, String category, String keywords, Action action) {
            this.title = title;
            this.category = category;
            this.keywords = keywords;
            this.action = action;
        }

        public String displayLabel() {
            return category + " > " + title;
        }
    }

    public static final class Match {
        public final Entry entry;
        public final int score;

        Match(Entry entry, int score) {
            this.entry = entry;
            this.score = score;
        }
    }

    private static WeakReference<List<Entry>> sCachedIndex = new WeakReference<>(null);

    private FuzzySettingsIndex() {}

    public static List<Entry> getIndex() {
        List<Entry> list = sCachedIndex.get();
        if (list != null) {
            return list;
        }
        list = buildIndex();
        sCachedIndex = new WeakReference<>(list);
        return list;
    }

    public static void clearCache() {
        sCachedIndex = new WeakReference<>(null);
    }

    /**
     * Zero-allocation case-insensitive ASCII subsequence scorer.
     * Returns 0 if query is not a subsequence of target; higher positive scores rank better.
     */
    public static int scoreSubsequence(char[] queryLower, String target) {
        if (queryLower == null || queryLower.length == 0 || target == null || target.isEmpty()) {
            return 0;
        }
        final int qLen = queryLower.length;
        final int tLen = target.length();
        if (qLen > tLen) {
            return 0;
        }

        int qi = 0;
        int score = 0;
        int consecutive = 0;
        boolean prevWasSep = true;

        for (int ti = 0; ti < tLen && qi < qLen; ti++) {
            char tc = target.charAt(ti);
            if (tc >= 'A' && tc <= 'Z') {
                tc = (char) (tc + 32);
            }
            if (tc == queryLower[qi]) {
                int bonus = 10;
                if (ti == 0) {
                    bonus += 25;
                } else if (prevWasSep) {
                    bonus += 18;
                }
                if (consecutive > 0) {
                    bonus += 12 * Math.min(consecutive, 4);
                }
                score += bonus;
                consecutive++;
                qi++;
            } else {
                consecutive = 0;
            }
            prevWasSep = (tc == ' ' || tc == '/' || tc == '-' || tc == '_' || tc == ':' || tc == '(');
        }

        if (qi < qLen) {
            return 0;
        }
        // Prefer tighter/shorter targets when subsequence match quality ties.
        return Math.max(1, score - (tLen - qLen));
    }

    public static List<Entry> search(String rawQuery, int maxResults) {
        if (rawQuery == null) {
            return Collections.emptyList();
        }
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) {
            List<Entry> all = getIndex();
            return all.size() <= maxResults ? new ArrayList<>(all) : new ArrayList<>(all.subList(0, maxResults));
        }

        char[] qLower = new char[trimmed.length()];
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            qLower[i] = (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
        }

        List<Entry> entries = getIndex();
        List<Match> matches = new ArrayList<>();
        for (int i = 0, n = entries.size(); i < n; i++) {
            Entry e = entries.get(i);
            int sTitle = scoreSubsequence(qLower, e.title) * 2;
            int sCat = scoreSubsequence(qLower, e.category);
            int sKey = scoreSubsequence(qLower, e.keywords);
            int best = Math.max(sTitle, Math.max(sCat, sKey));
            if (best > 0) {
                matches.add(new Match(e, best));
            }
        }

        Collections.sort(matches, new Comparator<Match>() {
            @Override
            public int compare(Match a, Match b) {
                return Integer.compare(b.score, a.score);
            }
        });

        int count = Math.min(matches.size(), maxResults);
        List<Entry> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(matches.get(i).entry);
        }
        return result;
    }

    private static List<Entry> buildIndex() {
        List<Entry> list = new ArrayList<>(56);
        Action accounts = ctx -> AccountSettingsPresenter.instance(ctx).show();
        Action remote = ctx -> RemoteControlSettingsPresenter.instance(ctx).show();
        Action lang = ctx -> LanguageSettingsPresenter.instance(ctx).show();
        Action general = ctx -> GeneralSettingsPresenter.instance(ctx).show();
        Action mainUi = ctx -> MainUISettingsPresenter.instance(ctx).show();
        Action player = ctx -> PlayerSettingsPresenter.instance(ctx).show();
        Action quickToggles = ctx -> com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.QuickTogglesPresenter.instance(ctx).show();
        Action afr = ctx -> AutoFrameRateSettingsPresenter.instance(ctx).show();
        Action subs = ctx -> SubtitleSettingsPresenter.instance(ctx).show();
        Action search = ctx -> SearchSettingsPresenter.instance(ctx).show();
        Action sb = ctx -> SponsorBlockSettingsPresenter.instance(ctx).show();
        Action dearrow = ctx -> DeArrowSettingsPresenter.instance(ctx).show();
        Action backup = ctx -> BackupSettingsPresenter.instance(ctx).show();
        Action about = ctx -> AboutSettingsPresenter.instance(ctx).show();

        // Main UI & Themes & Feed Hygiene
        list.add(new Entry("Quick Toggles (Control Center)", "Quick Access", "quick toggles control center audio night mode sponsorblock shorts ai old", quickToggles));
        list.add(new Entry("Custom Home Rows & Reorder Home Rows", "User Interface", "custom home rows reorder move order subscriptions history watch later pin channel", mainUi));
        list.add(new Entry("Hide Old Videos, AI-Labeled Videos & Shorts Everywhere", "User Interface", "hide old age days ai synthetic generated shorts everywhere not interested", mainUi));
        list.add(new Entry("Audio-Only Mode, Frame-by-Frame Stepping & Music Autoplay", "Video Player", "audio only frame step paused music autoplay zero video bandwidth", player));
        list.add(new Entry("YouTube Client Fallback Order", "Video Player", "client fallback order tv visionos web embed innertube playback", player));
        list.add(new Entry("Copy Settings Between Accounts", "Accounts", "copy settings account profile transfer sync", accounts));
        list.add(new Entry("Card Skin (Modern Cardless / Classic / Compact)", "User Interface", "skin modern cardless classic compact flat card design", mainUi));
        list.add(new Entry("OKLCH Theme Accent Colors & Pure OLED Black Canvas", "User Interface", "accent color oklch cyan emerald violet amber oled black", mainUi));
        list.add(new Entry("Custom Home Rows & Fixed Eye-Line Focus (35%)", "User Interface", "custom home rows subscriptions history watch later horizon focus", mainUi));
        list.add(new Entry("Color Scheme & Red AMOLED Theme", "User Interface", "theme dark black red amoled oled colors", mainUi));
        list.add(new Entry("Rounded Card Corners & Card Style", "User Interface", "cards corners multiline scroll thumbnail", mainUi));
        list.add(new Entry("Slim Collapsible Sidebar Rail", "User Interface", "sidebar rail slim compact icon collapse", mainUi));
        list.add(new Entry("UI Scale & Video Grid Scale", "User Interface", "scale zoom size density grid cards", mainUi));
        list.add(new Entry("Card Video Previews", "User Interface", "preview autoplay animated webp hover", mainUi));
        list.add(new Entry("Feed Hygiene: Blocked Keywords", "User Interface", "block keyword filter hide title word", mainUi));
        list.add(new Entry("Feed Hygiene: Watch Until / Bedtime Filter", "User Interface", "bedtime duration max length watch until sleep", mainUi));
        list.add(new Entry("Feed Hygiene: Hide Home Mixes & Playlist Sort", "User Interface", "mix playlist shorts watch later sort duration", mainUi));

        // Player & Seek & OLED Clock & Audio/Video
        list.add(new Entry("Video Presets, Resolution & Codecs (VP9 / AV1 / AVC)", "Video Player", "quality resolution 4k 1080p 60fps hdr vp9 av1 avc codec", player));
        list.add(new Entry("Video Buffer Size & Network Engine", "Video Player", "buffer low medium high ram sabr dash okhttp", player));
        list.add(new Entry("Playback Speed & Remember Speed", "Video Player", "speed playback rate remember debounce", player));
        list.add(new Entry("Audio Language, Pitch & Volume Boost", "Video Player", "audio volume boost pitch language track original dub", player));
        list.add(new Entry("Late-Night Cinema Mode (Dialogue DRC)", "Video Player", "night mode cinema dialogue drc compressor loud quiet audio", player));
        list.add(new Entry("Auto Per-Device Audio Sync (BT / HDMI ARC)", "Video Player", "bluetooth audio sync delay hdmi arc earc usb speaker lip", player));
        list.add(new Entry("Tunneled Playback & Developer Tweaks", "Video Player", "tunnel tunneled hardware decoder tweaks debug", player));
        list.add(new Entry("Stealth Seek Pill & Seek Interval", "Video Player", "seek stealth pill rewind forward step interval", player));
        list.add(new Entry("Auto-Hide Pause HUD & Controls Timeout", "Video Player", "hud overlay controls hide timeout pause", player));
        list.add(new Entry("OLED Clock Opacity, Pixel Shift & HUD-Only Mode", "Video Player", "clock time oled opacity shift burn-in ending", player));
        list.add(new Entry("Bottom Hairline Progress Bar", "Video Player", "hairline progress bar bottom 2px", player));
        list.add(new Entry("Hide YouTube AI Auto-Chapters", "Video Player", "chapters ai auto chapter markers", player));
        list.add(new Entry("Exclude Grouped Channels from Subscriptions", "Video Player", "subscriptions group exclude channels", player));
        list.add(new Entry("Background Playback & Sleep Timer", "Video Player", "background audio screen off pip sleep timer", player));
        list.add(new Entry("Player Buttons & Aspect Ratio", "Video Player", "buttons toolbar aspect zoom crop stretch", player));

        // Subtitles
        list.add(new Entry("Subtitle Language, Original Language & Style", "Subtitles", "subtitles captions cc language font size color original", subs));

        // Auto Frame Rate
        list.add(new Entry("Auto Frame Rate (AFR) & Refresh Rate Switching", "Auto Frame Rate", "afr fps hz refresh rate 24fps 60hz hdmi switch", afr));

        // SponsorBlock
        list.add(new Entry("SponsorBlock Categories & Skip Behavior", "SponsorBlock", "sponsorblock sponsor intro outro selfpromo skip segment", sb));

        // DeArrow
        list.add(new Entry("DeArrow Titles & Thumbnails", "DeArrow", "dearrow clickbait title thumbnail casual", dearrow));

        // General
        list.add(new Entry("Sidebar Sections & Boot Section", "General", "sections sidebar boot startup home subscriptions history", general));
        list.add(new Entry("Hide Shorts, Upcoming & Watched Videos", "General", "shorts upcoming streams watched hide filter", general));
        list.add(new Entry("App Lock Password & Child Mode", "General", "password pin lock child protect", general));
        list.add(new Entry("Proxy, DNS & Conscrypt Network Settings", "General", "proxy dns conscrypt network ipv4 ipv6", general));

        // Accounts, Language, Remote, Search, Backup, About
        list.add(new Entry("Sign In, Switch Accounts & QR Login", "Accounts", "account login sign in qr oauth profile", accounts));
        list.add(new Entry("App Language & YouTube Country", "Language", "language locale country region", lang));
        list.add(new Entry("Link with TV Code (YouTube Cast / Lounge)", "Remote Control", "cast lounge tv code phone remote link", remote));
        list.add(new Entry("Phone Companion (LAN Browser)", "Remote Control", "lan companion phone browser keyboard url qr wifi 8765", remote));
        list.add(new Entry("Voice Search, Keyboard & Search History", "Search", "search voice mic keyboard history", search));
        list.add(new Entry("Backup & Restore Settings (Local / Google Drive)", "Backup", "backup restore export import zip gdrive", backup));
        list.add(new Entry("Check for Updates, Version & Changelog", "About", "update version changelog release github", about));

        return Collections.unmodifiableList(list);
    }
}
