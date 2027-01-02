package app.magora.youtubeapi.app.potokennp2.remote

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import app.magora.sharedutils.mylogger.Log
import app.magora.youtubeapi.app.potokennp2.core.BadWebViewException
import app.magora.youtubeapi.app.potokennp2.core.PoTokenException
import app.magora.youtubeapi.common.helpers.AppClient
import java.io.BufferedReader
import java.io.FileReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Binder IPC client for [PoTokenProcessService] (`:potoken`).
 * Keeps Android WebView / Chromium completely out of the main SmartTube process.
 */
internal object PoTokenProcessClient {
    private const val TAG = "PoTokenProcessClient"
    private const val TIMEOUT_SEC = 45L

    @Volatile
    private var serviceAvailable: Boolean? = null

    data class TvMintResult(val poToken: String, val expirationMs: Long)
    data class WebMintResult(val streamingPot: String, val playerPot: String, val expirationMs: Long)

    fun isAvailable(context: Context?): Boolean {
        if (context == null) return false
        val proc = getCurrentProcessName()
        if (proc != null && proc.endsWith(":potoken")) return false

        serviceAvailable?.let { return it }
        val resolved = try {
            val intent = Intent(context, PoTokenProcessService::class.java)
            context.packageManager?.resolveService(intent, 0) != null
        } catch (t: Throwable) {
            false
        }
        serviceAvailable = resolved
        return resolved
    }

    fun mintTvPoToken(
        context: Context,
        requestKey: String,
        presetChallenge: String?,
        attClient: AppClient?,
        livingRoomId: String
    ): TvMintResult {
        val req = Bundle().apply {
            putString(PoTokenProcessService.KEY_REQUEST_KEY, requestKey)
            if (presetChallenge != null) {
                putString(PoTokenProcessService.KEY_PRESET_CHALLENGE, presetChallenge)
            }
            if (attClient != null) {
                putString(PoTokenProcessService.KEY_ATT_CLIENT, attClient.name)
            }
            putString(PoTokenProcessService.KEY_LIVING_ROOM_ID, livingRoomId)
        }

        val resp = callRemote(context, PoTokenProcessService.MSG_MINT_TV, req)
        checkError(resp)

        val poToken = resp.getString(PoTokenProcessService.KEY_PO_TOKEN)
            ?: throw PoTokenException("Empty TV poToken from :potoken service")
        val expirationMs = resp.getLong(PoTokenProcessService.KEY_EXPIRATION_MS, -1L)
        return TvMintResult(poToken, expirationMs)
    }

    fun mintWebPoToken(
        context: Context,
        visitorData: String,
        videoId: String
    ): WebMintResult {
        val req = Bundle().apply {
            putString(PoTokenProcessService.KEY_VISITOR_DATA, visitorData)
            putString(PoTokenProcessService.KEY_VIDEO_ID, videoId)
        }

        val resp = callRemote(context, PoTokenProcessService.MSG_MINT_WEB, req)
        checkError(resp)

        val streamingPot = resp.getString(PoTokenProcessService.KEY_STREAMING_POT)
            ?: throw PoTokenException("Empty streaming poToken from :potoken service")
        val playerPot = resp.getString(PoTokenProcessService.KEY_PLAYER_POT) ?: ""
        val expirationMs = resp.getLong(PoTokenProcessService.KEY_EXPIRATION_MS, -1L)
        return WebMintResult(streamingPot, playerPot, expirationMs)
    }

    private fun checkError(resp: Bundle) {
        val errType = resp.getString(PoTokenProcessService.KEY_ERROR_TYPE) ?: return
        val errMsg = resp.getString(PoTokenProcessService.KEY_ERROR_MSG) ?: "Unknown remote PoToken error"
        when (errType) {
            PoTokenProcessService.ERR_BAD_WEBVIEW -> throw BadWebViewException(errMsg)
            PoTokenProcessService.ERR_POTOKEN -> throw PoTokenException(errMsg)
            else -> throw PoTokenException(errMsg)
        }
    }

    private fun callRemote(context: Context, what: Int, requestData: Bundle): Bundle {
        val appContext = context.applicationContext
        val replyThread = HandlerThread("PoTokenIpcReply").apply { start() }
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<Bundle?>()
        val errorRef = AtomicReference<Throwable?>()

        val replyMessenger = Messenger(object : Handler(replyThread.looper) {
            override fun handleMessage(msg: Message) {
                resultRef.set(Bundle(msg.data))
                latch.countDown()
            }
        })

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                try {
                    val remote = Messenger(service)
                    val msg = Message.obtain(null, what)
                    msg.data = requestData
                    msg.replyTo = replyMessenger
                    remote.send(msg)
                } catch (t: Throwable) {
                    errorRef.set(t)
                    latch.countDown()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (resultRef.get() == null) {
                    errorRef.compareAndSet(null, PoTokenException(":potoken process disconnected"))
                    latch.countDown()
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                if (resultRef.get() == null) {
                    errorRef.compareAndSet(null, PoTokenException(":potoken binding died"))
                    latch.countDown()
                }
            }
        }

        var bound = false
        try {
            val intent = Intent(appContext, PoTokenProcessService::class.java)
            bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            if (!bound) {
                throw PoTokenException("Failed to bind :potoken service")
            }

            if (!latch.await(TIMEOUT_SEC, TimeUnit.SECONDS)) {
                throw PoTokenException("Timed out waiting for :potoken service")
            }

            errorRef.get()?.let { throw it }
            return resultRef.get() ?: throw PoTokenException("No reply from :potoken service")
        } finally {
            if (bound) {
                try {
                    appContext.unbindService(conn)
                } catch (e: Exception) {
                    Log.w(TAG, "unbindService failed: %s", e.message)
                }
            }
            replyThread.quitSafely()
        }
    }

    private fun getCurrentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                return Application.getProcessName()
            } catch (_: Throwable) {
            }
        }
        return try {
            BufferedReader(FileReader("/proc/self/cmdline")).use { it.readLine()?.trim() }
        } catch (_: Throwable) {
            null
        }
    }
}
