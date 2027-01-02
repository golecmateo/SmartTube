package app.magora.sharedutils.okhttp;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class SmartDnsTest {

    @Test
    public void prefersLastWorkingFamilyAndPreservesFallback() throws Exception {
        InetAddress v6 = InetAddress.getByName("2607:f8b0:4005:80b::200e");
        InetAddress v4 = InetAddress.getByName("142.250.190.46");
        SmartDns dns = new SmartDns(hostname -> Arrays.asList(v6, v4));

        // Initially preserves system order
        assertEquals(Arrays.asList(v6, v4), dns.reorder(Arrays.asList(v6, v4), 1000L));

        // Failing IPv6 flips preference to IPv4 and demotes failed IPv6 address
        dns.reportFailure(v6, 1000L);
        assertEquals(Arrays.asList(v4, v6), dns.reorder(Arrays.asList(v6, v4), 2000L));

        // After negative cache TTL expires, IPv4 stays preferred while IPv6 remains as fallback
        dns.reportSuccess(v4);
        assertEquals(Arrays.asList(v4, v6), dns.reorder(Arrays.asList(v6, v4), 1000L + SmartDns.NEGATIVE_CACHE_TTL_MS + 1));
    }

    @Test
    public void negativeCacheDemotesDeadEdgeAndExpiresCleanly() throws Exception {
        InetAddress badEdge = InetAddress.getByName("142.250.1.1");
        InetAddress goodEdge = InetAddress.getByName("142.250.1.2");
        SmartDns dns = new SmartDns(hostname -> Arrays.asList(badEdge, goodEdge));

        dns.reportSuccess(goodEdge);
        dns.reportFailure(badEdge, 10_000L);

        // Within 60s TTL, badEdge is demoted behind goodEdge
        List<InetAddress> duringTtl = dns.reorder(Arrays.asList(badEdge, goodEdge), 40_000L);
        assertEquals(Arrays.asList(goodEdge, badEdge), duringTtl);

        // After 60s TTL expires, original order within same family resumes
        dns.reportSuccess(goodEdge); // ensure preferred family is IPv4
        List<InetAddress> afterTtl = dns.reorder(Arrays.asList(badEdge, goodEdge), 10_000L + SmartDns.NEGATIVE_CACHE_TTL_MS + 1);
        assertEquals(Arrays.asList(badEdge, goodEdge), afterTtl);
    }
}
