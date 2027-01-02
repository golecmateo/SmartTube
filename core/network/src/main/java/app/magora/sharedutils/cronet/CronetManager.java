package app.magora.sharedutils.cronet;

import android.content.Context;

import androidx.annotation.Nullable;

import app.magora.sharedutils.mylogger.Log;

import org.chromium.net.CronetEngine;

public final class CronetManager {
    private static final String TAG = CronetManager.class.getSimpleName();
    @Nullable private static CronetEngine sEngine;

    private CronetManager() {}

    @Nullable
    public static CronetEngine getEngine(Context context) {
        if (sEngine == null) {
            try {
                // Uses GMS/system Cronet provider if present, returning null (OkHttp fallback)
                // without bundling the ~6-8 MB/ABI cronet-embedded native binary.
                CronetEngineWrapper wrapper = new CronetEngineWrapper(context, true);
                sEngine = wrapper.getCronetEngine();
            } catch (Throwable e) {
                Log.w(TAG, "Cronet unavailable, using OkHttp fallback: %s", e.getMessage());
            }
        }
        return sEngine;
    }
}
