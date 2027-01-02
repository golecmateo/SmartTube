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
import com.liskovsoft.mediaserviceinterfaces.data.CommentGroup;
import com.liskovsoft.mediaserviceinterfaces.data.CommentItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.CommentsReceiver;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.CommentsReceiver.Backup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.CommentsReceiver.Callback;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.preference.LeanbackPreferenceDialogFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.chat.ChatItemMessage;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.chat.TvMessagesAdapter;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

import java.util.List;

public class CommentsPreferenceDialogFragment extends LeanbackPreferenceDialogFragment {
    private boolean mIsTransparent;
    private CommentsReceiver mCommentsReceiver;
    private CharSequence mDialogTitle;
    private CommentGroup mCurrentGroup;
    private List<ChatItemMessage> mBackupMessages;
    private ChatItemMessage mFocusedMessage;

    private static class CommentsBackup implements Backup {
        public CommentsBackup(List<ChatItemMessage> backupMessages, ChatItemMessage focusedMessage, CommentGroup currentGroup) {
            this.backupMessages = backupMessages;
            this.focusedMessage = focusedMessage;
            this.currentGroup = currentGroup;
        }

        public final List<ChatItemMessage> backupMessages;
        public final ChatItemMessage focusedMessage;
        public final CommentGroup currentGroup;
    }

    public static CommentsPreferenceDialogFragment newInstance(CommentsReceiver commentsReceiver, String key) {
        final Bundle args = new Bundle(1);
        args.putString(ARG_KEY, key);

        final CommentsPreferenceDialogFragment fragment = new CommentsPreferenceDialogFragment();
        fragment.setArguments(args);
        fragment.mCommentsReceiver = commentsReceiver;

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
            String cleanTitle = title.toString().replace("\uD83D\uDCAC", "").replace("  ", " ").trim();
            titleView.setText(cleanTitle);
        }

        if (mCommentsReceiver == null) {
            return view;
        }

        // Inline "+ Post comment" action pill inside the Comments drawer header (eliminates extra detour menu).
        if (view instanceof android.widget.LinearLayout) {
            android.widget.LinearLayout rootLayout = (android.widget.LinearLayout) view;
            float d = view.getResources().getDisplayMetrics().density;
            com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens tokens =
                    com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.instance(view.getContext()).getTokens();
            TextView postBtn = new TextView(view.getContext());
            postBtn.setText("+  " + view.getContext().getString(R.string.comment_post_voice));
            postBtn.setTextColor(tokens.inkPrimary);
            postBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f);
            postBtn.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
            postBtn.setFocusable(true);
            postBtn.setFocusableInTouchMode(false);
            postBtn.setClickable(true);
            int pH = Math.round(14f * d);
            int pV = Math.round(8f * d);
            postBtn.setPadding(pH, pV, pH, pV);
            postBtn.setBackground(com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.createActionPillDrawable(view.getContext(), false));
            postBtn.setOnClickListener(v -> com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog.show(
                    v.getContext(),
                    v.getContext().getString(R.string.comment_post_voice),
                    v.getContext().getString(R.string.comment_post_voice),
                    "",
                    draft -> {
                        if (draft != null && !draft.trim().isEmpty()) {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    v.getContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("comment", draft.trim()));
                            }
                            com.liskovsoft.sharedutils.helpers.MessageHelpers.showLongMessage(v.getContext(),
                                    "Comment copied to clipboard (YouTube TV API restricts direct posting)");
                        }
                        return true;
                    }));
            android.widget.LinearLayout.LayoutParams btnLp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int mH = Math.round(12f * d);
            int mV = Math.round(8f * d);
            btnLp.setMargins(mH, mV, mH, Math.round(4f * d));
            rootLayout.addView(postBtn, 1, btnLp);
        }

        RecyclerView messagesList = view.findViewById(R.id.messagesList);
        TvMessagesAdapter adapter = new TvMessagesAdapter(
                (imageView, url) -> Glide.with(view.getContext())
                        .load(url)
                        .apply(ViewUtil.glideOptions())
                        .circleCrop()
                        .into(imageView),
                true, false, 30);
        adapter.setLoadMoreListener((page, totalItemsCount) -> mCommentsReceiver.onLoadMore(mCurrentGroup));
        adapter.setOnMessageViewClickListener((v, message) -> mCommentsReceiver.onCommentClicked(message.getCommentItem()));
        adapter.setOnMessageViewLongClickListener((v, message) -> mCommentsReceiver.onCommentLongClicked(message.getCommentItem()));
        adapter.setOnMessageViewFocusListener((view1, message) -> mFocusedMessage = message);
        adapter.attachTo(messagesList, false);
        messagesList.requestFocus();
        adapter.setLoadingMessage(mCommentsReceiver.getLoadingMessage());

        mCommentsReceiver.setCallback(new Callback() {
            @Override
            public void onCommentGroup(CommentGroup commentGroup) {
                if (commentGroup == null || commentGroup.getComments() == null) {
                    adapter.setLoadingMessage(mCommentsReceiver.getErrorMessage());
                    return;
                }

                for (CommentItem commentItem : commentGroup.getComments()) {
                    if (ChatItemMessage.shouldSplit(commentItem)) {
                        List<ChatItemMessage> split = ChatItemMessage.fromSplit(view.getContext(), commentItem);
                        for (ChatItemMessage splitItem : split) {
                            appendMessage(adapter, splitItem);
                        }
                    } else {
                        appendMessage(adapter, ChatItemMessage.from(view.getContext(), commentItem));
                    }
                }
                if (adapter.getMessagesCount() == 0) {
                    adapter.setLoadingMessage(mCommentsReceiver.getErrorMessage());
                }
                if (mCurrentGroup == null || mCurrentGroup.getNextCommentsKey() == null) {
                    adapter.scrollToTop();
                }
                mCurrentGroup = commentGroup;

                if (adapter.getItemCount() <= 10 && mCurrentGroup.getNextCommentsKey() != null) {
                    mCommentsReceiver.onLoadMore(mCurrentGroup);
                }
            }

            @Override
            public void onBackup(Backup backup) {
                mBackupMessages = ((CommentsBackup) backup).backupMessages;
                mFocusedMessage = ((CommentsBackup) backup).focusedMessage;
                mCurrentGroup = ((CommentsBackup) backup).currentGroup;
                adapter.addToEnd(mBackupMessages);
                adapter.setFocusedMessage(mFocusedMessage);
                if (adapter.getMessagesCount() == 0) {
                    adapter.setLoadingMessage(mCommentsReceiver.getErrorMessage());
                }
                adapter.scrollToPosition(adapter.getMessagePosition(mFocusedMessage));
            }

            @Override
            public void onSync(CommentItem commentItem) {
                syncMessage(adapter, ChatItemMessage.from(view.getContext(), commentItem));
            }
        });

        if (mBackupMessages == null) {
            mCommentsReceiver.onStart();
        } else {
            adapter.addToEnd(mBackupMessages);
            adapter.setFocusedMessage(mFocusedMessage);
        }

        if (mIsTransparent) {
            ViewUtil.enableTransparentDialog(getActivity(), getParentFragment().getView());
            ViewUtil.enableTransparentDialog(getActivity(), view);
        }

        if (PlayerTweaksData.instance(getActivity()).isCommentsPlacedLeft()) {
            ViewUtil.enableLeftDialog(getActivity(), container);
        }

        return view;
    }

    private void appendMessage(TvMessagesAdapter adapter, ChatItemMessage message) {
        adapter.appendComment(message);

        if (mFocusedMessage == null && ChatItemMessage.checkMessage(message)) {
            mFocusedMessage = message;
            adapter.setFocusedMessage(message);
        }
    }

    private void syncMessage(TvMessagesAdapter adapter, ChatItemMessage message) {
        adapter.update(message);

        if ((mFocusedMessage == null || Helpers.equals(mFocusedMessage.getId(), message.getId())) && ChatItemMessage.checkMessage(message)) {
            mFocusedMessage = message;
            adapter.setFocusedMessage(message);
        }
    }

    public void enableTransparent(boolean enable) {
        mIsTransparent = enable;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        backupMessages();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (mCommentsReceiver != null && mFocusedMessage != null) {
            mCommentsReceiver.onFinish(new CommentsBackup(mBackupMessages, mFocusedMessage, mCurrentGroup));
        }
    }

    private void backupMessages() {
        View root = getView();
        if (root == null) {
            return;
        }
        RecyclerView messagesList = root.findViewById(R.id.messagesList);
        if (messagesList != null && messagesList.getAdapter() instanceof TvMessagesAdapter) {
            mBackupMessages = ((TvMessagesAdapter) messagesList.getAdapter()).getMessages();
        }
    }
}
