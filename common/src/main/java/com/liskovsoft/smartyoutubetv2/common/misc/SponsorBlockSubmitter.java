package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * #6048: Lightweight in-player SponsorBlock segment submission & quick upvote/downvote client.
 * Reuses SmartTube's shared OkHttpClient (zero extra connection pools or background threads).
 */
public final class SponsorBlockSubmitter {
    private static final String TAG = SponsorBlockSubmitter.class.getSimpleName();
    private static final String PREF_SB_USER_ID = "sb_anonymous_user_id_v1";
    private static final String SUBMIT_URL = "https://sponsor.ajay.app/api/skipSegments";
    private static final String VOTE_URL = "https://sponsor.ajay.app/api/voteOnSponsorTime";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    public interface Callback {
        void onResult(boolean success, String message);
    }

    private SponsorBlockSubmitter() {}

    public static String getOrCreateUserId(Context context) {
        if (context == null) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        AppPrefs prefs = AppPrefs.instance(context);
        String id = prefs.getData(PREF_SB_USER_ID);
        if (id == null || id.length() < 30) {
            id = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").substring(0, 36);
            prefs.setData(PREF_SB_USER_ID, id);
        }
        return id;
    }

    public static String buildSubmitPayload(String videoId, double startSec, double endSec,
                                            String category, double videoDurationSec, String userId) {
        return String.format(Locale.US,
                "{\"videoID\":\"%s\",\"userID\":\"%s\",\"videoDuration\":%.3f,"
                        + "\"segments\":[{\"segment\":[%.3f,%.3f],\"category\":\"%s\",\"actionType\":\"skip\"}]}",
                escapeJson(videoId),
                escapeJson(userId),
                Math.max(0.0, videoDurationSec),
                Math.max(0.0, startSec),
                Math.max(startSec + 0.1, endSec),
                escapeJson(category));
    }

    public static void submitSegmentAsync(Context context, String videoId, long startMs, long endMs,
                                          String category, long durationMs, Callback callback) {
        if (videoId == null || videoId.isEmpty() || endMs <= startMs || category == null) {
            if (callback != null) {
                callback.onResult(false, "Invalid segment range");
            }
            return;
        }
        final String userId = getOrCreateUserId(context);
        final String payload = buildSubmitPayload(
                videoId, startMs / 1000.0, endMs / 1000.0, category, durationMs / 1000.0, userId);

        new Thread(() -> {
            try {
                OkHttpClient client = OkHttpManager.instance().getClient();
                Request req = new Request.Builder()
                        .url(SUBMIT_URL)
                        .post(RequestBody.create(JSON, payload))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    boolean ok = resp.isSuccessful();
                    String msg = ok ? "Segment submitted to SponsorBlock" : ("SponsorBlock HTTP " + resp.code());
                    if (callback != null) {
                        callback.onResult(ok, msg);
                    }
                }
            } catch (IOException e) {
                Log.e(TAG, "SponsorBlock submit failed: %s", e.getMessage());
                if (callback != null) {
                    callback.onResult(false, "Submit failed: " + e.getMessage());
                }
            }
        }, "sb-submit").start();
    }

    /**
     * @param voteType 1 = upvote, 0 = downvote
     */
    public static void voteSegmentAsync(Context context, String uuid, int voteType, Callback callback) {
        if (uuid == null || uuid.isEmpty()) {
            if (callback != null) {
                callback.onResult(false, "No segment UUID to vote on");
            }
            return;
        }
        final String userId = getOrCreateUserId(context);
        final String url = VOTE_URL + "?UUID=" + uuid + "&userID=" + userId + "&type=" + voteType;

        new Thread(() -> {
            try {
                OkHttpClient client = OkHttpManager.instance().getClient();
                Request req = new Request.Builder()
                        .url(url)
                        .post(RequestBody.create(null, new byte[0]))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    boolean ok = resp.isSuccessful();
                    String msg = ok
                            ? (voteType == 1 ? "Upvoted segment" : "Downvoted segment")
                            : ("Vote HTTP " + resp.code());
                    if (callback != null) {
                        callback.onResult(ok, msg);
                    }
                }
            } catch (IOException e) {
                Log.e(TAG, "SponsorBlock vote failed: %s", e.getMessage());
                if (callback != null) {
                    callback.onResult(false, "Vote failed: " + e.getMessage());
                }
            }
        }, "sb-vote").start();
    }

    private static String escapeJson(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
