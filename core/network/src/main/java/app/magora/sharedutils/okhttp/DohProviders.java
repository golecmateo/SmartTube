package app.magora.sharedutils.okhttp;

import androidx.annotation.Nullable;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.dnsoverhttps.DnsOverHttps;

/**
 * Registry of DNS-over-HTTPS resolvers.
 */
public final class DohProviders {
    @Nullable private static volatile DnsOverHttps sCachedGoogle;

    private DohProviders() {}

    @Nullable
    public static DnsOverHttps getCachedGoogle() {
        return sCachedGoogle;
    }

    public static DnsOverHttps buildGoogle(OkHttpClient bootstrapClient) {
        if (sCachedGoogle == null) {
            sCachedGoogle = new DnsOverHttps.Builder()
                    .client(bootstrapClient)
                    .url(parseUrl("https://dns.google/dns-query"))
                    .bootstrapDnsHosts(getByIp("8.8.4.4"), getByIp("8.8.8.8"))
                    .build();
        }
        return sCachedGoogle;
    }

    public static DnsOverHttps buildGooglePost(OkHttpClient bootstrapClient) {
        return new DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(parseUrl("https://dns.google/dns-query"))
                .bootstrapDnsHosts(getByIp("8.8.4.4"), getByIp("8.8.8.8"))
                .post(true)
                .build();
    }

    public static DnsOverHttps buildCloudflare(OkHttpClient bootstrapClient) {
        return new DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(parseUrl("https://1.1.1.1/dns-query?ct=application/dns-udpwireformat"))
                .bootstrapDnsHosts(getByIp("1.1.1.1"), getByIp("1.0.0.1"))
                .includeIPv6(false)
                .build();
    }

    public static DnsOverHttps buildCloudflarePost(OkHttpClient bootstrapClient) {
        return new DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(parseUrl("https://dns.cloudflare.com/.well-known/dns-query"))
                .includeIPv6(false)
                .post(true)
                .build();
    }

    public static DnsOverHttps buildCleanBrowsing(OkHttpClient bootstrapClient) {
        return new DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(parseUrl("https://doh.cleanbrowsing.org/doh/family-filter"))
                .includeIPv6(false)
                .build();
    }

    public static List<DnsOverHttps> providers(OkHttpClient client, boolean getOnly) {
        List<DnsOverHttps> result = new ArrayList<>(5);
        result.add(buildGoogle(client));
        if (!getOnly) {
            result.add(buildGooglePost(client));
        }
        result.add(buildCloudflare(client));
        if (!getOnly) {
            result.add(buildCloudflarePost(client));
        }
        result.add(buildCleanBrowsing(client));
        return result;
    }

    static HttpUrl parseUrl(String url) {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            throw new NullPointerException("unable to parse url: " + url);
        }
        return parsed;
    }

    private static InetAddress getByIp(String host) {
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException e) {
            throw new RuntimeException(e);
        }
    }
}
