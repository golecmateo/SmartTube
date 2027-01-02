package app.magora.youtubeapi.app.nsigsolver.remote

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import com.eclipsesource.v8.V8ScriptExecutionException
import app.magora.googlecommon.common.js.V8Runtime
import app.magora.sharedutils.mylogger.Log
import app.magora.sharedutils.prefs.GlobalPreferences
import app.magora.youtubeapi.app.nsigsolver.impl.V8ChallengeProvider
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ephemeral isolated process (`:js`) that hosts `libj2v8.so` (23.8 MB) and V8's native heap/JIT.
 * Stays warm across burst solves at video start, then exits cleanly when idle so Linux reclaims
 * 100% of V8's native memory and `.so` mappings.
 */
class JsSolverProcessService : Service() {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "JsSolverWorker") }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeRequests = AtomicInteger(0)

    private val idleKillRunnable = Runnable {
        if (activeRequests.get() == 0) {
            shutdownNow()
        }
    }

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            val data = msg.data
            when (msg.what) {
                MSG_SOLVE_PLAYER -> {
                    activeRequests.incrementAndGet()
                    mainHandler.removeCallbacks(idleKillRunnable)
                    worker.execute {
                        try {
                            handleSolvePlayer(data, replyTo)
                        } finally {
                            finishRequest()
                        }
                    }
                }
                MSG_EVAL_V8 -> {
                    activeRequests.incrementAndGet()
                    mainHandler.removeCallbacks(idleKillRunnable)
                    worker.execute {
                        try {
                            handleEvalV8(data, replyTo)
                        } finally {
                            finishRequest()
                        }
                    }
                }
                MSG_SHUTDOWN -> {
                    mainHandler.removeCallbacks(idleKillRunnable)
                    worker.execute {
                        shutdownNow()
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
            mainHandler.removeCallbacks(idleKillRunnable)
            mainHandler.postDelayed(idleKillRunnable, FAILSAFE_IDLE_MS)
        }
    }

    private fun shutdownNow() {
        try {
            V8ChallengeProvider.disposeRuntimeLocal()
        } catch (_: Throwable) {
        }
        Log.d(TAG, "Terminating idle :js process to reclaim libj2v8.so + V8 heap")
        stopSelf()
        mainHandler.postDelayed({ Process.killProcess(Process.myPid()) }, 150L)
    }

    private fun handleSolvePlayer(data: Bundle?, replyTo: Messenger?) {
        val replyBundle = Bundle()
        try {
            val playerUrl = data?.getString(KEY_PLAYER_URL)
                ?: throw IllegalArgumentException("Missing playerUrl")
            val cacheSection = data.getString(KEY_CACHE_SECTION) ?: "challenge-solver"
            val requestsJson = data.getString(KEY_REQUESTS_JSON)
                ?: throw IllegalArgumentException("Missing requestsJson")

            val outputJson = V8ChallengeProvider.solvePlayerLocalJson(playerUrl, cacheSection, requestsJson)
            replyBundle.putString(KEY_OUTPUT_JSON, outputJson)
        } catch (t: Throwable) {
            Log.e(TAG, "Remote V8 solvePlayer failed: %s", t.message)
            replyBundle.putString(KEY_ERROR_TYPE, t.javaClass.simpleName)
            replyBundle.putString(KEY_ERROR_MSG, t.message ?: t.javaClass.simpleName)
        }
        sendReply(replyTo, MSG_SOLVE_PLAYER, replyBundle)
    }

    private fun handleEvalV8(data: Bundle?, replyTo: Messenger?) {
        val replyBundle = Bundle()
        try {
            val sources = data?.getStringArrayList(KEY_SOURCES)
                ?: throw IllegalArgumentException("Missing sources")
            val result = V8Runtime.instance().evaluateLocal(sources)
            if (result != null) {
                replyBundle.putString(KEY_RESULT, result)
            }
        } catch (e: V8ScriptExecutionException) {
            replyBundle.putString(KEY_ERROR_TYPE, ERR_V8_SCRIPT)
            replyBundle.putString(KEY_ERROR_MSG, e.message ?: "V8ScriptExecutionException")
        } catch (t: Throwable) {
            Log.e(TAG, "Remote V8 eval failed: %s", t.message)
            replyBundle.putString(KEY_ERROR_TYPE, t.javaClass.simpleName)
            replyBundle.putString(KEY_ERROR_MSG, t.message ?: t.javaClass.simpleName)
        }
        sendReply(replyTo, MSG_EVAL_V8, replyBundle)
    }

    private fun sendReply(replyTo: Messenger?, what: Int, data: Bundle) {
        if (replyTo == null) return
        try {
            val msg = Message.obtain(null, what)
            msg.data = data
            replyTo.send(msg)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send :js IPC reply: %s", e.message)
        }
    }

    companion object {
        private const val TAG = "JsSolverProcessService"
        private const val FAILSAFE_IDLE_MS = 35_000L

        const val MSG_SOLVE_PLAYER = 1
        const val MSG_EVAL_V8 = 2
        const val MSG_SHUTDOWN = 3

        const val KEY_PLAYER_URL = "playerUrl"
        const val KEY_CACHE_SECTION = "cacheSection"
        const val KEY_REQUESTS_JSON = "requestsJson"
        const val KEY_OUTPUT_JSON = "outputJson"

        const val KEY_SOURCES = "sources"
        const val KEY_RESULT = "result"

        const val KEY_ERROR_TYPE = "errorType"
        const val KEY_ERROR_MSG = "errorMsg"
        const val ERR_V8_SCRIPT = "V8ScriptExecutionException"
    }
}
