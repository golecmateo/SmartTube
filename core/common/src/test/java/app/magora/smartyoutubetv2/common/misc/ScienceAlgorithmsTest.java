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
}
