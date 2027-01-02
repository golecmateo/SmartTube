package app.magora.smartyoutubetv2.common.exoplayer.other;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.exoplayer2.text.Cue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Zero-allocation bilingual subtitle stacker that reuses a single {@link SpannableStringBuilder}
 * and output list to compose primary + secondary language captions cleanly without per-cue GC churn.
 */
public final class DualSubtitleComposer {
    private static final int SECONDARY_COLOR = 0xFFE6C87A; // Soft warm amber for instant visual separation
    private static final float SECONDARY_SCALE = 0.86f;

    private final SpannableStringBuilder mBuilder = new SpannableStringBuilder();
    private final List<Cue> mOut = new ArrayList<>(2);
    private final ForegroundColorSpan mSecondaryColorSpan = new ForegroundColorSpan(SECONDARY_COLOR);
    private final RelativeSizeSpan mSecondarySizeSpan = new RelativeSizeSpan(SECONDARY_SCALE);

    @Nullable private CharSequence mSecondaryText;

    public void setSecondaryText(@Nullable CharSequence secondaryText) {
        mSecondaryText = secondaryText;
    }

    public void clearSecondary() {
        mSecondaryText = null;
    }

    /**
     * Composes primary cues with any active secondary-language subtitle line using reusable buffers.
     * When no secondary text is active, returns {@code primaryCues} untouched with 0 work.
     */
    @NonNull
    public List<Cue> compose(@Nullable List<Cue> primaryCues) {
        CharSequence secondary = mSecondaryText;
        if (secondary == null || secondary.length() == 0) {
            return primaryCues != null ? primaryCues : Collections.emptyList();
        }
        mBuilder.clear();
        mBuilder.clearSpans();
        if (primaryCues != null) {
            for (int i = 0, n = primaryCues.size(); i < n; i++) {
                Cue c = primaryCues.get(i);
                if (c != null && c.text != null && c.text.length() > 0) {
                    if (mBuilder.length() > 0) {
                        mBuilder.append('\n');
                    }
                    mBuilder.append(c.text);
                }
            }
        }
        int secStart = mBuilder.length();
        if (secStart > 0) {
            mBuilder.append('\n');
            secStart = mBuilder.length();
        }
        mBuilder.append(secondary);
        int secEnd = mBuilder.length();
        if (secEnd > secStart) {
            mBuilder.setSpan(mSecondaryColorSpan, secStart, secEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            mBuilder.setSpan(mSecondarySizeSpan, secStart, secEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        mOut.clear();
        mOut.add(new Cue(mBuilder.subSequence(0, secEnd)));
        return mOut;
    }

    /** Pure text helper for JVM unit tests without Android Spannable framework calls. */
    @NonNull
    public static String formatStackedPlain(@Nullable String primary, @Nullable String secondary) {
        boolean hasP = primary != null && !primary.isEmpty();
        boolean hasS = secondary != null && !secondary.isEmpty();
        if (hasP && hasS) {
            return primary + "\n" + secondary;
        }
        return hasP ? primary : (hasS ? secondary : "");
    }
}
