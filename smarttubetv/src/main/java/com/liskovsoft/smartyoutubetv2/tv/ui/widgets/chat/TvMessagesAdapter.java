package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.chat;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.tv.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight zero-dependency AndroidX RecyclerView adapter replacing the phone-era stfalcon/ChatKit
 * module for TV Live Chat overlay, Live Chat dialog, and Video Comments dialog.
 */
public final class TvMessagesAdapter extends RecyclerView.Adapter<TvMessagesAdapter.MessageVH> {

    public interface AvatarLoader {
        void loadAvatar(ImageView imageView, String url);
    }

    public interface OnLoadMoreListener {
        void onLoadMore(int page, int totalItemsCount);
    }

    public interface OnMessageClickListener {
        void onMessageClick(View view, ChatItemMessage message);
    }

    public interface OnMessageLongClickListener {
        void onMessageLongClick(View view, ChatItemMessage message);
    }

    public interface OnMessageFocusListener {
        void onMessageFocus(View view, ChatItemMessage message);
    }

    private final List<ChatItemMessage> mItems = new ArrayList<>();
    @Nullable private final AvatarLoader mAvatarLoader;
    private final boolean mFocusableItems;
    private final boolean mTransparentBubbles;
    private final int mAvatarSizeDp;

    private int mMaxItemsCount = Integer.MAX_VALUE;
    @Nullable private String mLoadingMessage;
    @Nullable private ChatItemMessage mFocusedMessage;
    @Nullable private RecyclerView mRecyclerView;
    @Nullable private OnLoadMoreListener mLoadMoreListener;
    @Nullable private OnMessageClickListener mClickListener;
    @Nullable private OnMessageLongClickListener mLongClickListener;
    @Nullable private OnMessageFocusListener mFocusListener;
    private int mLoadMorePage = 0;
    private int mLastLoadMoreTotal = -1;

    public TvMessagesAdapter(
            @Nullable AvatarLoader avatarLoader,
            boolean focusableItems,
            boolean transparentBubbles,
            int avatarSizeDp) {
        mAvatarLoader = avatarLoader;
        mFocusableItems = focusableItems;
        mTransparentBubbles = transparentBubbles;
        mAvatarSizeDp = avatarSizeDp;
    }

    public void attachTo(RecyclerView recyclerView, boolean reverseLayout) {
        mRecyclerView = recyclerView;
        LinearLayoutManager lm = new LinearLayoutManager(recyclerView.getContext(), RecyclerView.VERTICAL, reverseLayout);
        lm.setStackFromEnd(reverseLayout);
        recyclerView.setLayoutManager(lm);
        recyclerView.setItemAnimator(null);
        recyclerView.setAdapter(this);
    }

    public void setMaxItemsCount(int maxItems) {
        mMaxItemsCount = Math.max(1, maxItems);
    }

    public void setLoadingMessage(@Nullable String message) {
        mLoadingMessage = message;
        if (mItems.isEmpty()) {
            notifyDataSetChanged();
        }
    }

    public void setLoadMoreListener(@Nullable OnLoadMoreListener listener) {
        mLoadMoreListener = listener;
    }

    public void setOnMessageViewClickListener(@Nullable OnMessageClickListener listener) {
        mClickListener = listener;
    }

    public void setOnMessageViewLongClickListener(@Nullable OnMessageLongClickListener listener) {
        mLongClickListener = listener;
    }

    public void setOnMessageViewFocusListener(@Nullable OnMessageFocusListener listener) {
        mFocusListener = listener;
    }

    public void setFocusedMessage(@Nullable ChatItemMessage message) {
        mFocusedMessage = message;
    }

    public void addToStart(@Nullable ChatItemMessage message, boolean scrollToBottom) {
        if (!ChatItemMessage.checkMessage(message)) {
            return;
        }
        boolean wasEmpty = mItems.isEmpty();
        mItems.add(0, message);
        while (mItems.size() > mMaxItemsCount) {
            mItems.remove(mItems.size() - 1);
        }
        if (wasEmpty) {
            notifyDataSetChanged();
        } else {
            notifyItemInserted(0);
            if (mItems.size() == mMaxItemsCount) {
                notifyItemRemoved(mItems.size());
            }
        }
        if (scrollToBottom && mRecyclerView != null) {
            mRecyclerView.scrollToPosition(0);
        }
    }

    public void addToEnd(@Nullable List<ChatItemMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        for (ChatItemMessage msg : messages) {
            if (ChatItemMessage.checkMessage(msg)) {
                mItems.add(msg);
            }
        }
        notifyDataSetChanged();
    }

    public void appendComment(@Nullable ChatItemMessage message) {
        if (!ChatItemMessage.checkMessage(message)) {
            return;
        }
        boolean wasEmpty = mItems.isEmpty();
        mItems.add(message);
        if (wasEmpty) {
            notifyDataSetChanged();
        } else {
            notifyItemInserted(mItems.size() - 1);
        }
    }

    public void update(@Nullable ChatItemMessage message) {
        if (!ChatItemMessage.checkMessage(message)) {
            return;
        }
        for (int i = 0; i < mItems.size(); i++) {
            if (Helpers.equals(mItems.get(i).getId(), message.getId())) {
                mItems.set(i, message);
                notifyItemChanged(i);
                return;
            }
        }
    }

    public void clear() {
        mItems.clear();
        mLoadMorePage = 0;
        mLastLoadMoreTotal = -1;
        notifyDataSetChanged();
    }

    public int getMessagesCount() {
        return mItems.size();
    }

    public List<ChatItemMessage> getMessages() {
        return new ArrayList<>(mItems);
    }

    public int getMessagePosition(@Nullable ChatItemMessage message) {
        if (message == null) {
            return -1;
        }
        for (int i = 0; i < mItems.size(); i++) {
            if (Helpers.equals(mItems.get(i).getId(), message.getId())) {
                return i;
            }
        }
        return -1;
    }

    public void scrollToTop() {
        if (mRecyclerView != null && getItemCount() > 0) {
            mRecyclerView.scrollToPosition(0);
        }
    }

    public void scrollToPosition(int position) {
        if (mRecyclerView != null && position >= 0 && position < getItemCount()) {
            mRecyclerView.scrollToPosition(position);
        }
    }

    @Override
    public int getItemCount() {
        if (mItems.isEmpty()) {
            return TextUtils.isEmpty(mLoadingMessage) ? 0 : 1;
        }
        return mItems.size();
    }

    @NonNull
    @Override
    public MessageVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context ctx = parent.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int vMargin = (int) (3 * d);
        int hMargin = (int) (6 * d);
        lp.setMargins(hMargin, vMargin, hMargin, vMargin);
        row.setLayoutParams(lp);
        int padH = (int) (10 * d);
        int padV = (int) (6 * d);
        row.setPadding(padH, padV, padH, padV);

        if (mFocusableItems) {
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setClickable(true);
            row.setLongClickable(true);
        } else {
            row.setFocusable(false);
        }

        if (!mTransparentBubbles) {
            com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens tokens =
                    com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.instance(ctx).getTokens();
            GradientDrawable normalBg = new GradientDrawable();
            normalBg.setColor((tokens.surface2 & 0x00FFFFFF) | 0x66000000);
            normalBg.setCornerRadius(10f * d);
            normalBg.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

            android.graphics.drawable.Drawable focusedPill =
                    com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.createLeftAccentPillDrawable(ctx, false);

            StateListDrawable selector = new StateListDrawable();
            selector.addState(new int[] {android.R.attr.state_focused}, focusedPill);
            selector.addState(new int[] {android.R.attr.state_pressed}, focusedPill);
            selector.addState(new int[] {}, normalBg);
            row.setBackground(selector);
        }

        ImageView avatar = null;
        if (mAvatarLoader != null && mAvatarSizeDp > 0) {
            avatar = new ImageView(ctx);
            int px = (int) (mAvatarSizeDp * d);
            LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(px, px);
            avatarLp.setMarginEnd((int) (8 * d));
            avatar.setLayoutParams(avatarLp);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            row.addView(avatar);
        }

        TextView text = new TextView(ctx);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        text.setLayoutParams(textLp);
        text.setTextColor(Color.WHITE);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, mTransparentBubbles ? 13f : 14f);
        if (mTransparentBubbles) {
            text.setShadowLayer(2f, 1f, 1f, Color.BLACK);
        }
        row.addView(text);

        return new MessageVH(row, avatar, text);
    }

    @Override
    public void onBindViewHolder(@NonNull MessageVH holder, int position) {
        if (mItems.isEmpty()) {
            holder.text.setText(mLoadingMessage != null ? mLoadingMessage : "");
            if (holder.avatar != null) {
                holder.avatar.setVisibility(View.GONE);
            }
            holder.itemView.setOnClickListener(null);
            holder.itemView.setOnLongClickListener(null);
            holder.itemView.setOnFocusChangeListener(null);
            return;
        }

        final ChatItemMessage message = mItems.get(position);
        holder.text.setText(message.getText() != null ? message.getText() : "");

        if (holder.avatar != null) {
            String avatarUrl = message.getUser() != null ? message.getUser().getAvatar() : null;
            if (!TextUtils.isEmpty(avatarUrl) && mAvatarLoader != null) {
                holder.avatar.setVisibility(View.VISIBLE);
                mAvatarLoader.loadAvatar(holder.avatar, avatarUrl);
            } else {
                holder.avatar.setVisibility(View.GONE);
            }
        }

        if (mFocusableItems) {
            holder.itemView.setOnClickListener(v -> {
                if (mClickListener != null) {
                    mClickListener.onMessageClick(v, message);
                }
            });
            holder.itemView.setOnLongClickListener(v -> {
                if (mLongClickListener != null) {
                    mLongClickListener.onMessageLongClick(v, message);
                    return true;
                }
                return false;
            });
            holder.itemView.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus && mFocusListener != null) {
                    mFocusListener.onMessageFocus(v, message);
                }
            });
            if (mFocusedMessage != null && Helpers.equals(mFocusedMessage.getId(), message.getId())) {
                holder.itemView.requestFocus();
                mFocusedMessage = null;
            }
        }

        if (mLoadMoreListener != null && position >= mItems.size() - 3 && mItems.size() != mLastLoadMoreTotal) {
            mLastLoadMoreTotal = mItems.size();
            mLoadMoreListener.onLoadMore(++mLoadMorePage, mItems.size());
        }
    }

    static final class MessageVH extends RecyclerView.ViewHolder {
        @Nullable final ImageView avatar;
        final TextView text;

        MessageVH(@NonNull View itemView, @Nullable ImageView avatar, @NonNull TextView text) {
            super(itemView);
            this.avatar = avatar;
            this.text = text;
        }
    }
}
