package app.magora.smartyoutubetv2.tv.ui.widgets.flatcard;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.annotation.Nullable;

import java.io.InputStream;

/**
 * Fixed 24-slot {@code inBitmap} recycling ring tailored to Browse {@code 320x180} {@code RGB_565}
 * card thumbnails ({@code 115.2 KB} each = {@code 2.76 MB} hard ceiling).
 *
 * <p>Eliminates per-card native/heap bitmap churn during infinite TV scrolling by decoding incoming
 * 16:9 thumbnails directly into pre-sized recycled backing buffers. Cleared cleanly on
 * {@code onStop()} / memory trim.
 */
public final class ThumbBitmapRing {
    public static final int THUMB_WIDTH = 320;
    public static final int THUMB_HEIGHT = 180;
    public static final int MAX_SLOTS = 24;

    private static final Object LOCK = new Object();
    private static final Bitmap[] POOL = new Bitmap[MAX_SLOTS];
    private static int sCount;

    private ThumbBitmapRing() {}

    @Nullable
    public static Bitmap acquireReusable() {
        synchronized (LOCK) {
            while (sCount > 0) {
                Bitmap b = POOL[--sCount];
                POOL[sCount] = null;
                if (b != null && !b.isRecycled() && b.isMutable()) {
                    return b;
                }
            }
        }
        return null;
    }

    public static void recycle(@Nullable Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled() || !bitmap.isMutable()
                || bitmap.getConfig() != Bitmap.Config.RGB_565
                || bitmap.getWidth() != THUMB_WIDTH
                || bitmap.getHeight() != THUMB_HEIGHT) {
            return;
        }
        synchronized (LOCK) {
            if (sCount < MAX_SLOTS) {
                POOL[sCount++] = bitmap;
            }
        }
    }

    /**
     * Decodes a 16:9 thumbnail stream directly into a recycled {@code 320x180} {@code RGB_565}
     * {@code inBitmap} slot whenever available, falling back seamlessly on size mismatch.
     */
    @Nullable
    public static Bitmap decodeIntoSlot(@Nullable InputStream stream) {
        if (stream == null) {
            return null;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        opts.inMutable = true;
        Bitmap reusable = acquireReusable();
        if (reusable != null) {
            opts.inBitmap = reusable;
        }
        try {
            return BitmapFactory.decodeStream(stream, null, opts);
        } catch (IllegalArgumentException mismatch) {
            if (reusable != null) {
                recycle(reusable);
            }
            opts.inBitmap = null;
            return null;
        }
    }

    public static int pooledCount() {
        synchronized (LOCK) {
            return sCount;
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            for (int i = 0; i < sCount; i++) {
                if (POOL[i] != null && !POOL[i].isRecycled()) {
                    POOL[i].recycle();
                }
                POOL[i] = null;
            }
            sCount = 0;
        }
    }
}
