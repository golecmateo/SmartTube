package app.magora.sharedutils.okhttp;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.magora.sharedutils.helpers.PlaybackQuiescenceGate;
import org.junit.Test;

/** Unit tests for Phase I SharedModules helpers (AES-CE detection & PlaybackQuiescenceGate). */
public class PhaseISharedUtilsTest {

    @Test
    public void testParseCpuInfoHasAes() {
        String armWithAes = "Features\t: half thumb fastmult vfp edsp neon vfpv3 tls vfpv4 idiva idivt lpae evtstrm aes pmull sha1 sha2 crc32\n";
        assertTrue(OkHttpCommons.parseCpuInfoHasAes(armWithAes));

        String armWithoutAes = "Features\t: half thumb fastmult vfp edsp neon vfpv3 tls vfpv4 idiva idivt vfpd32 lpae evtstrm\n";
        assertFalse(OkHttpCommons.parseCpuInfoHasAes(armWithoutAes));

        // Substring like 'vaes' or 'aesni' must not falsely match standalone 'aes' token
        assertFalse(OkHttpCommons.parseCpuInfoHasAes("Features : neon vaes crc32"));
    }

    @Test
    public void testPlaybackQuiescenceGate() {
        PlaybackQuiescenceGate.setPlaybackActive(false);
        assertFalse(PlaybackQuiescenceGate.isPlaybackActive());
        PlaybackQuiescenceGate.setPlaybackActive(true);
        assertTrue(PlaybackQuiescenceGate.isPlaybackActive());
        PlaybackQuiescenceGate.setPlaybackActive(false);
        assertFalse(PlaybackQuiescenceGate.isPlaybackActive());
    }
}
