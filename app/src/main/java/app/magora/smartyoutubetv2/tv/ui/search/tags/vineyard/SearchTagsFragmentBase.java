package app.magora.smartyoutubetv2.tv.ui.search.tags.vineyard;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.leanback.app.RowsSupportFragment;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.ClassPresenterSelector;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.RowHeaderPresenter;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.RowPresenter.ViewHolder;
import androidx.leanback.widget.SpeechRecognitionCallback;
import app.magora.sharedutils.helpers.MessageHelpers;
import app.magora.sharedutils.helpers.PermissionHelpers;
import app.magora.sharedutils.mylogger.Log;
import app.magora.smartyoutubetv2.common.app.models.search.SearchTagsProvider;
import app.magora.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import app.magora.smartyoutubetv2.common.app.views.SearchView;
import app.magora.smartyoutubetv2.common.prefs.MainUIData;
import app.magora.smartyoutubetv2.common.prefs.SearchData;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.adapter.vineyard.PaginationAdapter;
import app.magora.smartyoutubetv2.tv.adapter.vineyard.TagAdapter;
import app.magora.smartyoutubetv2.tv.presenter.CustomListRowPresenter;
import app.magora.smartyoutubetv2.tv.presenter.base.OnItemLongPressedListener;
import app.magora.smartyoutubetv2.tv.presenter.vineyard.TagPresenter;
import app.magora.smartyoutubetv2.tv.ui.mod.leanback.misc.ProgressBarManager;
import app.magora.smartyoutubetv2.tv.ui.mod.leanback.search.SearchSupportFragment;

import net.gotev.speech.GoogleVoiceTypingDisabledException;
import net.gotev.speech.Speech;
import net.gotev.speech.SpeechDelegate;
import net.gotev.speech.SpeechRecognitionNotAvailable;
import net.gotev.speech.SpeechUtil;

import java.util.ArrayList;
import java.util.List;

public abstract class SearchTagsFragmentBase extends SearchSupportFragment
        implements SearchSupportFragment.SearchResultProvider, SearchView {
    private static final String TAG = SearchTagsFragmentBase.class.getSimpleName();
    private static final int REQUEST_SPEECH = 0x00000010;

    private static final int MULTI_ROW_HISTORY_THRESHOLD = 6;
    private TagAdapter mSearchTagsAdapter;
    //private ObjectAdapter mItemResultsAdapter;
    private ArrayObjectAdapter mResultsAdapter; // contains tags adapter and results adapter (see attachAdapter method)
    private ListRowPresenter mResultsPresenter;
    private TagListRowPresenter mTagRowPresenter;
    private TagPresenter mTagsPresenter;

    private static final class TagListRow extends ListRow {
        final int numRows;

        TagListRow(HeaderItem header, ObjectAdapter adapter, int numRows) {
            super(header, adapter);
            this.numRows = numRows;
        }
    }

    /**
     * Shadow-free, compact multi-row chip presenter backed by HorizontalGridView.setNumRows(1|2).
     * Keeps Row 1 and Row 2 tightly spaced (8dp vertical, 10dp horizontal) inside a single ListRow
     * instead of inheriting RowsSupportFragment's tall video-row gap.
     */
    private static final class TagListRowPresenter extends ListRowPresenter {
        TagListRowPresenter() {
            super(FocusHighlight.ZOOM_FACTOR_NONE, false);
            setShadowEnabled(false);
            setSelectEffectEnabled(false);
            setHeaderPresenter(new CompactTagHeaderPresenter());
        }

        @Override
        public boolean isUsingDefaultListSelectEffect() {
            return false;
        }

        @Override
        protected void initializeRowViewHolder(RowPresenter.ViewHolder holder) {
            super.initializeRowViewHolder(holder);
            if (holder instanceof ListRowPresenter.ViewHolder) {
                HorizontalGridView gridView = ((ListRowPresenter.ViewHolder) holder).getGridView();
                float d = gridView.getResources().getDisplayMetrics().density;
                gridView.setHorizontalSpacing(Math.round(10f * d));
                gridView.setVerticalSpacing(Math.round(8f * d));
                gridView.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
                gridView.setPadding(
                        gridView.getPaddingLeft(),
                        Math.round(4f * d),
                        gridView.getPaddingRight(),
                        Math.round(8f * d));
                gridView.setClipToPadding(false);
                gridView.setClipChildren(false);
            }
            if (holder.view instanceof ViewGroup) {
                float d = holder.view.getResources().getDisplayMetrics().density;
                holder.view.setPadding(
                        holder.view.getPaddingLeft(),
                        Math.round(2f * d),
                        holder.view.getPaddingRight(),
                        Math.round(4f * d));
            }
        }

        @Override
        protected void onBindRowViewHolder(RowPresenter.ViewHolder holder, Object item) {
            if (holder instanceof ListRowPresenter.ViewHolder && item instanceof TagListRow) {
                HorizontalGridView gridView = ((ListRowPresenter.ViewHolder) holder).getGridView();
                gridView.setNumRows(((TagListRow) item).numRows);
                gridView.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            super.onBindRowViewHolder(holder, item);
        }
    }

    private static final class CompactTagHeaderPresenter extends RowHeaderPresenter {
        @Override
        public void onBindViewHolder(androidx.leanback.widget.Presenter.ViewHolder viewHolder, Object item) {
            super.onBindViewHolder(viewHolder, item);
            if (viewHolder.view instanceof android.widget.TextView) {
                android.widget.TextView tv = (android.widget.TextView) viewHolder.view;
                app.magora.smartyoutubetv2.common.prefs.ThemeTokens tokens =
                        app.magora.smartyoutubetv2.common.prefs.CardStyleData.instance(tv.getContext()).getTokens();
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tv.setTextColor(tokens.inkSecondary);
                float d = tv.getResources().getDisplayMetrics().density;
                tv.setPadding(tv.getPaddingLeft(), Math.round(2f * d), tv.getPaddingRight(), Math.round(4f * d));
            }
        }
    }

    private boolean mIsStopping;
    private SearchTagsProvider mSearchTagsProvider;
    private ProgressBarManager mProgressBarManager;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mProgressBarManager = new ProgressBarManager();
        mResultsPresenter = new CustomListRowPresenter();
        mResultsPresenter.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        mTagRowPresenter = new TagListRowPresenter();
        ClassPresenterSelector rowSelector = new ClassPresenterSelector();
        rowSelector.addClassPresenter(TagListRow.class, mTagRowPresenter);
        rowSelector.addClassPresenter(ListRow.class, mResultsPresenter);
        mResultsAdapter = new ArrayObjectAdapter(rowSelector);
        mTagsPresenter = new TagPresenter();
        mSearchTagsAdapter = new TagAdapter(getContext(), mTagsPresenter, "");
        setSearchResultProvider(this);
        setupListenersAndPermissions();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = super.onCreateView(inflater, container, savedInstanceState);

        if (root != null && getContext() != null) {
            app.magora.smartyoutubetv2.common.prefs.ThemeTokens tokens =
                    app.magora.smartyoutubetv2.common.prefs.CardStyleData.instance(getContext()).getTokens();
            root.setBackgroundColor(tokens.canvas);
            android.widget.EditText editor = root.findViewById(R.id.lb_search_text_editor);
            if (editor != null) {
                editor.setTextColor(tokens.inkPrimary);
                editor.setHintTextColor(tokens.inkSecondary);
            }
            for (int orbId : new int[] { R.id.lb_search_bar_speech_orb, R.id.search_settings_orb, R.id.lb_search_bar_search_orb }) {
                View orb = root.findViewById(orbId);
                if (orb instanceof androidx.leanback.widget.SearchOrbView) {
                    androidx.leanback.widget.SearchOrbView sov = (androidx.leanback.widget.SearchOrbView) orb;
                    sov.setOrbColors(new androidx.leanback.widget.SearchOrbView.Colors(
                            tokens.surface2, tokens.surface2, tokens.inkPrimary));
                    View orbCircle = sov.findViewById(R.id.search_orb);
                    if (orbCircle != null) {
                        orbCircle.setBackground(app.magora.smartyoutubetv2.tv.util.UiStyleHelper
                                .createCircularOrbDrawable(getContext()));
                    }
                    View.OnFocusChangeListener existing = sov.getOnFocusChangeListener();
                    sov.setOnFocusChangeListener((v, hasFocus) -> {
                        if (existing != null) {
                            existing.onFocusChange(v, hasFocus);
                        }
                        if (orbCircle != null) {
                            orbCircle.setSelected(hasFocus);
                        }
                    });
                }
            }
        }

        mProgressBarManager.setRootView((ViewGroup) root);

        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        mIsStopping = false;
    }

    @Override
    public void onStop() {
        super.onStop();
        mIsStopping = true;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        switch (requestCode) {
            case REQUEST_SPEECH:
                switch (resultCode) {
                    case Activity.RESULT_OK:
                        setSearchQuery(data, true);
                        break;
                    case Activity.RESULT_CANCELED:
                        Log.i(TAG, "Recognizer canceled");
                        break;
                }
                break;
        }
    }

    @Override
    public ObjectAdapter getResultsAdapter() {
        return mResultsAdapter;
    }

    @Override
    public void showProgressBar(boolean show) {
        if (show) {
            mProgressBarManager.show();
        } else {
            mProgressBarManager.hide();
        }
    }

    protected abstract void onItemViewSelected(Object item);
    
    protected abstract void onItemViewClicked(Object item);

    protected void setSearchTagsProvider(SearchTagsProvider provider) {
        mSearchTagsProvider = provider;
    }

    protected void setSearchTagsLongPressListener(OnItemLongPressedListener listener) {
        mTagsPresenter.setOnItemViewLongPressedListener(listener);
    }

    public boolean isStopping() {
        return mIsStopping;
    }

    public boolean hasResults() {
        return mResultsAdapter.size() > 0;
    }

    @SuppressWarnings("deprecation")
    private void setupListenersAndPermissions() {
        setOnItemViewClickedListener((itemViewHolder, item, rowViewHolder, row) -> onItemViewClicked(item));
        setOnItemViewSelectedListener((itemViewHolder, item, rowViewHolder, row) -> onItemViewSelected(item));

        // All needed permissions acquired inside SearchBar component.
        // See: androidx.leanback.widget.SearchBar.startRecognition()
        //if (SpeechRecognizer.isRecognitionAvailable(getContext())) {
        //    PermissionHelpers.verifyMicPermissions(getContext());
        //}

        // NOTE: External recognizer makes voice search behave unexpectedly (broken by Google app updates).
        // You should avoid using it till there be a solution.

        switch (getSearchData().getSpeechRecognizerType()) {
            case SearchData.SPEECH_RECOGNIZER_SYSTEM:
                // Don't uncomment. Sometimes system recognizer works on lower api
                // Do nothing unless we have old api.
                // Internal recognizer needs API >= 23. See: androidx.leanback.widget.SearchBar.startRecognition()
                //if (Build.VERSION.SDK_INT < 23) {
                //    setSpeechRecognitionCallback(mDefaultCallback);
                //}
                break;
            case SearchData.SPEECH_RECOGNIZER_INTENT:
                setSpeechRecognitionCallback(mDefaultCallback);
                break;
            case SearchData.SPEECH_RECOGNIZER_GOTEV:
                Speech.init(getContext());
                setSpeechRecognitionCallback(mGotevCallback);
                break;
        }
    }

    protected void stopSpeechService() {
        // Note: Other services don't need to be stopped

        if (getSearchData().getSpeechRecognizerType() != SearchData.SPEECH_RECOGNIZER_GOTEV) {
            return;
        }

        try {
            Speech.getInstance().stopListening();
        } catch (IllegalArgumentException | NoSuchMethodError e) { // Speech service not registered/Android 4 (no such method)
            e.printStackTrace();
        }
    }

    protected void loadSearchTags(String searchQuery) {
        searchTaggedPosts(searchQuery);
    }

    private void searchTaggedPosts(String query) {
        mSearchTagsAdapter.setTag(query);
        mResultsAdapter.clear();
        mSearchTagsAdapter.clear();
        performTagSearch(mSearchTagsAdapter);
    }

    private void performTagSearch(TagAdapter adapter) {
        if (mSearchTagsProvider == null) {
            return;
        }

        String query = adapter.getAdapterOptions().get(PaginationAdapter.KEY_TAG);
        boolean isEmptyQuery = (query == null || query.isEmpty());
        mTagsPresenter.setHistoryMode(isEmptyQuery);
        mSearchTagsProvider.search(query, results -> {
            if (results == null || results.isEmpty()) {
                return;
            }
            String sectionTitle = getContext() != null
                    ? getContext().getString(isEmptyQuery ? R.string.header_history : R.string.suggestions)
                    : "";
            HeaderItem header = new HeaderItem(0, sectionTitle);
            int numRows = (isEmptyQuery && results.size() > MULTI_ROW_HISTORY_THRESHOLD) ? 2 : 1;
            adapter.addAllItems(results);
            attachTagAdapter(0, header, adapter, numRows);
        });
    }

    private List<String> toCompletions(List<Tag> results) {
        List<String> result = null;

        if (results != null) {
            result = new ArrayList<>();

            for (Tag tag : results) {
                result.add(tag.tag);
            }
        }

        return result;
    }

    /**
     * Disable scrolling on partially updated rows. This prevent controls from misbehaving.
     */
    protected void freeze(boolean freeze) {
        // Disable scrolling on partially updated rows. This prevent controls from misbehaving.
        RowsSupportFragment rowsSupportFragment = getRowsSupportFragment();
        if (mResultsPresenter != null && rowsSupportFragment != null) {
            int pos = rowsSupportFragment.getSelectedPosition();
            ViewHolder vh = rowsSupportFragment.getRowViewHolder(pos);
            Object row = (pos >= 0 && pos < mResultsAdapter.size()) ? mResultsAdapter.get(pos) : null;
            if (vh != null && !(row instanceof TagListRow)) {
                mResultsPresenter.freeze(vh, freeze);
            }
        }
    }

    private void attachTagAdapter(int index, HeaderItem header, ObjectAdapter adapter, int numRows) {
        if (mResultsAdapter != null && !containsAdapter(adapter)) {
            index = Math.min(index, mResultsAdapter.size());
            mResultsAdapter.add(index, new TagListRow(header, adapter, numRows));
        }
    }

    protected void attachAdapter(int index, ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            if (!containsAdapter(adapter)) {
                index = Math.min(index, mResultsAdapter.size());
                mResultsAdapter.add(index, new ListRow(adapter));
            }
        }
    }

    protected void attachAdapter(int index, HeaderItem header, ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            if (!containsAdapter(adapter)) {
                index = Math.min(index, mResultsAdapter.size());
                mResultsAdapter.add(index, new ListRow(header, adapter));
            }
        }
    }

    protected void detachAdapter(int index) {
        if (mResultsAdapter != null && index < mResultsAdapter.size()) {
            mResultsAdapter.removeItems(index, 1);
        }
    }

    protected void clearTags() {
        detachAdapterByRef(mSearchTagsAdapter);
    }

    protected void removeTag(Tag tag) {
        removeTagFromAdapter(mSearchTagsAdapter, tag);
    }

    private boolean removeTagFromAdapter(TagAdapter adapter, Tag tag) {
        if (containsAdapter(adapter) && adapter.indexOf(tag) >= 0) {
            adapter.remove(tag);
            if (adapter.size() == 0) {
                detachAdapterByRef(adapter);
            }
            return true;
        }
        return false;
    }

    private void detachAdapterByRef(ObjectAdapter adapter) {
        if (mResultsAdapter == null) {
            return;
        }
        for (int i = 0; i < mResultsAdapter.size(); i++) {
            ListRow row = (ListRow) mResultsAdapter.get(i);
            if (row.getAdapter() == adapter) {
                detachAdapter(i);
                return;
            }
        }
    }

    protected boolean containsAdapter(ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            for (int i = 0; i < mResultsAdapter.size(); i++) {
                ListRow row = (ListRow) mResultsAdapter.get(i);
                if (row.getAdapter() == adapter) {
                    return true;
                }
            }
        }

        return false;
    }

    private MainUIData getMainUIData() {
        return MainUIData.instance(getContext());
    }

    private SearchData getSearchData() {
        return SearchData.instance(getContext());
    }

    @SuppressWarnings("deprecation")
    private final SpeechRecognitionCallback mDefaultCallback = () -> {
        if (isAdded()) {
            if (PermissionHelpers.hasMicPermissions(getContext())) {
                MessageHelpers.showMessage(getContext(), R.string.disable_mic_permission);
            }

            try {
                startActivityForResult(getRecognizerIntent(), REQUEST_SPEECH);
            } catch (ActivityNotFoundException e) {
                Log.e(TAG, "Cannot find activity for speech recognizer", e);
            } catch (NullPointerException e) {
                Log.e(TAG, "Speech recognizer can't obtain applicationInfo", e);
            }
        } else {
            Log.e(TAG, "Can't perform search. Fragment is detached.");
        }
    };

    @SuppressWarnings("deprecation")
    private final SpeechRecognitionCallback mGotevCallback = () -> {
        if (isAdded()) {
            try {
                // you must have android.permission.RECORD_AUDIO granted at this point
                PermissionHelpers.verifyMicPermissions(getContext());
                Speech.getInstance().startListening(new SpeechDelegate() {
                    @Override
                    public void onStartOfSpeech() {
                        Log.i(TAG, "speech recognition is now active");
                        showListening();
                    }

                    @Override
                    public void onSpeechRmsChanged(float value) {
                        Log.d(TAG, "rms is now: " + value);
                    }

                    @Override
                    public void onSpeechPartialResults(List<String> results) {
                        StringBuilder str = new StringBuilder();
                        for (String res : results) {
                            str.append(res).append(" ");
                        }

                        String result = str.toString().trim();
                        Log.i(TAG, "partial result: " + result);
                        setSearchQuery(result, true);

                        showNotListening();
                    }

                    @Override
                    public void onSpeechResult(String result) {
                        Log.i(TAG, "result: " + result);
                        setSearchQuery(result, true);

                        showNotListening();
                    }
                });
            } catch (SpeechRecognitionNotAvailable | GoogleVoiceTypingDisabledException exc) {
                Log.e(TAG, "Speech recognition is not available on this device!");
                // You can prompt the user if he wants to install Google App to have
                // speech recognition, and then you can simply call:
                try {
                    SpeechUtil.redirectUserToGoogleAppOnPlayStore(getContext());
                } catch (ActivityNotFoundException | NullPointerException e) {
                    // NullPointerException: android.os.Parcel.readException (Parcel.java:1478)
                    e.printStackTrace();
                }
            }
        } else {
            Log.e(TAG, "Can't perform search. Fragment is detached.");
        }
    };
}