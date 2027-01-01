package com.liskovsoft.smartyoutubetv2.tv.ui.dialogs.other;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.preference.DialogPreference;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.ChatReceiver;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.preference.LeanbackPreferenceDialogFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.chat.ChatItemMessage;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.chat.TvMessagesAdapter;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class ChatPreferenceDialogFragment extends LeanbackPreferenceDialogFragment {
    private boolean mIsTransparent;
    private ChatReceiver mChatReceiver;
    private CharSequence mDialogTitle;

    public static ChatPreferenceDialogFragment newInstance(ChatReceiver chatReceiver, String key) {
        final Bundle args = new Bundle(1);
        args.putString(ARG_KEY, key);

        final ChatPreferenceDialogFragment fragment = new ChatPreferenceDialogFragment();
        fragment.setArguments(args);
        fragment.mChatReceiver = chatReceiver;

        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (savedInstanceState == null) {
            final DialogPreference preference = getPreference();
            mDialogTitle = preference.getDialogTitle();
        }
    }

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        final View view = inflater.inflate(R.layout.chat_preference_fragment, container, false);
        com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.styleDialogSheet(view, mIsTransparent);

        final CharSequence title = mDialogTitle;
        if (!TextUtils.isEmpty(title)) {
            final TextView titleView = view.findViewById(R.id.decor_title);
            titleView.setText(title);
        }

        RecyclerView messagesList = view.findViewById(R.id.messagesList);
        TvMessagesAdapter adapter = new TvMessagesAdapter(
                (imageView, url) -> Glide.with(view.getContext())
                        .load(url)
                        .apply(ViewUtil.glideOptions())
                        .circleCrop()
                        .into(imageView),
                true, false, 30);
        adapter.setMaxItemsCount(120);
        adapter.attachTo(messagesList, true);

        if (mChatReceiver != null) {
            mChatReceiver.setCallback(chatItem -> adapter.addToStart(ChatItemMessage.from(chatItem), true));
        }

        if (mIsTransparent) {
            ViewUtil.enableTransparentDialog(getActivity(), view);
        }

        return view;
    }

    public void enableTransparent(boolean enable) {
        mIsTransparent = enable;
    }
}
