package app.magora.smartyoutubetv2.tv.adapter;

import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.PresenterSelector;

import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.misc.WeakHashSet;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class VideoGroupObjectAdapter extends ObjectAdapter {
    private static final WeakHashSet<VideoGroupObjectAdapter> sAdapterRegistry = new WeakHashSet<>();
    private final List<Video> mVideoItems = new ArrayList<>();
    // CopyOnWriteArrayList to fix Fatal Exception: java.lang.ArrayIndexOutOfBoundsException: length=10; index=-1
    private final List<VideoGroup> mVideoGroups = new CopyOnWriteArrayList<>(); // keep groups from being garbage collected
    private static final int TYPE_ADD = 0;
    private static final int TYPE_REMOVE = 1;
    private static final int TYPE_SYNC = 2;

    public VideoGroupObjectAdapter(VideoGroup videoGroup, Presenter presenter) {
        super(presenter);

        initData(videoGroup);
    }

    public VideoGroupObjectAdapter(VideoGroup videoGroup, PresenterSelector presenter) {
        super(presenter);

        initData(videoGroup);
    }

    public VideoGroupObjectAdapter(Presenter presenter) {
        this(null, presenter);
    }

    public VideoGroupObjectAdapter(PresenterSelector presenter) {
        this(null, presenter);
    }

    private void initData(VideoGroup videoGroup) {
        sAdapterRegistry.add(this);

        if (videoGroup != null) {
            add(videoGroup);
        }
    }

    @Override
    public int size() {
        return mVideoItems.size();
    }

    @Override
    public Object get(int index) {
        if (index < 0 || index >= mVideoItems.size()) {
            return null;
        }

        return mVideoItems.get(index);
    }

    public List<Video> getAll() {
        return mVideoItems;
    }

    public List<VideoGroup> getAllGroups() {
        return mVideoGroups;
    }

    public void add(VideoGroup group) {
        if (group == null || group.getVideos() == null) {
            return;
        }

        // Pre-shape StaticLayouts off the main thread so Browse scrolling hits the text cache at ~0.02 ms.
        app.magora.smartyoutubetv2.tv.ui.widgets.flatcard.FlatVideoCardView.preShapeVideosAsync(group.getVideos());

        if (group.getAction() == VideoGroup.ACTION_PREPEND) {
            prepend(group); // add at the begin of the existing group
        } else {
            append(group); // add at the end of the the existing group
        }

        notifyOtherAdapters(group, TYPE_ADD);
    }

    public void add(List<Video> videos) {
        if (videos == null || videos.isEmpty()) {
            return;
        }

        add(VideoGroup.from(videos));
    }

    private void prepend(VideoGroup group) {
        int begin = mVideoItems.size();

        if (mVideoGroups.contains(group)) {
            mVideoItems.addAll(0, group.getVideos().subList(begin, group.getVideos().size()));
        } else {
            mVideoItems.addAll(0, group.getVideos());
            mVideoGroups.add(0, group);
        }

        // Fix double item blinking by specifying exact range
        notifyItemRangeInserted(0, mVideoItems.size() - begin);
    }

    private void append(VideoGroup group) {
        int begin = mVideoItems.size();

        if (mVideoGroups.contains(group)) {
            int end = group.getVideos().size();
            if (begin > end) {
                mVideoItems.addAll(group.getVideos());
            } else {
                mVideoItems.addAll(group.getVideos().subList(begin, end));
            }
        } else {
            mVideoItems.addAll(group.getVideos());
            mVideoGroups.add(group);
        }

        // Fix double item blinking by specifying exact range
        notifyItemRangeInserted(begin, mVideoItems.size() - begin);
    }

    /**
     * Compare by reference. Because there may be multiple same videos.
     */
    public int indexOf(Video item) {
        // Compare by reference. Because there may be multiple same videos.
        for (int i = 0, size = mVideoItems.size(); i < size; i++) {
            if (mVideoItems.get(i) == item) {
                return i;
            }
        }

        return -1;
    }

    /**
     * Regular compare. Use with caution!<br/>
     * UI may consists of multiple rows with same video or even multiple videos in the same row.
     */
    public int indexOfAlt(Video item) {
        for (int i = 0, size = mVideoItems.size(); i < size; i++) {
            if (mVideoItems.get(i).equals(item)) {
                return i;
            }
        }

        return -1;
    }

    /**
     * Clear takes some time. Do not call it immediately before the add or you'll get an exception!
     * IndexOutOfBoundsException: Invalid item position... GridLayoutManager.getViewForPosition
     */
    public void clear() {
        int itemCount = mVideoItems.size();
        mVideoItems.clear();
        mVideoGroups.clear();
        if (itemCount != 0) {
            // NOTE: Crashes RecycleView IndexOutOfBoundsException when doing add immediately after clear
            notifyItemRangeRemoved(0, itemCount);
        }
    }

    public void remove(VideoGroup group) {
        for (Video video : group.getVideos()) {
            while (true) { // remove all occurrences of the same element (if present)
                int index = mVideoItems.indexOf(video);
                if (index != -1) {
                    mVideoItems.remove(index);
                    notifyItemRangeRemoved(index, 1);
                    removeFromGroup(video);
                } else {
                    break;
                }
            }
        }

        notifyOtherAdapters(group, TYPE_REMOVE);
    }

    public void removeAuthor(VideoGroup group) {
        String author = group.getVideos().get(0).getAuthor(); // assume same author
        List<Video> result = Helpers.filter(mVideoItems, video -> Helpers.equals(author, video.getAuthor()));
        if (result != null) {
            remove(VideoGroup.from(result));
        }
    }

    public void sync(VideoGroup group) {
        for (Video video : group.getVideos()) {
            // Search for multiple occurrences (e.g. History section)
            for (int i = 0; i < mVideoItems.size(); i++) {
                Video origin = mVideoItems.get(i);
                if (origin.equals(video)) {
                    origin.sync(video);
                    notifyItemRangeChanged(i, 1);
                }
            }
        }

        notifyOtherAdapters(group, TYPE_SYNC);
    }

    /**
     * Reconciles this row in place against {@code group} using stable 64-bit video keys so
     * unchanged cards keep their ViewHolder and thumbnail untouched with zero screen flicker.
     */
    public void reconcile(VideoGroup group) {
        if (group == null || group.getVideos() == null) {
            return;
        }
        app.magora.smartyoutubetv2.tv.ui.widgets.flatcard.FlatVideoCardView.preShapeVideosAsync(group.getVideos());
        app.magora.smartyoutubetv2.common.misc.FeedDiffReconciler.reconcileInPlace(
                mVideoItems,
                group.getVideos(),
                new app.magora.smartyoutubetv2.common.misc.FeedDiffReconciler.Listener() {
                    @Override
                    public void onItemChanged(int index) {
                        notifyItemRangeChanged(index, 1);
                    }

                    @Override
                    public void onItemRangeInserted(int start, int count) {
                        notifyItemRangeInserted(start, count);
                    }

                    @Override
                    public void onItemRangeRemoved(int start, int count) {
                        notifyItemRangeRemoved(start, count);
                    }
                });
        mVideoGroups.clear();
        mVideoGroups.add(group);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void removeFromGroup(Video video) {
        if (video != null && video.getGroup() != null) {
            video.getGroup().removeForever(video);
        }
    }

    private void notifyOtherAdapters(VideoGroup group, int type) {
        sAdapterRegistry.forEach(adapter -> {
            if (adapter == this || adapter.isEmpty()) {
                return;
            }

            List<VideoGroup> groups = adapter.getAllGroups();

            if (groups.isEmpty()) {
                return;
            }

            VideoGroup lastGroup = groups.get(groups.size() - 1);
            boolean adapterFound = lastGroup.getId() == group.getId();

            if (adapterFound) {
                switch (type) {
                    case TYPE_ADD:
                        adapter.add(group);
                        break;
                    case TYPE_REMOVE:
                        adapter.remove(group);
                        break;
                    case TYPE_SYNC:
                        adapter.sync(group);
                        break;
                }
                sAdapterRegistry.stopForEach();
            }
        });
    }
}
