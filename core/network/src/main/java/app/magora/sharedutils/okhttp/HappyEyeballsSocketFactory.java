package app.magora.sharedutils.okhttp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.SocketFactory;

/**
 * RFC 8305 Happy Eyeballs v2 dual-stack socket racer with TV TCP tuning ({@code TCP_NODELAY} +
 * 256 KB {@code SO_RCVBUF}).
 *
 * <p>Interleaves resolved IPv6/IPv4 addresses per RFC 8305 section 4 and, when both address
 * families are available, races the alternate family after {@value #STAGGER_DELAY_MS} ms if the
 * primary connect has not yet completed. Whichever socket connects first wins immediately, the
 * losing attempt is closed cleanly, and {@link SmartDns} records the winning address family.
 */
public final class HappyEyeballsSocketFactory extends SocketFactory {
    public static final long STAGGER_DELAY_MS = 250L;
    private static final int SO_RCVBUF_BYTES = 256 * 1024;
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 8_000;

    private static final ExecutorService sRacePool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "he-v2-race");
        t.setDaemon(true);
        return t;
    });

    private final SocketFactory mDelegate;

    public HappyEyeballsSocketFactory() {
        this(SocketFactory.getDefault());
    }

    public HappyEyeballsSocketFactory(@NonNull SocketFactory delegate) {
        mDelegate = delegate;
    }

    /** Interleaves IPv6 and IPv4 addresses strictly per RFC 8305 section 4. */
    @NonNull
    public static List<InetAddress> interleaveRfc8305(@NonNull List<InetAddress> input, boolean preferIpv6) {
        List<InetAddress> primary = new ArrayList<>();
        List<InetAddress> secondary = new ArrayList<>();
        for (int i = 0, n = input.size(); i < n; i++) {
            InetAddress a = input.get(i);
            if (a == null) {
                continue;
            }
            boolean isV6 = a instanceof Inet6Address;
            if (isV6 == preferIpv6) {
                primary.add(a);
            } else {
                secondary.add(a);
            }
        }
        List<InetAddress> out = new ArrayList<>(primary.size() + secondary.size());
        int max = Math.max(primary.size(), secondary.size());
        for (int i = 0; i < max; i++) {
            if (i < primary.size()) {
                out.add(primary.get(i));
            }
            if (i < secondary.size()) {
                out.add(secondary.get(i));
            }
        }
        return out;
    }

    /**
     * Connects to the first reachable address in {@code candidates}, staggering a backup attempt
     * across the alternate address family after {@value #STAGGER_DELAY_MS} ms.
     */
    @NonNull
    public Socket connectRaced(@NonNull List<InetAddress> candidates, int port, int timeoutMs) throws IOException {
        if (candidates.isEmpty()) {
            throw new IOException("No candidate addresses");
        }
        int effectiveTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_CONNECT_TIMEOUT_MS;
        InetAddress first = candidates.get(0);
        InetAddress alternate = findAlternateFamily(candidates, first);
        if (alternate == null) {
            return connectSingle(first, port, effectiveTimeout);
        }

        final AtomicReference<Socket> winner = new AtomicReference<>();
        final AtomicReference<IOException> firstErr = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(1);
        final CountDownLatch allDone = new CountDownLatch(2);

        // Attempt 1: Primary address family immediately
        sRacePool.execute(() -> {
            Socket s = null;
            try {
                s = connectSingle(first, port, effectiveTimeout);
                if (winner.compareAndSet(null, s)) {
                    SmartDns.INSTANCE.reportSuccess(first);
                    done.countDown();
                } else {
                    closeQuietly(s);
                }
            } catch (IOException e) {
                closeQuietly(s);
                firstErr.compareAndSet(null, e);
                SmartDns.INSTANCE.reportFailure(first);
            } finally {
                allDone.countDown();
                if (allDone.getCount() == 0) {
                    done.countDown();
                }
            }
        });

        // Wait up to STAGGER_DELAY_MS (250 ms) before racing alternate family
        try {
            if (done.await(STAGGER_DELAY_MS, TimeUnit.MILLISECONDS)) {
                Socket won = winner.get();
                if (won != null) {
                    return won;
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted during Happy Eyeballs connect", ie);
        }

        // Attempt 2: Race alternate address family
        sRacePool.execute(() -> {
            Socket s = null;
            try {
                s = connectSingle(alternate, port, effectiveTimeout);
                if (winner.compareAndSet(null, s)) {
                    SmartDns.INSTANCE.reportSuccess(alternate);
                    done.countDown();
                } else {
                    closeQuietly(s);
                }
            } catch (IOException e) {
                closeQuietly(s);
                firstErr.compareAndSet(null, e);
                SmartDns.INSTANCE.reportFailure(alternate);
            } finally {
                allDone.countDown();
                if (allDone.getCount() == 0) {
                    done.countDown();
                }
            }
        });

        try {
            done.await(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted awaiting Happy Eyeballs race", ie);
        }

        Socket won = winner.get();
        if (won != null) {
            return won;
        }
        IOException err = firstErr.get();
        throw err != null ? err : new IOException("Happy Eyeballs connect timed out");
    }

    @Nullable
    private static InetAddress findAlternateFamily(List<InetAddress> list, InetAddress primary) {
        boolean primaryV6 = primary instanceof Inet6Address;
        for (int i = 1, n = list.size(); i < n; i++) {
            InetAddress a = list.get(i);
            if (a != null && (a instanceof Inet6Address) != primaryV6) {
                return a;
            }
        }
        return null;
    }

    private Socket connectSingle(InetAddress addr, int port, int timeoutMs) throws IOException {
        Socket s = mDelegate.createSocket();
        tuneSocket(s);
        s.connect(new InetSocketAddress(addr, port), timeoutMs);
        return s;
    }

    private static void tuneSocket(@NonNull Socket s) {
        try {
            s.setTcpNoDelay(true);
            s.setReceiveBufferSize(SO_RCVBUF_BYTES);
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(@Nullable Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public Socket createSocket() throws IOException {
        Socket s = mDelegate.createSocket();
        tuneSocket(s);
        return s;
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        List<InetAddress> addrs = SmartDns.INSTANCE.lookup(host);
        return connectRaced(addrs, port, DEFAULT_CONNECT_TIMEOUT_MS);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        Socket s = mDelegate.createSocket(host, port, localHost, localPort);
        tuneSocket(s);
        return s;
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return connectSingle(host, port, DEFAULT_CONNECT_TIMEOUT_MS);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        Socket s = mDelegate.createSocket(address, port, localAddress, localPort);
        tuneSocket(s);
        return s;
    }
}
