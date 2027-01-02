package app.magora.smartyoutubetv2.common.app.models.playback.service;

import android.annotation.SuppressLint;
import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.magora.sharedutils.helpers.Helpers;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.prefs.AppPrefs;
import app.magora.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import app.magora.smartyoutubetv2.common.utils.Utils;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public class VideoStateService implements ProfileChangeListener {
    @SuppressLint("StaticFieldLeak")
    private static VideoStateService sInstance;
    private static final int LOW_RAM_STATE_MAX_SIZE = 50;
    private static final int HIGH_RAM_STATE_MAX_SIZE = 300;
    private static final long PERSIST_DELAY_MS = 10_000;
    // Don't store state inside Video object.
    // As one video might correspond to multiple Video objects.
    private final int mMaxStates;
    private final StateList mStates;
    private final AppPrefs mPrefs;
    @Nullable private final app.magora.smartyoutubetv2.common.misc.BitcaskStateLog mBitcaskLog;
    private static final String DELIM = "&si;";
    private boolean mIsHistoryBroken;
    private final Runnable mPersistStateInt = () -> {
        try {
            persistStateInt();
        } catch (OutOfMemoryError e) {
            // NOP
        }
    };
    private long mSessionStartTimeMs;

    private VideoStateService(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        mMaxStates = Utils.isEnoughRam() ? HIGH_RAM_STATE_MAX_SIZE : LOW_RAM_STATE_MAX_SIZE;
        mStates = new StateList(mMaxStates);
        mBitcaskLog = context != null
                ? new app.magora.smartyoutubetv2.common.misc.BitcaskStateLog(
                        new java.io.File(context.getFilesDir(), "watch_state_v1.bin"))
                : null;
        restoreState();
    }

    public static VideoStateService instance(Context context) {
        if (sInstance == null && context != null) {
            sInstance = new VideoStateService(context.getApplicationContext());
        }

        return sInstance;
    }

    public List<State> getStates() {
        return mStates;
    }

    public @Nullable State getLastState() {
        if (isEmpty()) {
            return null;
        }

        return mStates.get(mStates.size() - 1);
    }

    public State getByVideoId(String videoId) {
        State state = mStates.getByVideoId(videoId);
        if (state == null && mBitcaskLog != null && videoId != null) {
            long packed = mBitcaskLog.getPackedPosDur(videoId);
            if (packed >= 0L) {
                Video v = new Video();
                v.videoId = videoId;
                return new State(
                        v,
                        app.magora.smartyoutubetv2.common.misc.BitcaskStateLog.unpackPositionMs(packed),
                        app.magora.smartyoutubetv2.common.misc.BitcaskStateLog.unpackDurationMs(packed));
            }
        }
        return state;
    }

    public void removeByVideoId(String videoId) {
        boolean removed = false;
        for (State state : mStates) {
            if (Helpers.equals(state.video.videoId, videoId)) {
                mStates.remove(state);
                removed = true;
            }
        }
        if (removed) {
            mStates.rebuildIndex();
        }
        persistState();
    }

    public boolean isEmpty() {
        return mStates.isEmpty();
    }

    public void save(State state) {
        mStates.add(state);
        if (mBitcaskLog != null && state != null && state.video != null && state.video.videoId != null) {
            mBitcaskLog.put(state.video.videoId, state.positionMs, state.durationMs);
        }
        persistState();
    }

    public void clear() {
        mStates.clear();
        if (mBitcaskLog != null) {
            mBitcaskLog.clear();
        }
        persistState();
    }

    public void setHistoryBroken(boolean isBroken) {
        mIsHistoryBroken = isBroken;
    }

    public boolean isHistoryBroken() {
        return mIsHistoryBroken;
    }

    public long getSessionStartTimeMs() {
        return mSessionStartTimeMs;
    }

    private void restoreState() {
        mStates.clear();
        String data = mPrefs.getStateUpdaterData();

        String[] split = Helpers.splitData(data);

        setStateData(Helpers.parseStr(split, 0));
        mIsHistoryBroken = Helpers.parseBoolean(split, 1);
        mSessionStartTimeMs = System.currentTimeMillis();
    }

    private void persistStateInt() {
        if (mIsHistoryBroken) {
            mPrefs.setStateUpdaterData(Helpers.mergeData(getStateData(), mIsHistoryBroken));
        } else {
            // Eliminate additional string creation with the merge
            mPrefs.setStateUpdaterData(getStateData());
        }
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    private void persistState() {
        // Improve memory and disc usage
        Utils.postDelayed(mPersistStateInt, PERSIST_DELAY_MS);
    }

    public static class State {
        private static final String DELIM = "&sf;";
        public final Video video;
        public final long positionMs;
        public final long durationMs;
        public final float speed;
        public final long timestamp = System.currentTimeMillis();

        public State(Video video, long positionMs) {
            this(video, positionMs, -1);
        }

        public State(Video video, long positionMs, long durationMs) {
            this(video, positionMs, durationMs, 1.0f);
        }

        public State(Video video, long positionMs, long durationMs, float speed) {
            this.video = video;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
            this.speed = speed;
        }

        public static State from(String spec) {
            if (spec == null) {
                return null;
            }

            String[] split = Helpers.split(spec, DELIM);

            String videoId = Helpers.parseStr(split, 0);
            long positionMs = Helpers.parseLong(split, 1);
            long durationMs = Helpers.parseLong(split, 2);
            float speed = Helpers.parseFloat(split, 3);

            Video video = Video.fromString(videoId);

            // backward compatibility
            if (video == null) {
                video = new Video();
                video.videoId = videoId;
            }

            if (durationMs == -1) {
                durationMs = video.getDurationMs();
            }

            if (durationMs > 0) {
                video.percentWatched = (positionMs * 100f) / durationMs;
            }

            return new State(video, positionMs, durationMs, speed);
        }

        @NonNull
        @Override
        public String toString() {
            return Helpers.merge(DELIM, video, positionMs, durationMs, speed);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (obj instanceof State) {
                return Helpers.equals(video, ((State) obj).video);
            }

            return false;
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }

    private void setStateDataSafe(String data) {
        try {
            setStateData(data);
        } catch (ArrayIndexOutOfBoundsException e) { // weird issue (NVidia Shield)
            e.printStackTrace();
        }
    }

    private void setStateData(String data) {
        if (data != null) {
            String[] split = Helpers.split(data, DELIM);
            // Restore in recency order without scanning and copying the shared list for each entry.
            // createSafeLRUList evicts before adding when already over the limit, so it holds one extra.
            Map<Video, State> restored = Helpers.createLRUMap(mMaxStates + 1);

            for (String spec : split) {
                State state = State.from(spec);

                if (state != null) {
                    restored.put(state.video, state);
                }
            }
            mStates.addAll(restored.values());
        }
    }

    private String getStateData() {
        StringBuilder sb = new StringBuilder();

        for (State state : mStates) {
            if (sb.length() != 0) {
                sb.append(DELIM);
            }

            sb.append(state);
        }

        return sb.toString();
    }

    /**
     * Thread-safe bounded LRU list with an O(1) videoId lookup index (matching first-entry lookup semantics).
     */
    private static final class StateList extends CopyOnWriteArrayList<State> {
        private final int mMaxEntries;
        private volatile Map<String, State> mByVideoId = Collections.emptyMap();

        StateList(int maxEntries) {
            mMaxEntries = maxEntries;
        }

        State getByVideoId(String videoId) {
            return mByVideoId.get(videoId);
        }

        @Override
        public boolean add(State element) {
            int existingIdx = indexOf(element);
            if (existingIdx >= 0) {
                super.remove(existingIdx);
            }

            if (size() > mMaxEntries) {
                super.remove(0);
            }

            boolean added = super.add(element);
            rebuildIndex();
            return added;
        }

        @Override
        public boolean addAll(Collection<? extends State> c) {
            boolean changed = super.addAll(c);
            if (changed) {
                rebuildIndex();
            }
            return changed;
        }

        @Override
        public boolean remove(Object o) {
            boolean removed = super.remove(o);
            if (removed) {
                rebuildIndex();
            }
            return removed;
        }

        @Override
        public void clear() {
            super.clear();
            mByVideoId = Collections.emptyMap();
        }

        void rebuildIndex() {
            int size = size();
            if (size == 0) {
                mByVideoId = Collections.emptyMap();
                return;
            }

            Map<String, State> index = new HashMap<>((int) (size / 0.75f) + 1);
            for (State state : this) {
                if (state != null && state.video != null) {
                    String videoId = state.video.videoId;
                    if (!index.containsKey(videoId)) {
                        index.put(videoId, state);
                    }
                }
            }
            mByVideoId = index;
        }
    }
}
