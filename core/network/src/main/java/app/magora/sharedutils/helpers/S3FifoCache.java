package app.magora.sharedutils.helpers;

import androidx.annotation.Nullable;

import java.util.HashMap;

/**
 * Scan-resistant S3-FIFO cache (Yang et al., ACM SOSP 2023: "FIFO Queues are All You Need for
 * Cache Eviction").
 *
 * <p>Uses three static circular rings: Small FIFO (~10% admission filter), Main FIFO (~90% hot
 * set), and a metadata-only Ghost ring of 64-bit hashes. Cache hits perform zero linked-list
 * pointer mutations (incrementing only a saturated 2-bit counter), making it scan-resistant under
 * fast TV grid scrolling while eliminating LRU node churn.
 */
public final class S3FifoCache<K, V> {
    private static final int MAX_FREQ = 3;

    private static final class Entry<K, V> {
        final K key;
        final long hash64;
        V value;
        int freq;
        boolean inMain;
        boolean alive;

        Entry(K key, long hash64, V value, boolean inMain) {
            this.key = key;
            this.hash64 = hash64;
            this.value = value;
            this.inMain = inMain;
            this.alive = true;
        }
    }

    private final int smallCap;
    private final int mainCap;
    private final int ghostCap;
    private final Entry<K, V>[] smallRing;
    private final Entry<K, V>[] mainRing;
    private final long[] ghostRing;
    private final HashMap<K, Entry<K, V>> index;

    private int smallHead;
    private int smallTail;
    private int smallSize;

    private int mainHead;
    private int mainTail;
    private int mainSize;

    private int ghostTail;
    private int ghostSize;

    @SuppressWarnings("unchecked")
    public S3FifoCache(int capacity) {
        int cap = Math.max(8, capacity);
        this.smallCap = Math.max(2, cap / 10);
        this.mainCap = Math.max(6, cap - smallCap);
        this.ghostCap = cap;
        this.smallRing = (Entry<K, V>[]) new Entry[smallCap];
        this.mainRing = (Entry<K, V>[]) new Entry[mainCap];
        this.ghostRing = new long[ghostCap];
        this.index = new HashMap<>(cap * 2);
    }

    @Nullable
    public synchronized V get(K key) {
        if (key == null) {
            return null;
        }
        Entry<K, V> e = index.get(key);
        if (e == null || !e.alive) {
            return null;
        }
        if (e.freq < MAX_FREQ) {
            e.freq++;
        }
        return e.value;
    }

    public synchronized void put(K key, V value) {
        if (key == null || value == null) {
            return;
        }
        Entry<K, V> existing = index.get(key);
        if (existing != null && existing.alive) {
            existing.value = value;
            if (existing.freq < MAX_FREQ) {
                existing.freq++;
            }
            return;
        }

        long h64 = hashKey64(key);
        boolean inGhost = removeFromGhost(h64);

        if (inGhost) {
            while (mainSize >= mainCap) {
                evictMain();
            }
            Entry<K, V> entry = new Entry<>(key, h64, value, true);
            enqueueMain(entry);
            index.put(key, entry);
        } else {
            while (smallSize >= smallCap) {
                evictSmall();
            }
            Entry<K, V> entry = new Entry<>(key, h64, value, false);
            enqueueSmall(entry);
            index.put(key, entry);
        }
    }

    public synchronized int size() {
        return index.size();
    }

    public synchronized void evictAll() {
        index.clear();
        for (int i = 0; i < smallCap; i++) {
            smallRing[i] = null;
        }
        for (int i = 0; i < mainCap; i++) {
            mainRing[i] = null;
        }
        smallHead = smallTail = smallSize = 0;
        mainHead = mainTail = mainSize = 0;
        ghostTail = ghostSize = 0;
    }

    private void enqueueSmall(Entry<K, V> e) {
        smallRing[smallTail] = e;
        smallTail = (smallTail + 1) % smallCap;
        smallSize++;
    }

    private Entry<K, V> dequeueSmall() {
        Entry<K, V> e = smallRing[smallHead];
        smallRing[smallHead] = null;
        smallHead = (smallHead + 1) % smallCap;
        smallSize--;
        return e;
    }

    private void enqueueMain(Entry<K, V> e) {
        mainRing[mainTail] = e;
        mainTail = (mainTail + 1) % mainCap;
        mainSize++;
    }

    private Entry<K, V> dequeueMain() {
        Entry<K, V> e = mainRing[mainHead];
        mainRing[mainHead] = null;
        mainHead = (mainHead + 1) % mainCap;
        mainSize--;
        return e;
    }

    private void evictSmall() {
        while (smallSize > 0) {
            Entry<K, V> tail = dequeueSmall();
            if (tail == null || !tail.alive) {
                continue;
            }
            if (tail.freq > 0) {
                // Promoted to Main FIFO on reuse (scan-resistant admission).
                tail.freq = 0;
                tail.inMain = true;
                while (mainSize >= mainCap) {
                    evictMain();
                }
                enqueueMain(tail);
            } else {
                // One-hit wonder: evict immediately without touching Main, record 64-bit ghost hash.
                tail.alive = false;
                index.remove(tail.key);
                addToGhost(tail.hash64);
                return;
            }
        }
    }

    private void evictMain() {
        while (mainSize > 0) {
            Entry<K, V> tail = dequeueMain();
            if (tail == null || !tail.alive) {
                continue;
            }
            if (tail.freq > 0) {
                tail.freq--;
                enqueueMain(tail);
            } else {
                tail.alive = false;
                index.remove(tail.key);
                return;
            }
        }
    }

    private void addToGhost(long h64) {
        if (h64 == 0L) {
            h64 = 1L;
        }
        ghostRing[ghostTail] = h64;
        ghostTail = (ghostTail + 1) % ghostCap;
        if (ghostSize < ghostCap) {
            ghostSize++;
        }
    }

    private boolean removeFromGhost(long h64) {
        if (h64 == 0L) {
            h64 = 1L;
        }
        for (int i = 0; i < ghostSize; i++) {
            if (ghostRing[i] == h64) {
                ghostRing[i] = 0L;
                return true;
            }
        }
        return false;
    }

    private static long hashKey64(Object key) {
        if (key instanceof CharSequence) {
            return FibonacciLongSet.hashString64((CharSequence) key);
        }
        long h = key.hashCode();
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return h == 0L ? 1L : h;
    }
}
