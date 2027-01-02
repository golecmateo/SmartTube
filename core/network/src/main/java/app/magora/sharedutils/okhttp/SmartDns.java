package app.magora.sharedutils.okhttp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.magora.sharedutils.helpers.FileHelpers;
import app.magora.sharedutils.prefs.GlobalPreferences;

import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.EventListener;
import okhttp3.Protocol;

/**
 * Lightweight adaptive DNS resolver for Android TV networks (#6596):
 * 1) Remembers the last-working IP address family (IPv4 vs IPv6) and orders matching addresses
 *    first while preserving the alternate family as fallback (never breaks IPv6-only networks).
 * 2) Negative-caches failed socket endpoints for 60s so dead googlevideo CDN nodes are demoted
 *    immediately instead of repeatedly stalling playback.
 */
public final class SmartDns implements Dns {
    static final long NEGATIVE_CACHE_TTL_MS = 60_000L;
    private static final long DISK_CACHE_TTL_MS = 12L * 60 * 60 * 1_000L; // 12h stale-while-revalidate
    private static final int MAX_NEGATIVE_ENTRIES = 64;
    private static final int MAX_DISK_CACHE_ENTRIES = 16;

    private static final int FAMILY_NONE = 0;
    private static final int FAMILY_IPV4 = 4;
    private static final int FAMILY_IPV6 = 6;

    public static final SmartDns INSTANCE = new SmartDns(Dns.SYSTEM);

    public static final EventListener.Factory EVENT_LISTENER_FACTORY = call -> new EventListener() {
        @Override
        public void connectEnd(@NonNull Call c, @NonNull InetSocketAddress inetSocketAddress,
                               @NonNull Proxy proxy, @Nullable Protocol protocol) {
            INSTANCE.reportSuccess(inetSocketAddress.getAddress());
        }

        @Override
        public void connectFailed(@NonNull Call c, @NonNull InetSocketAddress inetSocketAddress,
                                  @NonNull Proxy proxy, @Nullable Protocol protocol, @NonNull IOException ioe) {
            INSTANCE.reportFailure(inetSocketAddress.getAddress());
        }
    };

    private final Dns mDelegate;
    private volatile int mPreferredFamily = FAMILY_NONE;
    private final ConcurrentHashMap<String, Long> mFailedAddresses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedEntry> mHostCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> mRefreshing = new ConcurrentHashMap<>();
    private final AtomicBoolean mDiskLoaded = new AtomicBoolean(false);
    private final AtomicBoolean mPersistScheduled = new AtomicBoolean(false);
    private static final ExecutorService sBgExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "smartdns-bg");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static final class CachedEntry {
        final List<InetAddress> addresses;
        final long savedAtMs;

        CachedEntry(List<InetAddress> addresses, long savedAtMs) {
            this.addresses = addresses;
            this.savedAtMs = savedAtMs;
        }
    }

    public SmartDns(@NonNull Dns delegate) {
        mDelegate = delegate;
    }

    private void ensureDiskCacheLoaded() {
        if (!mDiskLoaded.compareAndSet(false, true)) {
            return;
        }
        try {
            if (GlobalPreferences.sInstance == null || GlobalPreferences.context() == null) {
                return;
            }
            File cacheFile = new File(GlobalPreferences.context().getFilesDir(), "dns_cache.txt");
            if (!cacheFile.exists() || cacheFile.length() == 0 || cacheFile.length() > 8192) {
                return;
            }
            long now = System.currentTimeMillis();
            try (BufferedReader br = new BufferedReader(new FileReader(cacheFile), 2048)) {
                String line;
                while ((line = br.readLine()) != null && mHostCache.size() < MAX_DISK_CACHE_ENTRIES) {
                    int tab1 = line.indexOf('\t');
                    int tab2 = tab1 > 0 ? line.indexOf('\t', tab1 + 1) : -1;
                    if (tab1 <= 0 || tab2 <= tab1) {
                        continue;
                    }
                    String host = line.substring(0, tab1);
                    String ip = line.substring(tab1 + 1, tab2);
                    long ts = Long.parseLong(line.substring(tab2 + 1));
                    if (now - ts <= DISK_CACHE_TTL_MS) {
                        InetAddress addr = InetAddress.getByName(ip);
                        mHostCache.put(host, new CachedEntry(Collections.singletonList(addr), ts));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void schedulePersist() {
        if (!mPersistScheduled.compareAndSet(false, true)) {
            return;
        }
        sBgExecutor.execute(() -> {
            try {
                if (GlobalPreferences.sInstance == null || GlobalPreferences.context() == null) {
                    return;
                }
                StringBuilder sb = new StringBuilder(1024);
                int count = 0;
                for (Map.Entry<String, CachedEntry> e : mHostCache.entrySet()) {
                    if (count >= MAX_DISK_CACHE_ENTRIES) break;
                    List<InetAddress> addrs = e.getValue().addresses;
                    if (addrs == null || addrs.isEmpty()) continue;
                    String ip = addrs.get(0).getHostAddress();
                    if (ip == null) continue;
                    sb.append(e.getKey()).append('\t').append(ip).append('\t').append(e.getValue().savedAtMs).append('\n');
                    count++;
                }
                File cacheFile = new File(GlobalPreferences.context().getFilesDir(), "dns_cache.txt");
                FileHelpers.stringToFile(sb.toString(), cacheFile);
            } catch (Throwable ignored) {
            } finally {
                mPersistScheduled.set(false);
            }
        });
    }

    @NonNull
    @Override
    public List<InetAddress> lookup(@NonNull String hostname) throws UnknownHostException {
        ensureDiskCacheLoaded();
        long now = System.currentTimeMillis();
        CachedEntry cached = mHostCache.get(hostname);
        if (cached != null && (now - cached.savedAtMs) <= DISK_CACHE_TTL_MS
                && !isRecentlyFailed(cached.addresses.get(0), now)) {
            // Stale-while-revalidate: return cached IP in < 0.1ms and refresh asynchronously if > 5 min old.
            if (now - cached.savedAtMs > 300_000L && mRefreshing.putIfAbsent(hostname, Boolean.TRUE) == null) {
                sBgExecutor.execute(() -> {
                    try {
                        List<InetAddress> fresh = mDelegate.lookup(hostname);
                        if (!fresh.isEmpty()) {
                            mHostCache.put(hostname, new CachedEntry(fresh, System.currentTimeMillis()));
                            schedulePersist();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        mRefreshing.remove(hostname);
                    }
                });
            }
            return reorder(cached.addresses, now);
        }

        List<InetAddress> raw = mDelegate.lookup(hostname);
        if (!raw.isEmpty() && mHostCache.size() < MAX_DISK_CACHE_ENTRIES) {
            mHostCache.put(hostname, new CachedEntry(raw, now));
            schedulePersist();
        }
        if (raw.size() <= 1) {
            return raw;
        }
        return reorder(raw, now);
    }

    List<InetAddress> reorder(List<InetAddress> addresses, long nowMs) {
        int preferred = mPreferredFamily;
        boolean hasNegative = !mFailedAddresses.isEmpty();
        if (preferred == FAMILY_NONE && !hasNegative) {
            return addresses;
        }

        int n = addresses.size();
        List<InetAddress> primary = new ArrayList<>(n);
        List<InetAddress> secondary = null;
        List<InetAddress> demoted = null;

        for (int i = 0; i < n; i++) {
            InetAddress addr = addresses.get(i);
            if (hasNegative && isRecentlyFailed(addr, nowMs)) {
                if (demoted == null) {
                    demoted = new ArrayList<>(2);
                }
                demoted.add(addr);
                continue;
            }
            if (preferred == FAMILY_NONE || matchesFamily(addr, preferred)) {
                primary.add(addr);
            } else {
                if (secondary == null) {
                    secondary = new ArrayList<>(n);
                }
                secondary.add(addr);
            }
        }

        if (secondary != null) {
            primary.addAll(secondary);
        }
        if (demoted != null) {
            primary.addAll(demoted);
        }
        return primary;
    }

    public void reportSuccess(@Nullable InetAddress address) {
        if (address == null) {
            return;
        }
        if (address instanceof Inet4Address) {
            mPreferredFamily = FAMILY_IPV4;
        } else if (address instanceof Inet6Address) {
            mPreferredFamily = FAMILY_IPV6;
        }
        if (!mFailedAddresses.isEmpty()) {
            mFailedAddresses.remove(address.getHostAddress());
        }
    }

    public void reportFailure(@Nullable InetAddress address) {
        reportFailure(address, System.currentTimeMillis());
    }

    void reportFailure(@Nullable InetAddress address, long nowMs) {
        if (address == null) {
            return;
        }
        // Flip preferred family away from the failing family so the next attempt tries the other first.
        if (address instanceof Inet6Address && mPreferredFamily != FAMILY_IPV4) {
            mPreferredFamily = FAMILY_IPV4;
        } else if (address instanceof Inet4Address && mPreferredFamily != FAMILY_IPV6) {
            mPreferredFamily = FAMILY_IPV6;
        }
        if (mFailedAddresses.size() >= MAX_NEGATIVE_ENTRIES) {
            pruneExpired(nowMs);
            if (mFailedAddresses.size() >= MAX_NEGATIVE_ENTRIES) {
                mFailedAddresses.clear();
            }
        }
        String key = address.getHostAddress();
        if (key != null) {
            mFailedAddresses.put(key, nowMs + NEGATIVE_CACHE_TTL_MS);
        }
    }

    public void reset() {
        mPreferredFamily = FAMILY_NONE;
        mFailedAddresses.clear();
    }

    private boolean isRecentlyFailed(InetAddress addr, long nowMs) {
        String key = addr.getHostAddress();
        if (key == null) {
            return false;
        }
        Long expiry = mFailedAddresses.get(key);
        if (expiry == null) {
            return false;
        }
        if (nowMs >= expiry) {
            mFailedAddresses.remove(key, expiry);
            return false;
        }
        return true;
    }

    private void pruneExpired(long nowMs) {
        for (Map.Entry<String, Long> entry : mFailedAddresses.entrySet()) {
            if (nowMs >= entry.getValue()) {
                mFailedAddresses.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private static boolean matchesFamily(InetAddress addr, int family) {
        return (family == FAMILY_IPV4 && addr instanceof Inet4Address)
                || (family == FAMILY_IPV6 && addr instanceof Inet6Address);
    }
}
