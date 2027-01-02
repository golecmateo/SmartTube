package app.magora.sharedutils.misc;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Thread-safe insertion-ordered weak set with O(1) membership checks and ReferenceQueue-driven
 * lazy cleanup. Replaces CopyOnWriteArrayList to eliminate O(n^2) array copying and GC churn
 * (#6419).
 */
public class WeakHashSet<T> {
    private final Object mLock = new Object();
    private final List<WeakReference<T>> mWeakReferences = new ArrayList<>();
    private final WeakHashMap<T, Boolean> mIndex = new WeakHashMap<>();
    private final ReferenceQueue<T> mQueue = new ReferenceQueue<>();
    private volatile boolean mIsBlocked;
    private volatile boolean mIsStopped;

    public interface OnItem<T> {
        void onItem(T item);
    }

    public boolean add(T item) {
        if (item == null) {
            return false;
        }
        synchronized (mLock) {
            if (mIndex.containsKey(item)) {
                return false;
            }
            drainDeadLocked();
            mIndex.put(item, Boolean.TRUE);
            mWeakReferences.add(new WeakReference<>(item, mQueue));
            return true;
        }
    }

    public boolean add(int idx, T item) {
        if (item == null) {
            return false;
        }
        synchronized (mLock) {
            if (mIndex.containsKey(item)) {
                return false;
            }
            drainDeadLocked();
            mIndex.put(item, Boolean.TRUE);
            int clamped = Math.max(0, Math.min(idx, mWeakReferences.size()));
            mWeakReferences.add(clamped, new WeakReference<>(item, mQueue));
            return true;
        }
    }

    public void remove(T item) {
        if (item == null) {
            return;
        }
        synchronized (mLock) {
            if (mIndex.remove(item) == null) {
                return;
            }
            for (Iterator<WeakReference<T>> it = mWeakReferences.iterator(); it.hasNext(); ) {
                T ref = it.next().get();
                if (ref == null || item.equals(ref)) {
                    it.remove();
                }
            }
        }
    }

    public int size() {
        synchronized (mLock) {
            drainDeadLocked();
            return mWeakReferences.size();
        }
    }

    public void forEach(OnItem<T> onItem) {
        if (mIsBlocked) {
            return;
        }

        mIsBlocked = true;
        mIsStopped = false;
        try {
            List<T> snapshot = asList();
            for (int i = 0, n = snapshot.size(); i < n; i++) {
                if (mIsStopped) {
                    break;
                }
                onItem.onItem(snapshot.get(i));
            }
        } finally {
            mIsBlocked = false;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            return false;
        }
        synchronized (mLock) {
            return mIndex.containsKey(item);
        }
    }

    public void clear() {
        synchronized (mLock) {
            mWeakReferences.clear();
            mIndex.clear();
            while (mQueue.poll() != null) {
                // drain queue
            }
        }
    }

    public boolean isEmpty() {
        synchronized (mLock) {
            drainDeadLocked();
            return mWeakReferences.isEmpty();
        }
    }

    private void drainDeadLocked() {
        boolean anyDead = false;
        while (true) {
            Reference<? extends T> dead = mQueue.poll();
            if (dead == null) {
                break;
            }
            anyDead = true;
        }
        if (anyDead) {
            for (Iterator<WeakReference<T>> it = mWeakReferences.iterator(); it.hasNext(); ) {
                if (it.next().get() == null) {
                    it.remove();
                }
            }
        }
    }

    public List<T> asList() {
        synchronized (mLock) {
            drainDeadLocked();
            List<T> result = new ArrayList<>(mWeakReferences.size());
            for (int i = 0, n = mWeakReferences.size(); i < n; i++) {
                T item = mWeakReferences.get(i).get();
                if (item != null) {
                    result.add(item);
                }
            }
            return result;
        }
    }

    public void stopForEach() {
        mIsStopped = true;
    }
}
