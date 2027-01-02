package app.magora.youtubeapi.chat

import app.magora.googlecommon.common.helpers.RetrofitHelper
import app.magora.mediaserviceinterfaces.data.ChatItem
import app.magora.sharedutils.mylogger.Log
import app.magora.youtubeapi.chat.gen.LiveChatResult
import app.magora.youtubeapi.chat.gen.getActions
import app.magora.youtubeapi.chat.gen.getContinuation
import app.magora.youtubeapi.chat.impl.ChatItemImpl
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ThreadLocalRandom

internal object LiveChatServiceInt {
    private val TAG = LiveChatServiceInt::class.simpleName
    private val mApi = RetrofitHelper.create(LiveChatApi::class.java)
    private const val NORMAL_RECONNECT_DELAY_MS = 5_000L
    private const val INITIAL_BACKOFF_MS = 2_000L
    private const val MAX_BACKOFF_MS = 30_000L

    private enum class FailureKind {
        CANCELLED,
        PERMANENT,
        TRANSIENT
    }

    fun openLiveChat(chatKey: String, onChatItem: OnChatItem) {
        var consecutiveFailures = 0

        // Structured retry loop with typed failure classification and exponential backoff + jitter.
        // Prevents tight CPU spin loops when RetrofitHelper wraps IOException in IllegalStateException (#77).
        while (!Thread.currentThread().isInterrupted) {
            try {
                openLiveChatInt(chatKey, onChatItem)
                consecutiveFailures = 0
                Thread.sleep(NORMAL_RECONNECT_DELAY_MS)
            } catch (e: Throwable) {
                when (classifyFailure(e)) {
                    FailureKind.CANCELLED -> {
                        Log.d(TAG, "Stopping live chat listener (interrupted)")
                        break
                    }
                    FailureKind.PERMANENT -> {
                        Log.e(TAG, "Stopping live chat listener on permanent error: %s", e.message)
                        break
                    }
                    FailureKind.TRANSIENT -> {
                        consecutiveFailures++
                        val backoffMs = computeBackoffMs(consecutiveFailures)
                        Log.e(TAG, "Live chat transient error (#%s), retrying in %s ms: %s",
                            consecutiveFailures, backoffMs, e.message)
                        try {
                            Thread.sleep(backoffMs)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                }
            }
        }
    }

    private fun classifyFailure(t: Throwable): FailureKind {
        if (Thread.currentThread().isInterrupted) {
            return FailureKind.CANCELLED
        }
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth++ < 8) {
            when (cur) {
                // Check SocketTimeoutException BEFORE its superclass InterruptedIOException.
                is SocketTimeoutException -> return FailureKind.TRANSIENT
                is InterruptedException, is InterruptedIOException -> return FailureKind.CANCELLED
                is NullPointerException -> return FailureKind.PERMANENT
            }
            cur = cur.cause
        }
        return FailureKind.TRANSIENT
    }

    private fun computeBackoffMs(attempt: Int): Long {
        val shift = minOf(attempt - 1, 4)
        val base = minOf(INITIAL_BACKOFF_MS shl shift, MAX_BACKOFF_MS)
        val jitter = ThreadLocalRandom.current().nextLong(0L, maxOf(1L, base / 4))
        return minOf(base + jitter, MAX_BACKOFF_MS)
    }

    private fun openLiveChatInt(chatKey: String, onChatItem: OnChatItem) {
        var continuationKey: String? = chatKey
        var timeoutMs: Int?

        while (!Thread.currentThread().isInterrupted) {
            if (continuationKey.isNullOrEmpty()) {
                break
            }

            val chatResult = getLiveChatResult(continuationKey)
            val continuation = chatResult?.getContinuation()
            continuationKey = continuation?.continuation
            timeoutMs = continuation?.timeoutMs

            val actions = chatResult?.getActions()
            actions?.forEach { it?.let { onChatItem.onChatItem(ChatItemImpl(it)) } }

            timeoutMs?.let {
                if (it > 0) {
                    Thread.sleep(it.toLong())
                }
            }
        }
    }

    private fun getLiveChatResult(chatKey: String): LiveChatResult? {
        val chatQuery = LiveChatApiParams.getLiveChatQuery(chatKey)
        val wrapper = mApi.getLiveChat(chatQuery)
        return RetrofitHelper.get(wrapper)
    }

    interface OnChatItem {
        fun onChatItem(chatItem: ChatItem)
    }
}
