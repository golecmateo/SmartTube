package com.liskovsoft.smartyoutubetv2.common.utils;

import com.liskovsoft.sharedutils.okhttp.SmartDns;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.controller.ExoPlayerController;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class PhaseHArchitectureTest {

    @Test
    public void awaitPendingReleaseIsNoOpWhenIdle() {
        long start = System.nanoTime();
        ExoPlayerController.awaitPendingRelease();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertEquals(true, elapsedMs < 200L);
    }

    @Test
    public void smartDnsEndToEndFlipToIpv4OnBrokenIpv6() throws Exception {
        InetAddress brokenV6 = InetAddress.getByName("2001:4860:4860::8888");
        InetAddress workingV4 = InetAddress.getByName("8.8.8.8");
        SmartDns dns = new SmartDns(h -> Arrays.asList(brokenV6, workingV4));

        dns.reportFailure(brokenV6);
        List<InetAddress> resolved = dns.lookup("rr1---sn-test.googlevideo.com");
        assertEquals(workingV4, resolved.get(0));
        assertEquals(brokenV6, resolved.get(1));
    }
}
