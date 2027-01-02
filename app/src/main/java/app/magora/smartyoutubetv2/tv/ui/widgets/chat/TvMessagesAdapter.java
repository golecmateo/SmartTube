package app.magora.smartyoutubetv2.tv.ui.widgets.chat;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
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

import app.magora.mediaserviceinterfaces.data.CommentItem;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.util.UiStyleHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight AndroidX RecyclerView adapter for TV Live Chat overlay, Live Chat dialog,
 * and Video Comments dialog with 3-tier editorial comment cards and Reddit-style reply threading.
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

    private static final class ThreadedEntry {
        final ChatItemMessage message;
        final String cleanAuthor;
        final String replyTo;
        final String cleanBody;
        int depth;

        ThreadedEntry(ChatItemMessage message, String cleanAuthor, String replyTo, String cleanBody, int depth) {
            this.message = message;
            this.cleanAuthor = cleanAuthor;
            this.replyTo = replyTo;
            this.cleanBody = cleanBody;
            this.depth = depth;
        }
    }

    private final List<ChatItemMessage> mItems = new ArrayList<>();
    private final List<ThreadedEntry> mDisplay = new ArrayList<>();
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
        rebuildDisplayEntries();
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
        rebuildDisplayEntries();
        notifyDataSetChanged();
    }

    public void appendComment(@Nullable ChatItemMessage message) {
        if (!ChatItemMessage.checkMessage(message)) {
            return;
        }
        mItems.add(message);
        rebuildDisplayEntries();
        notifyDataSetChanged();
    }

    public void update(@Nullable ChatItemMessage message) {
        if (!ChatItemMessage.checkMessage(message)) {
            return;
        }
        for (int i = 0; i < mItems.size(); i++) {
            if (Helpers.equals(mItems.get(i).getId(), message.getId())) {
                mItems.set(i, message);
                rebuildDisplayEntries();
                notifyDataSetChanged();
                return;
            }
        }
    }

    public void clear() {
        mItems.clear();
        mDisplay.clear();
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
        for (int i = 0; i < mDisplay.size(); i++) {
            if (Helpers.equals(mDisplay.get(i).message.getId(), message.getId())) {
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

    private void rebuildDisplayEntries() {
        mDisplay.clear();
        int n = mItems.size();
        if (n == 0) {
            return;
        }

        // Fast path for live chat messages (non-CommentItem).
        if (mItems.get(0).getCommentItem() == null) {
            for (int i = 0; i < n; i++) {
                mDisplay.add(new ThreadedEntry(mItems.get(i), "", null, "", 0));
            }
            return;
        }

        // Parse clean author names, leading @replyTo handles, and clean bodies.
        List<ThreadedEntry> raw = new ArrayList<>(n);
        Map<String, Integer> firstAuthorIdx = new HashMap<>();
        boolean hasAnyReplyMentions = false;

        for (int i = 0; i < n; i++) {
            ChatItemMessage msg = mItems.get(i);
            CommentItem ci = msg.getCommentItem();
            String author = ci != null ? stripAt(ci.getAuthorName()) : "";
            String body = ci != null && ci.getMessage() != null ? ci.getMessage().trim() : "";

            String replyTo = null;
            String cleanBody = body;
            if (body.startsWith("@")) {
                int sp = findMentionEnd(body);
                if (sp > 1) {
                    replyTo = body.substring(1, sp);
                    cleanBody = body.substring(sp).trim();
                    if (cleanBody.isEmpty()) {
                        cleanBody = body;
                    }
                    hasAnyReplyMentions = true;
                }
            }

            raw.add(new ThreadedEntry(msg, author, replyTo, cleanBody, 0));
            String key = author.toLowerCase(Locale.ROOT);
            if (!key.isEmpty() && !firstAuthorIdx.containsKey(key)) {
                firstAuthorIdx.put(key, i);
            }
        }

        // Top-level comment list (no @reply mentions): keep natural YouTube order at depth 0.
        if (!hasAnyReplyMentions || n <= 1) {
            mDisplay.addAll(raw);
            return;
        }

        // Reddit-style threaded reply grouping using primitive linked adjacency arrays
        // (zero ArrayList<Integer> allocations, zero Integer boxing, O(V + E) iterative DFS).
        int[] firstChild = new int[n];
        int[] lastChild = new int[n];
        int[] nextSibling = new int[n];
        java.util.Arrays.fill(firstChild, -1);
        java.util.Arrays.fill(lastChild, -1);
        java.util.Arrays.fill(nextSibling, -1);
        boolean[] attached = new boolean[n];
        Map<String, Integer> latestByAuthor = new HashMap<>(n);

        for (int i = 0; i < n; i++) {
            ThreadedEntry entry = raw.get(i);
            if (entry.replyTo != null && i > 0) {
                String targetKey = entry.replyTo.toLowerCase(Locale.ROOT);
                Integer parentObj = latestByAuthor.get(targetKey);
                if (parentObj == null) {
                    parentObj = firstAuthorIdx.get(targetKey);
                }
                if (parentObj != null && parentObj < i) {
                    int p = parentObj;
                    if (firstChild[p] == -1) {
                        firstChild[p] = i;
                        lastChild[p] = i;
                    } else {
                        nextSibling[lastChild[p]] = i;
                        lastChild[p] = i;
                    }
                    attached[i] = true;
                } else {
                    entry.depth = 1;
                }
            }
            String key = entry.cleanAuthor.toLowerCase(Locale.ROOT);
            if (!key.isEmpty()) {
                latestByAuthor.put(key, i);
            }
        }

        // Iterative DFS using primitive stacks (preserves exact chronological child order).
        int[] stackNode = new int[n];
        int[] stackDepth = new int[n];
        int[] childBuf = new int[n];
        for (int root = 0; root < n; root++) {
            if (attached[root]) {
                continue;
            }
            int sp = 0;
            stackNode[sp] = root;
            stackDepth[sp] = raw.get(root).depth;
            sp++;
            while (sp > 0) {
                sp--;
                int cur = stackNode[sp];
                int d = stackDepth[sp];
                ThreadedEntry entry = raw.get(cur);
                entry.depth = Math.min(2, d);
                mDisplay.add(entry);

                int cCount = 0;
                for (int c = firstChild[cur]; c != -1; c = nextSibling[c]) {
                    childBuf[cCount++] = c;
                }
                for (int k = cCount - 1; k >= 0; k--) {
                    stackNode[sp] = childBuf[k];
                    stackDepth[sp] = d + 1;
                    sp++;
                }
            }
        }
    }

    private static String stripAt(@Nullable String author) {
        if (author == null) {
            return "";
        }
        String trimmed = author.trim();
        while (trimmed.startsWith("@") && trimmed.length() > 1) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
    }

    private static int findMentionEnd(String text) {
        int len = text.length();
        int i = 1;
        while (i < len) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ':' || c == ',') {
                break;
            }
            i++;
        }
        return i;
    }

    @Override
    public int getItemCount() {
        if (mDisplay.isEmpty()) {
            return TextUtils.isEmpty(mLoadingMessage) ? 0 : 1;
        }
        return mDisplay.size();
    }

    @NonNull
    @Override
    public MessageVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context ctx = parent.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(Gravity.TOP);
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int vMargin = Math.round(3f * d);
        int hMargin = Math.round(6f * d);
        lp.setMargins(hMargin, vMargin, hMargin, vMargin);
        outer.setLayoutParams(lp);

        // Reddit-style vertical thread guide bar (visible only for indented replies).
        View threadLine = new View(ctx);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                Math.max(2, Math.round(2f * d)), ViewGroup.LayoutParams.MATCH_PARENT);
        lineLp.setMarginEnd(Math.round(8f * d));
        lineLp.topMargin = Math.round(4f * d);
        lineLp.bottomMargin = Math.round(4f * d);
        threadLine.setLayoutParams(lineLp);
        threadLine.setBackgroundColor(0x33FFFFFF);
        threadLine.setVisibility(View.GONE);
        outer.addView(threadLine);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        card.setLayoutParams(cardLp);
        int padH = Math.round(11f * d);
        int padV = Math.round(8f * d);
        card.setPadding(padH, padV, padH, padV);

        if (mFocusableItems) {
            card.setFocusable(true);
            card.setFocusableInTouchMode(true);
            card.setClickable(true);
            card.setLongClickable(true);
        } else {
            card.setFocusable(false);
        }

        if (!mTransparentBubbles) {
            GradientDrawable normalBg = new GradientDrawable();
            normalBg.setColor((tokens.surface2 & 0x00FFFFFF) | 0x66000000);
            normalBg.setCornerRadius(10f * d);
            normalBg.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

            android.graphics.drawable.Drawable focusedPill = UiStyleHelper.createLeftAccentPillDrawable(ctx, false);

            StateListDrawable selector = new StateListDrawable();
            selector.addState(new int[] {android.R.attr.state_focused}, focusedPill);
            selector.addState(new int[] {android.R.attr.state_pressed}, focusedPill);
            selector.addState(new int[] {}, normalBg);
            card.setBackground(selector);
        }

        ImageView avatar = null;
        if (mAvatarLoader != null && mAvatarSizeDp > 0) {
            avatar = new ImageView(ctx);
            int px = Math.round(mAvatarSizeDp * d);
            LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(px, px);
            avatarLp.setMarginEnd(Math.round(9f * d));
            avatarLp.topMargin = Math.round(2f * d);
            avatar.setLayoutParams(avatarLp);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(avatar);
        }

        LinearLayout contentCol = new LinearLayout(ctx);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        contentCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Tier 1: Header row (Author + optional reply-to tag + small quiet timestamp)
        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setVisibility(View.GONE);

        TextView authorTv = new TextView(ctx);
        authorTv.setTextColor(tokens.inkPrimary);
        authorTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        authorTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        authorTv.setSingleLine(true);
        authorTv.setEllipsize(TextUtils.TruncateAt.END);
        headerRow.addView(authorTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView replyToTv = new TextView(ctx);
        replyToTv.setTextColor(tokens.linkColor);
        replyToTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        replyToTv.setSingleLine(true);
        replyToTv.setEllipsize(TextUtils.TruncateAt.END);
        replyToTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rtLp.setMarginStart(Math.round(6f * d));
        headerRow.addView(replyToTv, rtLp);

        TextView timeTv = new TextView(ctx);
        timeTv.setTextColor(0xFF7E8594);
        timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        timeTv.setSingleLine(true);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeLp.setMarginStart(Math.round(8f * d));
        headerRow.addView(timeTv, timeLp);

        contentCol.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tier 2: Comment Body (or plain Live Chat message)
        TextView bodyTv = new TextView(ctx);
        bodyTv.setTextColor(mTransparentBubbles ? Color.WHITE : 0xFFE6EAF2);
        bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, mTransparentBubbles ? 13f : 13.8f);
        bodyTv.setLineSpacing(0f, 1.18f);
        if (mTransparentBubbles) {
            bodyTv.setShadowLayer(2f, 1f, 1f, Color.BLACK);
        }
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Math.round(3f * d);
        contentCol.addView(bodyTv, bodyLp);

        // Tier 3: Footer row (Monochrome like icon + count on right, monochrome reply icon + count on right)
        LinearLayout footerRow = new LinearLayout(ctx);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setGravity(Gravity.CENTER_VERTICAL);
        footerRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = Math.round(6f * d);

        int iconPx = Math.round(13f * d);

        ImageView likeIcon = new ImageView(ctx);
        likeIcon.setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.icon_thumb_up_mono));
        likeIcon.setColorFilter(0xFF9CA3B2);
        LinearLayout.LayoutParams liLp = new LinearLayout.LayoutParams(iconPx, iconPx);
        liLp.setMarginEnd(Math.round(5f * d));
        footerRow.addView(likeIcon, liLp);

        TextView likeCountTv = new TextView(ctx);
        likeCountTv.setTextColor(0xFF9CA3B2);
        likeCountTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        likeCountTv.setSingleLine(true);
        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lcLp.setMarginEnd(Math.round(16f * d));
        footerRow.addView(likeCountTv, lcLp);

        ImageView replyIcon = new ImageView(ctx);
        replyIcon.setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.icon_comment_mono));
        replyIcon.setColorFilter(tokens.linkColor);
        LinearLayout.LayoutParams riLp = new LinearLayout.LayoutParams(iconPx, iconPx);
        riLp.setMarginEnd(Math.round(5f * d));
        footerRow.addView(replyIcon, riLp);

        TextView replyCountTv = new TextView(ctx);
        replyCountTv.setTextColor(tokens.linkColor);
        replyCountTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        replyCountTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        replyCountTv.setSingleLine(true);
        footerRow.addView(replyCountTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        contentCol.addView(footerRow, footerLp);
        card.addView(contentCol);
        outer.addView(card);

        return new MessageVH(outer, threadLine, card, avatar, headerRow, authorTv, replyToTv, timeTv,
                bodyTv, footerRow, likeIcon, likeCountTv, replyIcon, replyCountTv);
    }

    @Override
    public void onBindViewHolder(@NonNull MessageVH holder, int position) {
        Context ctx = holder.itemView.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;

        if (mDisplay.isEmpty()) {
            holder.threadLine.setVisibility(View.GONE);
            holder.headerRow.setVisibility(View.GONE);
            holder.footerRow.setVisibility(View.GONE);
            holder.bodyTv.setText(mLoadingMessage != null ? mLoadingMessage : "");
            if (holder.avatar != null) {
                holder.avatar.setVisibility(View.GONE);
            }
            holder.card.setOnClickListener(null);
            holder.card.setOnLongClickListener(null);
            holder.card.setOnFocusChangeListener(null);
            return;
        }

        final ThreadedEntry entry = mDisplay.get(position);
        final ChatItemMessage message = entry.message;
        final CommentItem ci = message.getCommentItem();
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        // Thread indentation & left guide line
        RecyclerView.LayoutParams outerLp = (RecyclerView.LayoutParams) holder.itemView.getLayoutParams();
        int baseH = Math.round(6f * d);
        int indentPx = entry.depth > 0 ? Math.round((entry.depth * 14f) * d) : 0;
        outerLp.setMargins(baseH + indentPx, Math.round(3f * d), baseH, Math.round(3f * d));
        holder.itemView.setLayoutParams(outerLp);
        holder.threadLine.setVisibility(entry.depth > 0 ? View.VISIBLE : View.GONE);
        holder.threadLine.setBackgroundColor(entry.depth > 1 ? ((tokens.accent & 0x00FFFFFF) | 0x88000000) : 0x38FFFFFF);

        if (ci != null) {
            holder.headerRow.setVisibility(View.VISIBLE);
            holder.authorTv.setText(entry.cleanAuthor);

            if (!TextUtils.isEmpty(entry.replyTo)) {
                holder.replyToTv.setText("\u21B3 " + entry.replyTo);
                holder.replyToTv.setVisibility(View.VISIBLE);
            } else {
                holder.replyToTv.setVisibility(View.GONE);
            }

            if (!TextUtils.isEmpty(ci.getPublishedDate())) {
                holder.timeTv.setText(ci.getPublishedDate());
                holder.timeTv.setVisibility(View.VISIBLE);
            } else {
                holder.timeTv.setVisibility(View.GONE);
            }

            holder.bodyTv.setText(entry.cleanBody);

            boolean hasLikes = !TextUtils.isEmpty(ci.getLikeCount());
            boolean hasReplies = !TextUtils.isEmpty(ci.getReplyCount());
            if (hasLikes || hasReplies) {
                holder.footerRow.setVisibility(View.VISIBLE);
                int likeTint = ci.isLiked() ? tokens.accent : 0xFF9CA3B2;
                holder.likeIcon.setVisibility(hasLikes ? View.VISIBLE : View.GONE);
                holder.likeCountTv.setVisibility(hasLikes ? View.VISIBLE : View.GONE);
                if (hasLikes) {
                    holder.likeIcon.setColorFilter(likeTint);
                    holder.likeCountTv.setTextColor(likeTint);
                    holder.likeCountTv.setText(ci.getLikeCount());
                }

                holder.replyIcon.setVisibility(hasReplies ? View.VISIBLE : View.GONE);
                holder.replyCountTv.setVisibility(hasReplies ? View.VISIBLE : View.GONE);
                if (hasReplies) {
                    holder.replyCountTv.setText(ci.getReplyCount());
                }
            } else {
                holder.footerRow.setVisibility(View.GONE);
            }
        } else {
            // Live chat plain message
            holder.headerRow.setVisibility(View.GONE);
            holder.footerRow.setVisibility(View.GONE);
            holder.bodyTv.setText(message.getText() != null ? message.getText() : "");
        }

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
            holder.card.setOnClickListener(v -> {
                if (mClickListener != null) {
                    mClickListener.onMessageClick(v, message);
                }
            });
            holder.card.setOnLongClickListener(v -> {
                if (mLongClickListener != null) {
                    mLongClickListener.onMessageLongClick(v, message);
                    return true;
                }
                return false;
            });
            holder.card.setOnFocusChangeListener((v, hasFocus) -> {
                if (entry.depth > 0) {
                    holder.threadLine.setBackgroundColor(hasFocus ? tokens.accent : 0x38FFFFFF);
                }
                if (hasFocus && mFocusListener != null) {
                    mFocusListener.onMessageFocus(v, message);
                }
            });
            if (mFocusedMessage != null && Helpers.equals(mFocusedMessage.getId(), message.getId())) {
                holder.card.requestFocus();
                mFocusedMessage = null;
            }
        }

        if (mLoadMoreListener != null && position >= mDisplay.size() - 3 && mItems.size() != mLastLoadMoreTotal) {
            mLastLoadMoreTotal = mItems.size();
            mLoadMoreListener.onLoadMore(++mLoadMorePage, mItems.size());
        }
    }

    static final class MessageVH extends RecyclerView.ViewHolder {
        final View threadLine;
        final LinearLayout card;
        @Nullable final ImageView avatar;
        final LinearLayout headerRow;
        final TextView authorTv;
        final TextView replyToTv;
        final TextView timeTv;
        final TextView bodyTv;
        final LinearLayout footerRow;
        final ImageView likeIcon;
        final TextView likeCountTv;
        final ImageView replyIcon;
        final TextView replyCountTv;

        MessageVH(
                @NonNull View itemView,
                @NonNull View threadLine,
                @NonNull LinearLayout card,
                @Nullable ImageView avatar,
                @NonNull LinearLayout headerRow,
                @NonNull TextView authorTv,
                @NonNull TextView replyToTv,
                @NonNull TextView timeTv,
                @NonNull TextView bodyTv,
                @NonNull LinearLayout footerRow,
                @NonNull ImageView likeIcon,
                @NonNull TextView likeCountTv,
                @NonNull ImageView replyIcon,
                @NonNull TextView replyCountTv) {
            super(itemView);
            this.threadLine = threadLine;
            this.card = card;
            this.avatar = avatar;
            this.headerRow = headerRow;
            this.authorTv = authorTv;
            this.replyToTv = replyToTv;
            this.timeTv = timeTv;
            this.bodyTv = bodyTv;
            this.footerRow = footerRow;
            this.likeIcon = likeIcon;
            this.likeCountTv = likeCountTv;
            this.replyIcon = replyIcon;
            this.replyCountTv = replyCountTv;
        }
    }
}
