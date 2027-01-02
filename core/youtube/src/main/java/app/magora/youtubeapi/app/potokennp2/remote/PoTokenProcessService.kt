package app.magora.youtubeapi.app.potokennp2.remote

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import app.magora.sharedutils.mylogger.Log
import app.magora.sharedutils.prefs.GlobalPreferences
import app.magora.youtubeapi.app.potokennp2.TvPoTokenProvider
import app.magora.youtubeapi.app.potokennp2.core.BadWebViewException
import app.magora.youtubeapi.app.potokennp2.core.PoTokenException
import app.magora.youtubeapi.app.potokennp2.core.PoTokenGenerator
import app.magora.youtubeapi.app.potokennp2.generators.PoTokenWebView4
import app.magora.youtubeapi.app.potokennp2.generators.TvPoTokenWebView4
import app.magora.youtubeapi.app.potokennp2.misc.runOnMainThreadSync
import app.magora.youtubeapi.common.helpers.AppClient
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ephemeral isolated process (`:potoken`) that runs WebView BotGuard PoToken minting
 * and terminates immediately after replying so Chromium (`libwebviewchromium.so` +
 * `webview:sandboxed_process*`) never contaminates the main SmartTube process.
 */
class PoTokenProcessService : Service() {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "PoTokenWorker") }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeRequests = AtomicInteger(0)
    private val killRunnable = Runnable {
        if (activeRequests.get() == 0) {
            Log.d(TAG, "Terminating ephemeral :potoken process to reclaim WebView RAM")
            stopSelf()
            Process.killProcess(Process.myPid())
        }
    }

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            val data = msg.data
            when (msg.what) {
                MSG_MINT_TV -> {
                    activeRequests.incrementAndGet()
                    mainHandler.removeCallbacks(killRunnable)
                    worker.execute {
                        try {
                            handleMintTv(data, replyTo)
                        } finally {
                            finishRequest()
                        }
                    }
                }
                MSG_MINT_WEB -> {
                    activeRequests.incrementAndGet()
                    mainHandler.removeCallbacks(killRunnable)
                    worker.execute {
                        try {
                            handleMintWeb(data, replyTo)
                        } finally {
                            finishRequest()
                        }
                    }
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val messenger = Messenger(incomingHandler)

    override fun onCreate() {
        super.onCreate()
        GlobalPreferences.instance(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun finishRequest() {
        if (activeRequests.decrementAndGet() <= 0) {
            activeRequests.set(0)
            // Brief grace period so Binder reply flushes cleanly before killing :potoken + its sandboxed renderer.
            mainHandler.postDelayed(killRunnable, SELF_KILL_DELAY_MS)
        }
    }

    private fun handleMintTv(data: Bundle?, replyTo: Messenger?) {
        val replyBundle = Bundle()
        try {
            val requestKey = data?.getString(KEY_REQUEST_KEY)
                ?: throw PoTokenException("Missing requestKey")
            val presetChallenge = data.getString(KEY_PRESET_CHALLENGE)
            val attClientName = data.getString(KEY_ATT_CLIENT)
            val livingRoomId = data.getString(KEY_LIVING_ROOM_ID)
                ?: throw PoTokenException("Missing livingRoomId")
            val attClient = attClientName?.let { name ->
                AppClient.values().firstOrNull { it.name == name }
            }

            val newGenerator: () -> PoTokenGenerator = {
                TvPoTokenWebView4.newPoTokenGenerator(
                    applicationContext,
                    { requestKey },
                    presetChallenge,
                    attClient
                )
            }

            val (madeGenerator, sessionPot) = TvPoTokenProvider.mintTrusted(
                {
                    val minter = newGenerator()
                    val pot = try {
                        minter.generatePoToken(livingRoomId)
                    } catch (e: Exception) {
                        runOnMainThreadSync(3) { minter.close() }
                        throw e
                    }
                    Pair(minter, pot)
                },
                { it.second },
                { runOnMainThreadSync(3) { it.first.close() } }
            )

            val expirationMs = madeGenerator.expirationMs
            runOnMainThreadSync(3) { madeGenerator.close() }

            replyBundle.putString(KEY_PO_TOKEN, sessionPot)
            replyBundle.putLong(KEY_EXPIRATION_MS, expirationMs)
        } catch (t: Throwable) {
            Log.e(TAG, "Remote TV PoToken mint failed: %s", t.message)
            writeError(replyBundle, t)
        }
        sendReply(replyTo, MSG_MINT_TV, replyBundle)
    }

    private fun handleMintWeb(data: Bundle?, replyTo: Messenger?) {
        val replyBundle = Bundle()
        try {
            val visitorData = data?.getString(KEY_VISITOR_DATA)
                ?: throw PoTokenException("Missing visitorData")
            val videoId = data.getString(KEY_VIDEO_ID) ?: ""

            val generator = PoTokenWebView4.newPoTokenGenerator(applicationContext)
            try {
                val streamingPot = generator.generatePoToken(visitorData)
                val playerPot = if (videoId.isEmpty()) "" else generator.generatePoToken(videoId)
                val expirationMs = generator.expirationMs

                replyBundle.putString(KEY_STREAMING_POT, streamingPot)
                replyBundle.putString(KEY_PLAYER_POT, playerPot)
                replyBundle.putLong(KEY_EXPIRATION_MS, expirationMs)
            } finally {
                runOnMainThreadSync(3) { generator.close() }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Remote Web PoToken mint failed: %s", t.message)
            writeError(replyBundle, t)
        }
        sendReply(replyTo, MSG_MINT_WEB, replyBundle)
    }

    private fun writeError(bundle: Bundle, t: Throwable) {
        val type = when (t) {
            is BadWebViewException -> ERR_BAD_WEBVIEW
            is PoTokenException -> ERR_POTOKEN
            else -> ERR_GENERIC
        }
        bundle.putString(KEY_ERROR_TYPE, type)
        bundle.putString(KEY_ERROR_MSG, t.message ?: t.javaClass.simpleName)
    }

    private fun sendReply(replyTo: Messenger?, what: Int, data: Bundle) {
        if (replyTo == null) return
        try {
            val msg = Message.obtain(null, what)
            msg.data = data
            replyTo.send(msg)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send PoToken IPC reply: %s", e.message)
        }
    }

    companion object {
        private const val TAG = "PoTokenProcessService"
        private const val SELF_KILL_DELAY_MS = 400L

        const val MSG_MINT_TV = 1
        const val MSG_MINT_WEB = 2

        const val KEY_REQUEST_KEY = "requestKey"
        const val KEY_PRESET_CHALLENGE = "presetChallenge"
        const val KEY_ATT_CLIENT = "attClient"
        const val KEY_LIVING_ROOM_ID = "livingRoomId"
        const val KEY_VISITOR_DATA = "visitorData"
        const val KEY_VIDEO_ID = "videoId"

        const val KEY_PO_TOKEN = "poToken"
        const val KEY_STREAMING_POT = "streamingPot"
        const val KEY_PLAYER_POT = "playerPot"
        const val KEY_EXPIRATION_MS = "expirationMs"
        const val KEY_ERROR_TYPE = "errorType"
        const val KEY_ERROR_MSG = "errorMsg"

        const val ERR_BAD_WEBVIEW = "BadWebViewException"
        const val ERR_POTOKEN = "PoTokenException"
        const val ERR_GENERIC = "Exception"
    }
}
