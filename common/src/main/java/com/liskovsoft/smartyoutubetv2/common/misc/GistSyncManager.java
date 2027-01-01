package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.FeedHygieneData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HomeRowComposerData;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Zero-Server Cross-Device Sync via Private GitHub Gist (pure java.net.HttpURLConnection, 0 dependencies).
 * Syncs SmartTube Debloated UX/Hygiene settings JSON across multiple TVs using only the user's own PAT.
 */
public final class GistSyncManager {
    private static final String TAG = GistSyncManager.class.getSimpleName();
    private static final String FILENAME = "smarttube_debloated_sync.json";

    private GistSyncManager() {}

    public static String exportSyncJson(Context context) {
        try {
            CardStyleData style = CardStyleData.instance(context);
            FeedHygieneData hygiene = FeedHygieneData.instance(context);
            HomeRowComposerData home = HomeRowComposerData.instance(context);

            JSONObject root = new JSONObject();
            root.put("skin", style.getSkin());
            root.put("accentIndex", style.getAccentIndex());
            root.put("oledBlack", style.isOledBlackCanvas());
            root.put("fixedHorizon", style.isFixedHorizonFocusEnabled());
            root.put("blockedKeywords", hygiene.getBlockedKeywordsRaw());
            root.put("maxAgeDays", hygiene.getMaxAgeDays());
            root.put("hideHomeMixes", hygiene.isHideHomeMixesEnabled());
            root.put("hideAiLabeled", hygiene.isHideAiLabeledEnabled());
            root.put("hideShortsEverywhere", hygiene.isHideShortsEverywhereEnabled());
            root.put("showSubsRow", home.isShowSubscriptionsRow());
            root.put("showHistoryRow", home.isShowHistoryRow());
            root.put("showWatchLaterRow", home.isShowWatchLaterRow());
            return root.toString(2);
        } catch (Exception e) {
            Log.e(TAG, "Export sync JSON failed: %s", e.getMessage());
            return "{}";
        }
    }

    public static boolean importSyncJson(Context context, String jsonStr) {
        if (jsonStr == null || jsonStr.trim().isEmpty()) {
            return false;
        }
        try {
            JSONObject root = new JSONObject(jsonStr);
            CardStyleData style = CardStyleData.instance(context);
            FeedHygieneData hygiene = FeedHygieneData.instance(context);
            HomeRowComposerData home = HomeRowComposerData.instance(context);

            if (root.has("skin")) style.setSkin(root.getInt("skin"));
            if (root.has("accentIndex")) style.setAccentIndex(root.getInt("accentIndex"));
            if (root.has("oledBlack")) style.setOledBlackCanvas(root.getBoolean("oledBlack"));
            if (root.has("fixedHorizon")) style.setFixedHorizonFocusEnabled(root.getBoolean("fixedHorizon"));
            if (root.has("blockedKeywords")) hygiene.setBlockedKeywordsRaw(root.getString("blockedKeywords"));
            if (root.has("maxAgeDays")) hygiene.setMaxAgeDays(root.getInt("maxAgeDays"));
            if (root.has("hideHomeMixes")) hygiene.setHideHomeMixesEnabled(root.getBoolean("hideHomeMixes"));
            if (root.has("hideAiLabeled")) hygiene.setHideAiLabeledEnabled(root.getBoolean("hideAiLabeled"));
            if (root.has("hideShortsEverywhere")) hygiene.setHideShortsEverywhereEnabled(root.getBoolean("hideShortsEverywhere"));
            if (root.has("showSubsRow")) home.setShowSubscriptionsRow(root.getBoolean("showSubsRow"));
            if (root.has("showHistoryRow")) home.setShowHistoryRow(root.getBoolean("showHistoryRow"));
            if (root.has("showWatchLaterRow")) home.setShowWatchLaterRow(root.getBoolean("showWatchLaterRow"));
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Import sync JSON failed: %s", e.getMessage());
            return false;
        }
    }

    /** Creates or updates a private GitHub Gist and returns the Gist ID, or null on error. */
    public static String pushToGist(Context context, String githubPat, String existingGistId) {
        if (githubPat == null || githubPat.trim().isEmpty()) {
            return null;
        }
        try {
            boolean update = existingGistId != null && !existingGistId.trim().isEmpty();
            String endpoint = update
                    ? "https://api.github.com/gists/" + existingGistId.trim()
                    : "https://api.github.com/gists";
            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod(update ? "PATCH" : "POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + githubPat.trim());
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");

            JSONObject fileObj = new JSONObject();
            fileObj.put("content", exportSyncJson(context));
            JSONObject files = new JSONObject();
            files.put(FILENAME, fileObj);
            JSONObject payload = new JSONObject();
            payload.put("description", "SmartTube Debloated Cross-Device Sync");
            payload.put("public", false);
            payload.put("files", files);

            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                String resp = readAll(conn.getInputStream());
                return new JSONObject(resp).optString("id", existingGistId);
            }
            return null;
        } catch (Exception e) {
            Log.e(TAG, "Push Gist failed: %s", e.getMessage());
            return null;
        }
    }

    /** Pulls and imports settings JSON from a private GitHub Gist. */
    public static boolean pullFromGist(Context context, String githubPat, String gistId) {
        if (gistId == null || gistId.trim().isEmpty()) {
            return false;
        }
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL("https://api.github.com/gists/" + gistId.trim()).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            if (githubPat != null && !githubPat.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + githubPat.trim());
            }
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            if (conn.getResponseCode() >= 200 && conn.getResponseCode() < 300) {
                JSONObject resp = new JSONObject(readAll(conn.getInputStream()));
                JSONObject files = resp.optJSONObject("files");
                if (files != null && files.has(FILENAME)) {
                    String content = files.getJSONObject(FILENAME).optString("content", "");
                    return importSyncJson(context, content);
                }
            }
            return false;
        } catch (Exception e) {
            Log.e(TAG, "Pull Gist failed: %s", e.getMessage());
            return false;
        }
    }

    private static String readAll(InputStream is) throws Exception {
        StringBuilder sb = new StringBuilder(1024);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
