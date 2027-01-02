package app.magora.sharedutils.helpers;

import android.os.Build;

import app.magora.sharedutils.mylogger.Log;
import app.magora.sharedutils.okhttp.DohProviders;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;

import okhttp3.dnsoverhttps.DnsOverHttps;

public final class NetworkHelpers {
    private static final String TAG = "NetworkHelpers";

    private NetworkHelpers() {}

    public static HttpURLConnection getHttpsURLConnection(URL url) throws IOException {
        return getBestHttpsURLConnection(url);
    }

    public static HttpURLConnection getDohURLConnection(URL url) throws IOException {
        if (Build.VERSION.SDK_INT <= 19) {
            return getBestHttpsURLConnection(url);
        }

        DnsOverHttps doh = DohProviders.getCachedGoogle();
        if (doh != null) {
            List<InetAddress> addresses = doh.lookup(url.getHost());
            if (!addresses.isEmpty()) {
                String query = url.getQuery();
                String fullUrl = url.getProtocol() + "://" + addresses.get(0).getHostName()
                        + url.getPath() + (query != null ? "?" + query : "");
                Log.d(TAG, fullUrl);
                HttpsURLConnection conn = getBestHttpsURLConnection(new URL(fullUrl));
                conn.setHostnameVerifier((hostname, session) -> true);
                return conn;
            }
        }
        return getBestHttpsURLConnection(url);
    }

    private static HttpsURLConnection getBestHttpsURLConnection(URL url) throws IOException {
        return (HttpsURLConnection) url.openConnection();
    }
}
