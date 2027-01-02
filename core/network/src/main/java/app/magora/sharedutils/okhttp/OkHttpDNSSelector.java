package app.magora.sharedutils.okhttp;

import androidx.annotation.NonNull;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Dns;

public final class OkHttpDNSSelector implements Dns {
    private final IPvMode mode;

    public enum IPvMode {
        SYSTEM("system"),
        IPV6_FIRST("ipv6"),
        IPV4_FIRST("ipv4"),
        IPV6_ONLY("ipv6only"),
        IPV4_ONLY("ipv4only");

        private final String code;

        IPvMode(String code) {
            this.code = code;
        }

        public String getCode() {
            return code;
        }

        public static IPvMode fromString(String ipMode) {
            for (IPvMode m : values()) {
                if (m.code.equals(ipMode)) {
                    return m;
                }
            }
            throw new IllegalArgumentException("Unknown value " + ipMode);
        }
    }

    public OkHttpDNSSelector(IPvMode mode) {
        this.mode = mode;
    }

    @NonNull
    @Override
    public List<InetAddress> lookup(@NonNull String hostname) throws UnknownHostException {
        List<InetAddress> addresses = Dns.SYSTEM.lookup(hostname);
        if (mode == IPvMode.SYSTEM || addresses.size() <= 1) {
            if (mode == IPvMode.SYSTEM) {
                return addresses;
            }
        }
        List<InetAddress> v4 = new ArrayList<>(addresses.size());
        List<InetAddress> v6 = new ArrayList<>(addresses.size());
        for (int i = 0; i < addresses.size(); i++) {
            InetAddress addr = addresses.get(i);
            if (addr instanceof Inet4Address) {
                v4.add(addr);
            } else if (addr instanceof Inet6Address) {
                v6.add(addr);
            }
        }
        switch (mode) {
            case IPV6_FIRST:
                v6.addAll(v4);
                return v6;
            case IPV4_FIRST:
                v4.addAll(v6);
                return v4;
            case IPV6_ONLY:
                return v6;
            case IPV4_ONLY:
                return v4;
            default:
                return addresses;
        }
    }
}
