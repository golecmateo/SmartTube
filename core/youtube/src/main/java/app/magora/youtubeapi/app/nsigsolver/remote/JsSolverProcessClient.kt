package app.magora.youtubeapi.app.nsigsolver.remote

import android.app.ActivityManager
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
import app.magora.youtubeapi.app.nsigsolver.provider.JsChallengeProviderError
import java.io.BufferedReader
import java.io.FileReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Binder IPC client for [JsSolverProcessService] (`:js`).
 * Keeps `:js` bound briefly across video-start burst solves for low latency (~50-100ms),
 * then unbinds and shuts `:js` down after idle so 100% of `libj2v8.so` (23.8 MB) and V8's
 * native heap/JIT (~25 MB) are returned to Linux while browsing or watching video.
 */
object JsSolverProcessClient {
    private const val TAG = "JsSolverProcessClient"
    private const val TIMEOUT_SEC = 35L
    private const val IDLE_UNBIND_LOW_RAM_MS = 18_000L
    private const val IDLE_UNBIND_NORMAL_MS = 45_000L

    private val lock = Any()
    @Volatile
    private var serviceAvailable: Boolean? = null

    private var boundAppContext: Context? = null
    private var remoteMessenger: Messenger? = null
    private var activeConnection: ServiceConnection? = null
    private var connectLatch: CountDownLatch? = null

    private val ipcThread: HandlerThread by lazy {
        HandlerThread("JsSolverIpcClient").apply { start() }
    }
    private val ipcHandler: Handler by lazy { Handler(ipcThread.looper) }
    private val idleUnbindRunnable = Runnable { releaseConnection() }

    @JvmStatic
    fun isAvailable(context: Context?): Boolean {
        if (context == null) return false
        val proc = getCurrentProcessName()
        if (proc != null && proc.endsWith(":js")) return false

        serviceAvailable?.let { return it }
        val resolved = try {
            val intent = Intent(context, JsSolverProcessService::class.java)
            context.packageManager?.resolveService(intent, 0) != null
        } catch (_: Throwable) {
            false
        }
        serviceAvailable = resolved
        return resolved
    }

    @JvmStatic
    fun solvePlayer(
        context: Context,
        playerUrl: String,
        cacheSection: String,
        requestsJson: String
    ): String {
        val req = Bundle().apply {
            putString(JsSolverProcessService.KEY_PLAYER_URL, playerUrl)
            putString(JsSolverProcessService.KEY_CACHE_SECTION, cacheSection)
            putString(JsSolverProcessService.KEY_REQUESTS_JSON, requestsJson)
        }
        val resp = sendRequest(context, JsSolverProcessService.MSG_SOLVE_PLAYER, req)
        val errMsg = resp.getString(JsSolverProcessService.KEY_ERROR_MSG)
        if (errMsg != null) {
            throw JsChallengeProviderError("Remote V8 error: $errMsg")
        }
        return resp.getString(JsSolverProcessService.KEY_OUTPUT_JSON)
            ?: throw JsChallengeProviderError("Empty response from :js service")
    }

    @JvmStatic
    fun evalV8(context: Context, sources: List<String>): String? {
        val req = Bundle().apply {
            putStringArrayList(JsSolverProcessService.KEY_SOURCES, ArrayList(sources))
        }
        val resp = sendRequest(context, JsSolverProcessService.MSG_EVAL_V8, req)
        val errMsg = resp.getString(JsSolverProcessService.KEY_ERROR_MSG)
        if (errMsg != null) {
            throw RuntimeException("Remote V8 eval error: $errMsg")
        }
        return resp.getString(JsSolverProcessService.KEY_RESULT)
    }

    private fun sendRequest(context: Context, what: Int, reqData: Bundle): Bundle {
        val appContext = context.applicationContext
        ipcHandler.removeCallbacks(idleUnbindRunnable)

        val remote = ensureConnected(appContext)
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<Bundle?>()
        val errorRef = AtomicReference<Throwable?>()

        val replyMessenger = Messenger(object : Handler(ipcThread.looper) {
            override fun handleMessage(msg: Message) {
                resultRef.set(Bundle(msg.data))
                latch.countDown()
            }
        })

        try {
            val msg = Message.obtain(null, what)
            msg.data = reqData
            msg.replyTo = replyMessenger
            remote.send(msg)
        } catch (t: Throwable) {
            // Connection went stale — drop it and retry once.
            releaseConnection()
            val retryRemote = ensureConnected(appContext)
            val retryMsg = Message.obtain(null, what)
            retryMsg.data = reqData
            retryMsg.replyTo = replyMessenger
            retryRemote.send(retryMsg)
        }

        if (!latch.await(TIMEOUT_SEC, TimeUnit.SECONDS)) {
            releaseConnection()
            throw JsChallengeProviderError("Timed out waiting for :js service")
        }

        scheduleIdleRelease(appContext)

        errorRef.get()?.let { throw it }
        return resultRef.get() ?: throw JsChallengeProviderError("Empty reply from :js service")
    }

    private fun ensureConnected(appContext: Context): Messenger {
        var latchToWait: CountDownLatch? = null
        synchronized(lock) {
            remoteMessenger?.let { return it }

            val existingLatch = connectLatch
            if (existingLatch != null) {
                latchToWait = existingLatch
            } else {
                val newLatch = CountDownLatch(1)
                connectLatch = newLatch
                boundAppContext = appContext

                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        synchronized(lock) {
                            remoteMessenger = Messenger(service)
                            connectLatch?.countDown()
                            connectLatch = null
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        synchronized(lock) {
                            remoteMessenger = null
                            activeConnection = null
                            connectLatch?.countDown()
                            connectLatch = null
                        }
                    }

                    override fun onBindingDied(name: ComponentName?) {
                        onServiceDisconnected(name)
                    }
                }
                activeConnection = conn
                val bound = appContext.bindService(
                    Intent(appContext, JsSolverProcessService::class.java),
                    conn,
                    Context.BIND_AUTO_CREATE
                )
                if (!bound) {
                    activeConnection = null
                    connectLatch = null
                    newLatch.countDown()
                    throw JsChallengeProviderError("Failed to bind :js service")
                }
                latchToWait = newLatch
            }
        }

        latchToWait?.await(10, TimeUnit.SECONDS)
        synchronized(lock) {
            return remoteMessenger ?: throw JsChallengeProviderError("Could not connect to :js service")
        }
    }

    private fun scheduleIdleRelease(appContext: Context) {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val delayMs = if (am != null && am.isLowRamDevice) IDLE_UNBIND_LOW_RAM_MS else IDLE_UNBIND_NORMAL_MS
        ipcHandler.removeCallbacks(idleUnbindRunnable)
        ipcHandler.postDelayed(idleUnbindRunnable, delayMs)
    }

    @JvmStatic
    fun releaseConnection() {
        val ctx: Context?
        val conn: ServiceConnection?
        val remote: Messenger?
        synchronized(lock) {
            ctx = boundAppContext
            conn = activeConnection
            remote = remoteMessenger
            remoteMessenger = null
            activeConnection = null
            connectLatch?.countDown()
            connectLatch = null
        }

        if (remote != null) {
            try {
                remote.send(Message.obtain(null, JsSolverProcessService.MSG_SHUTDOWN))
            } catch (_: Throwable) {
            }
        }
        if (ctx != null && conn != null) {
            try {
                ctx.unbindService(conn)
            } catch (e: Exception) {
                Log.w(TAG, "unbindService(:js) failed: %s", e.message)
            }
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
