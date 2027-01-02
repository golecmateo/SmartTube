package app.magora.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.android.exoplayer2.trackselection.BolaAbrController;
import app.magora.googlecommon.common.converters.jsonpath.typeadapter.SwarJsonScanner;
import app.magora.sharedutils.helpers.BinaryFuse8Filter;
import app.magora.sharedutils.helpers.FibonacciLongSet;
import app.magora.sharedutils.helpers.S3FifoCache;
import app.magora.smartyoutubetv2.common.utils.FrameBudgetScheduler;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ScienceAlgorithmsTest {

    @Test
    public void s3FifoResistsOneHitScanAndPreservesHotEntries() {
        S3FifoCache<String, String> cache = new S3FifoCache<>(20);
        // Insert and re-access hot keys so they promote to Main FIFO
        for (int i = 0; i < 6; i++) {
            cache.put("hot_" + i, "val_" + i);
            assertEquals("val_" + i, cache.get("hot_" + i));
        }
        // Flood with 40 one-hit scan keys (simulating fast TV scrolling)
        for (int i = 0; i < 40; i++) {
            cache.put("scan_" + i, "s_" + i);
        }
        // Hot entries promoted into Main FIFO survive the one-hit scan
        int survived = 0;
        for (int i = 0; i < 6; i++) {
            if (cache.get("hot_" + i) != null) {
                survived++;
            }
        }
        assertTrue("Expected hot entries to survive one-hit scan, got " + survived, survived >= 4);
    }

    @Test
    public void fibonacciLongSetAndBinaryFuse8ZeroFalseNegatives() {
        FibonacciLongSet set = new FibonacciLongSet(32);
        long[] keys = new long[128];
        for (int i = 0; i < keys.length; i++) {
            long h = FibonacciLongSet.hashString64("UC_channel_" + i);
            keys[i] = h;
            assertTrue(set.add(h));
        }
        assertEquals(128, set.size());
        for (long k : keys) {
            assertTrue(set.contains(k));
        }
        assertFalse(set.contains(FibonacciLongSet.hashString64("UC_never_added")));
        assertEquals(
                FibonacciLongSet.hashStringIgnoreCase64("TechChannel"),
                FibonacciLongSet.hashStringIgnoreCase64("techchannel"));

        BinaryFuse8Filter filter = BinaryFuse8Filter.construct(keys);
        assertNotNull(filter);
        for (long k : keys) {
            assertTrue("BinaryFuse8 must have 0% false negatives", filter.mayContain(k));
        }
        assertTrue(filter.byteSize() <= 256);
    }

    @Test
    public void swarJsonScannerCountsStructuralBytesAndPrunesDeadSubtrees() throws Exception {
        String sample = "{\"videoDetails\":{\"title\":\"Test\"},"
                + "\"adPlacements\":[{\"huge\":[1,2,3,4,5]}],"
                + "\"playerAds\":[{\"x\":\"y\"}],"
                + "\"loggingDirectives\":{\"track\":\"abc\"},"
                + "\"ok\":true}";
        byte[] bytes = sample.getBytes(StandardCharsets.UTF_8);
        int structural = SwarJsonScanner.countStructuralBytesSwar(bytes, 0, bytes.length);
        assertTrue("Expected structural delimiter matches", structural > 20);

        com.google.gson.JsonElement root = SwarJsonScanner.parseFiltered(new ByteArrayInputStream(bytes));
        assertTrue(root.isJsonObject());
        com.google.gson.JsonObject obj = root.getAsJsonObject();
        assertTrue(obj.has("videoDetails"));
        assertTrue(obj.has("ok"));
        assertFalse(obj.has("adPlacements"));
        assertFalse(obj.has("playerAds"));
        assertFalse(obj.has("loggingDirectives"));
    }

    @Test
    public void bolaEControllerSelectsValidRatesAcrossStartupAndSteadyState() {
        BolaAbrController bola = BolaAbrController.createDefault(true);
        int[] ladder = new int[]{400_000, 1_500_000, 3_500_000, 7_500_000};
        // Startup with high measured bandwidth should ramp via BOLA-E placeholder safely
        int startupIdx = bola.selectBitrateIndex(ladder, 500_000L, 0, 12_000_000L);
        assertTrue(startupIdx >= 0 && startupIdx < ladder.length);
        // Full 8 s buffer with high bandwidth selects top bitrate
        int fullIdx = bola.selectBitrateIndex(ladder, 8_000_000L, startupIdx, 15_000_000L);
        assertEquals(3, fullIdx);
    }

    @Test
    public void homeSnapshotStoreRoundTripsAndEnforcesAccountKey() throws Exception {
        File tmp = File.createTempFile("magora_home_test", ".bin");
        tmp.deleteOnExit();

        HomeSnapshotStore.RowRecord row = new HomeSnapshotStore.RowRecord();
        row.title = "Recommended";
        HomeSnapshotStore.CardRecord card = new HomeSnapshotStore.CardRecord();
        card.videoId = "LXb3EKWsInQ";
        card.title = "COSTA RICA IN 4K 60fps";
        card.secondTitle = "Jacob + Katie Schwarz";
        card.cardImageUrl = "https://i.ytimg.com/vi/LXb3EKWsInQ/mqdefault.jpg";
        card.percentWatched = 42.5f;
        row.cards.add(card);

        assertTrue(HomeSnapshotStore.writeSnapshotFile(tmp, "acct_1", Collections.singletonList(row)));

        // Wrong account key must reject snapshot
        assertNull(HomeSnapshotStore.readSnapshotFile(tmp, "acct_2", System.currentTimeMillis()));

        // Matching account key restores cleanly
        List<HomeSnapshotStore.RowRecord> loaded =
                HomeSnapshotStore.readSnapshotFile(tmp, "acct_1", System.currentTimeMillis());
        assertNotNull(loaded);
        assertEquals(1, loaded.size());
        assertEquals("Recommended", loaded.get(0).title);
        assertEquals("LXb3EKWsInQ", loaded.get(0).cards.get(0).videoId);
        assertEquals(42.5f, loaded.get(0).cards.get(0).percentWatched, 0.01f);
    }

    @Test
    public void frameBudgetSchedulerYieldsPastDeadline() {
        FrameBudgetScheduler sched = new FrameBudgetScheduler(1_000_000L);
        AtomicInteger ran = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            sched.enqueue(ran::incrementAndGet);
        }
        // Past deadline immediately: must run at least 1 item and yield the rest
        int firstSlice = sched.drainWithinBudget(System.nanoTime() - 1L);
        assertEquals(1, firstSlice);
        assertEquals(4, sched.pendingCount());
        // Generous deadline drains remaining 4 items
        int rest = sched.drainWithinBudget(System.nanoTime() + 5_000_000_000L);
        assertEquals(4, rest);
        assertEquals(5, ran.get());
        assertEquals(0, sched.pendingCount());
    }

    @Test
    public void videoIdCodecLosslessBijectionRoundTripsCanonicalYouTubeIds() {
        String[] ids = new String[] {
                "LXb3EKWsInQ", "dQw4w9WgXcQ", "jNQXAC9IVRw", "9bZkp7q19f0", "_-09AZaz01A"
        };
        for (String id : ids) {
            long packed = app.magora.sharedutils.helpers.VideoIdCodec.encodeToLong(id);
            assertTrue("Expected canonical 64-bit bijection for " + id,
                    packed != app.magora.sharedutils.helpers.VideoIdCodec.INVALID);
            assertEquals(id, app.magora.sharedutils.helpers.VideoIdCodec.decodeFromLong(packed));
            assertEquals(packed, app.magora.sharedutils.helpers.VideoIdCodec.encodeOrHash(id));
        }
        assertEquals(app.magora.sharedutils.helpers.VideoIdCodec.INVALID,
                app.magora.sharedutils.helpers.VideoIdCodec.encodeToLong("short"));
        assertTrue(app.magora.sharedutils.helpers.VideoIdCodec.encodeOrHash("PL_custom_playlist_123") != 0L);
    }

    @Test
    public void segmentIndexHybridLinearAndBinarySearchMatchExactly() {
        // Small N <= 16 (L1 contiguous linear scan path)
        long[] smallStarts = new long[] { 30_000L, 5_000L, 38_500L };
        long[] smallEnds   = new long[] { 38_000L, 12_000L, 45_000L };
        SegmentIndex small = SegmentIndex.fromIntervals(smallStarts, smallEnds);
        assertEquals(0, small.findContaining(7_500L));
        assertEquals(-1, small.findContaining(20_000L));
        assertEquals(1, small.findNextStartAfter(20_000L));
        assertEquals(45_000L, small.coalesceAdjacentEndMs(38_000L, 1_500L));

        // Large N > 16 (branchless binary search path)
        int n = 40;
        long[] largeStarts = new long[n];
        long[] largeEnds = new long[n];
        for (int i = 0; i < n; i++) {
            largeStarts[i] = (n - 1 - i) * 10_000L; // deliberately reversed input
            largeEnds[i] = largeStarts[i] + 4_000L;
        }
        SegmentIndex large = SegmentIndex.fromIntervals(largeStarts, largeEnds);
        assertEquals(25, large.findContaining(252_000L));
        assertEquals(-1, large.findContaining(256_000L));
        assertEquals(26, large.findNextStartAfter(256_000L));
        assertEquals(-1, large.findNextStartAfter(999_000L));
    }

    @Test
    public void holtThroughputEstimatorAnticipatesDownwardWifiFade() {
        com.google.android.exoplayer2.trackselection.HoltThroughputEstimator est =
                new com.google.android.exoplayer2.trackselection.HoltThroughputEstimator();
        est.updateAndForecast(20_000_000L);
        est.updateAndForecast(18_000_000L);
        est.updateAndForecast(14_000_000L);
        long forecast = est.updateAndForecast(10_000_000L);
        assertTrue("Downward trend should yield negative slope", est.getTrendBps() < 0.0);
        assertTrue("Forecast should stay conservative below current sample: " + forecast,
                forecast <= 10_000_000L && forecast > 0L);
    }

    @Test
    public void feedDiffReconcilerPreservesUnchangedCardsAndPatchesSurgically() {
        app.magora.smartyoutubetv2.common.app.models.data.Video a = new app.magora.smartyoutubetv2.common.app.models.data.Video();
        a.videoId = "LXb3EKWsInQ";
        a.title = "Costa Rica";
        a.percentWatched = 10f;

        app.magora.smartyoutubetv2.common.app.models.data.Video b = new app.magora.smartyoutubetv2.common.app.models.data.Video();
        b.videoId = "dQw4w9WgXcQ";
        b.title = "Video B";

        java.util.List<app.magora.smartyoutubetv2.common.app.models.data.Video> current = new java.util.ArrayList<>();
        current.add(a);
        current.add(b);

        app.magora.smartyoutubetv2.common.app.models.data.Video aSame = new app.magora.smartyoutubetv2.common.app.models.data.Video();
        aSame.videoId = "LXb3EKWsInQ";
        aSame.title = "Costa Rica";
        aSame.percentWatched = 10f;

        app.magora.smartyoutubetv2.common.app.models.data.Video cNew = new app.magora.smartyoutubetv2.common.app.models.data.Video();
        cNew.videoId = "jNQXAC9IVRw";
        cNew.title = "Video C";

        java.util.List<app.magora.smartyoutubetv2.common.app.models.data.Video> incoming = new java.util.ArrayList<>();
        incoming.add(aSame);
        incoming.add(cNew);

        AtomicInteger changedCalls = new AtomicInteger();
        FeedDiffReconciler.DiffStats stats = FeedDiffReconciler.reconcileInPlace(
                current, incoming, new FeedDiffReconciler.Listener() {
                    @Override public void onItemChanged(int index) { changedCalls.incrementAndGet(); }
                    @Override public void onItemRangeInserted(int start, int count) {}
                    @Override public void onItemRangeRemoved(int start, int count) {}
                });

        assertEquals(1, stats.unchanged);
        assertEquals(1, stats.replaced);
        assertEquals(1, changedCalls.get());
        assertTrue("Unchanged slot 0 must preserve exact original object identity", current.get(0) == a);
        assertEquals("jNQXAC9IVRw", current.get(1).videoId);
    }

    @Test
    public void kWeightedLoudnessMeasuresLufsAndLearnsChannelGain() throws Exception {
        com.google.android.exoplayer2.audio.KWeightedLoudnessProcessor proc =
                new com.google.android.exoplayer2.audio.KWeightedLoudnessProcessor();
        com.google.android.exoplayer2.audio.KWeightedLoudnessProcessor.setGlobalEnabled(true);
        proc.configure(48_000, 1, com.google.android.exoplayer2.C.ENCODING_PCM_16BIT);
        // Generate 4800 samples (100 ms) of a -20 dBFS 1 kHz sine wave
        short[] tone = new short[4800];
        for (int i = 0; i < tone.length; i++) {
            tone[i] = (short) Math.round(3276.0 * Math.sin(2.0 * Math.PI * 1000.0 * i / 48_000.0));
        }
        double lufs = proc.measureKWeightedLufs(tone, 0, tone.length);
        assertTrue("Expected K-weighted LUFS around -23..-18, got " + lufs, lufs > -28.0 && lufs < -14.0);
        com.google.android.exoplayer2.audio.KWeightedLoudnessProcessor.setGlobalEnabled(false);
    }

    @Test
    public void adaptiveSilenceAcceleratorDistinguishesSilenceFromUnvoicedConsonants() {
        short[] silence = new short[960]; // 20 ms dead air
        assertTrue(com.google.android.exoplayer2.audio.AdaptiveSilenceAccelerator.isSilentFrame(silence, 0, silence.length));

        short[] voiced = new short[960];
        for (int i = 0; i < voiced.length; i++) {
            voiced[i] = (short) Math.round(8000.0 * Math.sin(2.0 * Math.PI * 220.0 * i / 48_000.0));
        }
        assertFalse(com.google.android.exoplayer2.audio.AdaptiveSilenceAccelerator.isSilentFrame(voiced, 0, voiced.length));

        // Quiet unvoiced consonant (low amplitude +/-120, alternating sign = high ZCR ~1.0) must NOT be clipped!
        short[] consonant = new short[960];
        for (int i = 0; i < consonant.length; i++) {
            consonant[i] = (short) ((i & 1) == 0 ? 120 : -120);
        }
        assertFalse(com.google.android.exoplayer2.audio.AdaptiveSilenceAccelerator.isSilentFrame(consonant, 0, consonant.length));
    }

    @Test
    public void oklchThumbAccentExtractorCalibratesChromaAndFallsBackOnGray() {
        int fallback = 0xFF3B82F6;
        int[] gray = new int[144];
        java.util.Arrays.fill(gray, 0xFF404040);
        assertEquals(fallback,
                app.magora.sharedutils.helpers.OklchThumbAccentExtractor.extractAmbientAccentFromPixels(gray, fallback));

        int[] vividRed = new int[144];
        java.util.Arrays.fill(vividRed, 0xFFE53935);
        int extracted = app.magora.sharedutils.helpers.OklchThumbAccentExtractor
                .extractAmbientAccentFromPixels(vividRed, fallback);
        int r = (extracted >>> 16) & 0xFF;
        int b = extracted & 0xFF;
        assertTrue("Red thumbnail must extract warm red-dominant calibrated OKLCH accent", r > b + 40);
    }

    @Test
    public void localMarkovPrefetcherLearnsHighConfidenceTransitions() throws Exception {
        File tmp = File.createTempFile("magora_markov_test", ".bin");
        tmp.delete();
        tmp.deleteOnExit();

        LocalMarkovPrefetcher markov = new LocalMarkovPrefetcher(tmp);
        assertEquals(-1, markov.predictNextSection(app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_HOME, 3));
        for (int i = 0; i < 12; i++) {
            markov.recordTransition(
                    app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_HOME,
                    app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SUBSCRIPTIONS,
                    3);
        }
        assertEquals(
                app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SUBSCRIPTIONS,
                markov.predictNextSection(app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_HOME, 3));
    }

    @Test
    public void bitcaskStateLogPersistsVerifiesCrcAndCompacts() throws Exception {
        File tmp = File.createTempFile("magora_bitcask_test", ".bin");
        tmp.delete();
        tmp.deleteOnExit();

        BitcaskStateLog log = new BitcaskStateLog(tmp);
        log.put("LXb3EKWsInQ", 125_000L, 314_000L);
        log.put("dQw4w9WgXcQ", 42_000L, 212_000L);
        log.put("LXb3EKWsInQ", 200_000L, 314_000L); // overwrite newer position

        // Reopen from disk and verify CRC32 replay recovers latest state
        BitcaskStateLog reopened = new BitcaskStateLog(tmp);
        assertEquals(2, reopened.size());
        long p1 = reopened.getPackedPosDur("LXb3EKWsInQ");
        assertEquals(200_000L, BitcaskStateLog.unpackPositionMs(p1));
        assertEquals(314_000L, BitcaskStateLog.unpackDurationMs(p1));

        reopened.compact();
        assertEquals(40L, tmp.length()); // 2 live keys x 20 bytes exact!
    }

    @Test
    public void happyEyeballsInterleavesRfc8305Correctly() throws Exception {
        java.util.List<java.net.InetAddress> addrs = java.util.Arrays.asList(
                java.net.InetAddress.getByName("142.250.74.14"),
                java.net.InetAddress.getByName("142.250.74.15"),
                java.net.InetAddress.getByName("2607:f8b0:4005:80b::200e"),
                java.net.InetAddress.getByName("2607:f8b0:4005:80b::200f"));
        java.util.List<java.net.InetAddress> v6First =
                app.magora.sharedutils.okhttp.HappyEyeballsSocketFactory.interleaveRfc8305(addrs, true);
        assertEquals(4, v6First.size());
        assertTrue(v6First.get(0) instanceof java.net.Inet6Address);
        assertTrue(v6First.get(1) instanceof java.net.Inet4Address);
        assertTrue(v6First.get(2) instanceof java.net.Inet6Address);
        assertTrue(v6First.get(3) instanceof java.net.Inet4Address);
    }

    @Test
    public void binaryPrefsStorePersistsVerifiesCrcAndRejectsCorruption() throws Exception {
        File tmp = File.createTempFile("magora_binprefs_test", ".bin");
        tmp.delete();
        tmp.deleteOnExit();

        app.magora.sharedutils.prefs.BinaryPrefsStore store =
                new app.magora.sharedutils.prefs.BinaryPrefsStore(tmp);
        store.putInt("skin", 2);
        store.putBoolean("oled", true);
        store.putString("tag", "magora");
        assertTrue(store.commitSync());

        app.magora.sharedutils.prefs.BinaryPrefsStore reloaded =
                new app.magora.sharedutils.prefs.BinaryPrefsStore(tmp);
        assertEquals(2, reloaded.getInt("skin", 0));
        assertTrue(reloaded.getBoolean("oled", false));
        assertEquals("magora", reloaded.getString("tag", null));

        // Corrupt last byte (CRC32) -> must cleanly reject corrupt file
        byte[] raw = java.nio.file.Files.readAllBytes(tmp.toPath());
        raw[raw.length - 1] ^= 0x55;
        java.nio.file.Files.write(tmp.toPath(), raw);
        app.magora.sharedutils.prefs.BinaryPrefsStore corrupted =
                new app.magora.sharedutils.prefs.BinaryPrefsStore(tmp);
        assertTrue(corrupted.isEmpty());
    }

    @Test
    public void directBufferPoolReusesOffHeapSlabsAndTrimsCleanly() {
        com.google.android.exoplayer2.util.DirectBufferPool pool =
                com.google.android.exoplayer2.util.DirectBufferPool.createDefault(true);
        java.nio.ByteBuffer b1 = pool.acquire();
        assertTrue(b1.isDirect());
        assertEquals(com.google.android.exoplayer2.util.DirectBufferPool.DEFAULT_SLAB_BYTES, b1.capacity());
        pool.release(b1);
        assertEquals(1, pool.pooledCount());
        java.nio.ByteBuffer b2 = pool.acquire();
        assertTrue("Pool must reuse exact DirectByteBuffer slab", b1 == b2);
        pool.release(b2);
        pool.trim();
        assertEquals(0, pool.pooledCount());
    }

    @Test
    public void wienerEntropyDistinguishesTonalMusicFromBroadbandNoise() {
        // Pure tonal 220 Hz sine wave -> concentrated low-band energy -> low Wiener entropy (SFM)
        short[] tonal = new short[960];
        for (int i = 0; i < tonal.length; i++) {
            tonal[i] = (short) Math.round(12_000.0 * Math.sin(2.0 * Math.PI * 220.0 * i / 48_000.0));
        }
        // Deterministic pseudo-random broadband noise -> flat spectrum -> higher Wiener entropy (SFM)
        short[] noise = new short[960];
        long rng = 0x123456789ABCDEF0L;
        for (int i = 0; i < noise.length; i++) {
            rng = rng * 6364136223846793005L + 1442695040888963407L;
            noise[i] = (short) ((rng >>> 48) - 32768);
        }
        double sfmTonal = com.google.android.exoplayer2.audio.AdaptiveSilenceAccelerator
                .computeSpectralFlatness4Band(tonal, 0, tonal.length);
        double sfmNoise = com.google.android.exoplayer2.audio.AdaptiveSilenceAccelerator
                .computeSpectralFlatness4Band(noise, 0, noise.length);
        assertTrue("Tonal music SFM (" + sfmTonal + ") must be much lower than broadband noise SFM (" + sfmNoise + ")",
                sfmTonal < sfmNoise);
    }

    @Test
    public void dualSubtitleComposerAndFovealPriorityTrackerWorkDeterministically() {
        assertEquals("Hello\nHallo",
                app.magora.smartyoutubetv2.common.exoplayer.other.DualSubtitleComposer
                        .formatStackedPlain("Hello", "Hallo"));
        assertEquals("Hello",
                app.magora.smartyoutubetv2.common.exoplayer.other.DualSubtitleComposer
                        .formatStackedPlain("Hello", null));

        FovealPriorityTracker.setFocused(1, 2);
        assertEquals(FovealPriorityTracker.TIER_IMMEDIATE, FovealPriorityTracker.priorityTierFor(1, 2));
        assertEquals(FovealPriorityTracker.TIER_HIGH, FovealPriorityTracker.priorityTierFor(1, 4));
        assertEquals(FovealPriorityTracker.TIER_NORMAL, FovealPriorityTracker.priorityTierFor(3, 5));
        assertEquals(FovealPriorityTracker.TIER_LOW, FovealPriorityTracker.priorityTierFor(6, 8));
    }
}
