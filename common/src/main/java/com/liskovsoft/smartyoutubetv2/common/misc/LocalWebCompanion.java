package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.FeedHygieneData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

/**
 * On-Demand Zero-Dependency Local-LAN Phone Companion (pure java.net.ServerSocket).
 * Strictly ephemeral: 0 bytes RAM, 0% CPU, and 0 open ports whenever closed.
 * Lets users scan a local offline QR code from any phone browser to type search queries,
 * paste YouTube URLs to play immediately, edit Blocked Keywords, or pick Card Skin / OKLCH Accent.
 */
public final class LocalWebCompanion {
    private static final String TAG = LocalWebCompanion.class.getSimpleName();
    private static final int PORT = 8765;
    private static final long AUTO_STOP_MS = 5L * 60_000L;
    private static final String PIN_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final Context mContext;
    private final String mPin;
    private volatile ServerSocket mServerSocket;
    private volatile boolean mRunning;
    private final Runnable mAutoStopTask = this::stop;

    public LocalWebCompanion(Context context) {
        mContext = context.getApplicationContext();
        mPin = generatePin();
    }

    public String startAndGetUrl() {
        stop();
        String ip = getLocalIpv4Address();
        try {
            ServerSocket ss = new ServerSocket(PORT);
            ss.setReuseAddress(true);
            mServerSocket = ss;
            mRunning = true;
            Utils.postDelayed(mAutoStopTask, AUTO_STOP_MS);
            new Thread(() -> acceptLoop(ss), "lan-companion").start();
            return "http://" + ip + ":" + PORT + "/" + mPin;
        } catch (IOException e) {
            Log.e(TAG, "Failed to start LAN companion: %s", e.getMessage());
            return null;
        }
    }

    public void stop() {
        mRunning = false;
        Utils.removeCallbacks(mAutoStopTask);
        ServerSocket ss = mServerSocket;
        mServerSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void acceptLoop(ServerSocket ss) {
        while (mRunning && !ss.isClosed()) {
            try (Socket client = ss.accept()) {
                client.setSoTimeout(5_000);
                handleClient(client);
            } catch (IOException e) {
                if (mRunning) {
                    Log.d(TAG, "Companion accept ended: %s", e.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket client) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        String reqLine = in.readLine();
        if (reqLine == null || reqLine.isEmpty()) {
            return;
        }
        String[] parts = reqLine.split(" ");
        if (parts.length < 2) {
            return;
        }
        String method = parts[0];
        String fullPath = parts[1];
        int contentLength = 0;
        String header;
        while ((header = in.readLine()) != null && !header.isEmpty()) {
            String low = header.toLowerCase(java.util.Locale.ROOT);
            if (low.startsWith("content-length:")) {
                try {
                    contentLength = Integer.parseInt(header.substring(15).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }

        int qIdx = fullPath.indexOf('?');
        String path = qIdx >= 0 ? fullPath.substring(0, qIdx) : fullPath;
        String query = qIdx >= 0 ? fullPath.substring(qIdx + 1) : "";

        if (!path.startsWith("/" + mPin)) {
            writeResponse(client.getOutputStream(), "403 Forbidden", "text/plain", "Invalid PIN");
            return;
        }

        if ("POST".equalsIgnoreCase(method) && path.endsWith("/restore")) {
            // Two-way zero-server backup restore: accept raw .zip up to 4 MB uploaded from phone browser.
            if (contentLength <= 0 || contentLength > 4 * 1024 * 1024) {
                writeResponse(client.getOutputStream(), "400 Bad Request", "text/plain", "Invalid backup size");
                return;
            }
            byte[] zipBytes = readRawBytes(client.getInputStream(), contentLength);
            int restored = restorePrefsZip(zipBytes);
            writeResponse(client.getOutputStream(), "200 OK", "text/plain; charset=utf-8",
                    restored > 0 ? ("Restored " + restored + " settings files. Restart app to apply.") : "No valid settings found in ZIP.");
            return;
        }

        Map<String, String> params = parseQuery(query);
        String statusMsg = "";

        if (path.endsWith("/gist-push")) {
            String pat = params.get("pat");
            String gid = params.get("gid");
            String outId = GistSyncManager.pushToGist(mContext, pat, gid);
            statusMsg = outId != null ? ("Synced to private GitHub Gist: " + outId) : "GitHub Gist push failed (check token)";
        } else if (path.endsWith("/gist-pull")) {
            String pat = params.get("pat");
            String gid = params.get("gid");
            boolean ok = GistSyncManager.pullFromGist(mContext, pat, gid);
            statusMsg = ok ? "Pulled settings from GitHub Gist! Restart app to refresh." : "GitHub Gist pull failed";
        } else if (path.endsWith("/search")) {
            String q = params.get("q");
            if (q != null && !q.trim().isEmpty()) {
                final String trimmed = q.trim();
                Utils.post(() -> SearchPresenter.instance(mContext).startSearch(trimmed));
                statusMsg = "Searching on TV: " + trimmed;
            }
        } else if (path.endsWith("/play")) {
            String vid = extractVideoId(params.get("u"));
            if (vid != null) {
                final String finalVid = vid;
                Utils.post(() -> PlaybackPresenter.instance(mContext).openVideo(finalVid));
                statusMsg = "Playing on TV: " + finalVid;
            } else {
                statusMsg = "Could not parse YouTube video ID";
            }
        } else if (path.endsWith("/keywords")) {
            String kw = params.get("k");
            FeedHygieneData.instance(mContext).setBlockedKeywordsRaw(kw != null ? kw : "");
            statusMsg = "Saved blocked keywords";
        } else if (path.endsWith("/backup")) {
            byte[] zipBytes = buildPrefsBackupZip();
            writeBinaryResponse(client.getOutputStream(), "application/zip",
                    "smarttube_debloated_backup.zip", zipBytes);
            return;
        } else if (path.endsWith("/export-queue")) {
            byte[] jsonBytes = buildQueueAndHygieneJson().getBytes(StandardCharsets.UTF_8);
            writeBinaryResponse(client.getOutputStream(), "application/json; charset=utf-8",
                    "smarttube_queue_export.json", jsonBytes);
            return;
        } else if (path.endsWith("/style")) {
            CardStyleData style = CardStyleData.instance(mContext);
            try {
                if (params.containsKey("skin")) {
                    style.setSkin(Integer.parseInt(params.get("skin")));
                }
                if (params.containsKey("accent")) {
                    style.setAccentIndex(Integer.parseInt(params.get("accent")));
                }
                statusMsg = "Updated TV theme (restart SmartTube to refresh all cards)";
            } catch (NumberFormatException ignored) {
            }
        }

        writeResponse(client.getOutputStream(), "200 OK", "text/html; charset=utf-8", buildHtml(statusMsg));
    }

    private String buildHtml(String statusMsg) {
        FeedHygieneData hygiene = FeedHygieneData.instance(mContext);
        CardStyleData style = CardStyleData.instance(mContext);
        StringBuilder sb = new StringBuilder(2048);
        sb.append("<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>")
          .append("<title>SmartTube Debloated Companion</title><style>")
          .append("body{font-family:system-ui,sans-serif;background:#0a0b0e;color:#eceff4;padding:16px;max-width:480px;margin:auto}")
          .append("h2{margin:8px 0 14px;color:#e53935}form{background:#12151c;padding:12px;border-radius:10px;margin-bottom:12px}")
          .append("input,select,button{width:100%;box-sizing:border-box;padding:10px;margin-top:6px;border-radius:8px;border:1px solid #2b3040;background:#1c202b;color:#fff;font-size:15px}")
          .append("button{background:#e53935;border:0;font-weight:700;cursor:pointer}.msg{padding:10px;background:#163022;border-radius:8px;margin-bottom:12px}")
          .append("</style></head><body><h2>SmartTube Debloated LAN Companion</h2>");
        if (statusMsg != null && !statusMsg.isEmpty()) {
            sb.append("<div class=msg>").append(escapeHtml(statusMsg)).append("</div>");
        }
        String base = "/" + mPin;
        sb.append("<form action='").append(base).append("/search'><b>Search on TV</b><input name=q placeholder='Type search query...'><button>Search</button></form>");
        sb.append("<form action='").append(base).append("/play'><b>Play YouTube URL / Video ID</b><input name=u placeholder='https://youtu.be/...'><button>Play Now</button></form>");
        sb.append("<form action='").append(base).append("/keywords'><b>Blocked Feed Keywords</b><input name=k value='")
          .append(escapeHtml(hygiene.getBlockedKeywordsRaw())).append("' placeholder='spoiler, reaction'><button>Save Keywords</button></form>");
        sb.append("<form action='").append(base).append("/style'><b>Card Skin &amp; Accent</b><select name=skin>")
          .append("<option value=0").append(style.getSkin() == 0 ? " selected" : "").append(">Modern Cardless</option>")
          .append("<option value=1").append(style.getSkin() == 1 ? " selected" : "").append(">Classic Boxed</option>")
          .append("<option value=2").append(style.getSkin() == 2 ? " selected" : "").append(">Compact Dense</option>")
          .append("</select><select name=accent>");
        for (int i = 0; i < ThemeTokens.ACCENT_NAMES.length; i++) {
            sb.append("<option value=").append(i).append(style.getAccentIndex() == i ? " selected" : "")
              .append(">").append(ThemeTokens.ACCENT_NAMES[i]).append("</option>");
        }
        sb.append("</select><button>Apply Style</button></form>")
          .append("<form action='").append(base).append("/backup'><b>Two-Way Backup &amp; Restore (Direct Phone Sync)</b>")
          .append("<button>Download Settings Backup (.zip)</button></form>")
          .append("<form onsubmit='return false'><input type=file id=zf accept=.zip><button type=button onclick='uploadZip()'>Restore Backup (.zip) to TV</button><div id=rs></div></form>")
          .append("<script>async function uploadZip(){const f=document.getElementById(\"zf\").files[0];if(!f)return;const r=await fetch(\"").append(base).append("/restore\",{method:\"POST\",body:await f.arrayBuffer()});document.getElementById(\"rs\").textContent=await r.text();}</script>")
          .append("<form action='").append(base).append("/export-queue'>")
          .append("<button>Export Queue &amp; Filters (.json)</button></form>")
          .append("<form action='").append(base).append("/gist-push'><b>Private GitHub Gist Sync</b><input name=pat type=password placeholder='GitHub Token (gist scope)'><input name=gid placeholder='Existing Gist ID (optional)'><button>Push Settings to Gist</button></form>")
          .append("<form action='").append(base).append("/gist-pull'><input name=pat type=password placeholder='GitHub Token (if private)'><input name=gid placeholder='Gist ID to pull'><button>Pull Settings from Gist</button></form>")
          .append("</body></html>");
        return sb.toString();
    }

    private static byte[] readRawBytes(java.io.InputStream is, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = is.read(buf, off, len - off);
            if (n <= 0) break;
            off += n;
        }
        return off == len ? buf : java.util.Arrays.copyOf(buf, off);
    }

    /** Safely extracts shared_prefs/*.xml from a backup ZIP with strict Zip-Slip path validation. */
    public int restorePrefsZip(byte[] zipBytes) {
        if (zipBytes == null || zipBytes.length == 0) return 0;
        int count = 0;
        java.io.File prefsDir = new java.io.File(mContext.getApplicationInfo().dataDir, "shared_prefs");
        if (!prefsDir.exists()) prefsDir.mkdirs();
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry entry;
            byte[] buf = new byte[4096];
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || name == null || !name.endsWith(".xml") || name.contains("..")) {
                    continue;
                }
                String baseName = name.substring(name.lastIndexOf('/') + 1);
                if (baseName.isEmpty() || baseName.contains("\\")) continue;
                java.io.File outFile = new java.io.File(prefsDir, baseName);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                    fos.getFD().sync();
                    count++;
                }
            }
        } catch (IOException ignored) {
        }
        return count;
    }

    private byte[] buildPrefsBackupZip() {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(8192);
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(baos)) {
            java.io.File prefsDir = new java.io.File(mContext.getApplicationInfo().dataDir, "shared_prefs");
            java.io.File[] files = prefsDir.listFiles();
            if (files != null) {
                byte[] buf = new byte[4096];
                for (java.io.File f : files) {
                    if (!f.isFile() || f.length() > 2 * 1024 * 1024) continue;
                    zos.putNextEntry(new java.util.zip.ZipEntry("shared_prefs/" + f.getName()));
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                        int n;
                        while ((n = fis.read(buf)) > 0) {
                            zos.write(buf, 0, n);
                        }
                    }
                    zos.closeEntry();
                }
            }
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    private String buildQueueAndHygieneJson() {
        FeedHygieneData hygiene = FeedHygieneData.instance(mContext);
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"blockedKeywords\":").append(jsonStr(hygiene.getBlockedKeywordsRaw()))
          .append(",\"maxAgeDays\":").append(hygiene.getMaxAgeDays())
          .append(",\"queue\":[");
        java.util.List<com.liskovsoft.smartyoutubetv2.common.app.models.data.Video> queue =
                com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist.instance().getAll();
        if (queue != null) {
            for (int i = 0; i < queue.size(); i++) {
                com.liskovsoft.smartyoutubetv2.common.app.models.data.Video v = queue.get(i);
                if (v == null || v.videoId == null) continue;
                if (i > 0) sb.append(',');
                sb.append("{\"id\":").append(jsonStr(v.videoId))
                  .append(",\"title\":").append(jsonStr(v.getTitle())).append('}');
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String jsonStr(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private static void writeBinaryResponse(OutputStream out, String contentType, String filename, byte[] bytes) throws IOException {
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Disposition: attachment; filename=\"" + filename + "\"\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void writeResponse(OutputStream out, String status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    public static String extractVideoId(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.length() == 11 && !s.contains("/") && !s.contains("?")) {
            return s;
        }
        int vIdx = s.indexOf("v=");
        if (vIdx >= 0 && vIdx + 13 <= s.length()) {
            return s.substring(vIdx + 2, vIdx + 13);
        }
        int shortIdx = s.indexOf("youtu.be/");
        if (shortIdx >= 0 && shortIdx + 20 <= s.length()) {
            return s.substring(shortIdx + 9, shortIdx + 20);
        }
        int shortsIdx = s.indexOf("/shorts/");
        if (shortsIdx >= 0 && shortsIdx + 19 <= s.length()) {
            return s.substring(shortsIdx + 8, shortsIdx + 19);
        }
        return null;
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) {
            return map;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                try {
                    String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    map.put(k, v);
                } catch (Exception ignored) {
                }
            }
        }
        return map;
    }

    private static String generatePin() {
        SecureRandom rng = new SecureRandom();
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            sb.append(PIN_CHARS.charAt(rng.nextInt(PIN_CHARS.length())));
        }
        return sb.toString();
    }

    private static String getLocalIpv4Address() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }

    private static String escapeHtml(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;");
    }
}
