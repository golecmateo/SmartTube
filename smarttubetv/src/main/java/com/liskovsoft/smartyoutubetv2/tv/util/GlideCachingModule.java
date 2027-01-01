package com.liskovsoft.smartyoutubetv2.tv.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build.VERSION;

import androidx.annotation.NonNull;

import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.bitmap_recycle.LruArrayPool;
import com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;
import com.bumptech.glide.module.AppGlideModule;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.sharedutils.helpers.DeviceHelpers;

/**
 * https://bumptech.github.io/glide/doc/configuration.html#disk-cache<br/>
 * https://stackoverflow.com/questions/46108915/how-to-increase-the-cache-size-in-glide-android
 */
@GlideModule
public class GlideCachingModule extends AppGlideModule {
    private static final long CACHE_SIZE = 10 * 1024 * 1024; // 10 MB
    private static final long LOW_RAM_THRESHOLD_BYTES = 1_536L * 1024 * 1024; // 1.5 GB
    private static final long LOW_RAM_MEMORY_CACHE_BYTES = 2L * 1024 * 1024; // 2 MB
    private static final long LOW_RAM_BITMAP_POOL_BYTES = 3L * 1024 * 1024; // 3 MB
    private static final int LOW_RAM_ARRAY_POOL_BYTES = 1024 * 1024; // 1 MB

    @Override
    public boolean isManifestParsingEnabled() {
        // Avoid reflective AndroidManifest <meta-data> scan on cold start.
        return false;
    }

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        // Limit disk cache size
        builder.setDiskCache(new InternalCacheDiskCacheFactory(context, CACHE_SIZE));

        if (isLowRamDevice(context)) {
            // Opaque video thumbnails don't need an alpha channel: RGB_565 cuts bitmap RAM in half (2 B/px vs 4 B/px).
            builder.setDefaultRequestOptions(new RequestOptions()
                    .format(DecodeFormat.PREFER_RGB_565)
                    .disallowHardwareConfig());
            builder.setMemoryCache(new LruResourceCache(LOW_RAM_MEMORY_CACHE_BYTES));
            builder.setBitmapPool(new LruBitmapPool(LOW_RAM_BITMAP_POOL_BYTES));
            builder.setArrayPool(new LruArrayPool(LOW_RAM_ARRAY_POOL_BYTES));
        }
    }

    private static boolean isLowRamDevice(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null && VERSION.SDK_INT >= 19 && am.isLowRamDevice()) {
            return true;
        }
        long deviceRam = DeviceHelpers.getDeviceRam(context);
        return deviceRam > 0 && deviceRam <= LOW_RAM_THRESHOLD_BYTES;
    }
}
