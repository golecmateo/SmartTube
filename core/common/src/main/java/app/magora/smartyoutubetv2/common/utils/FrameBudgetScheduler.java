package app.magora.smartyoutubetv2.common.utils;

import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;

import androidx.annotation.NonNull;

import java.util.ArrayDeque;

/**
 * Game-engine-style per-VSync main-thread work slicer (4 ms budget per 16.67 ms TV frame).
 *
 * <p>Amortizes bursts of non-urgent UI updates (DeArrow title swaps, SponsorBlock markers, badge
 * refreshes, deferred row hydration) across consecutive VSync ticks so a burst of async callbacks
 * never pushes a single frame past the 16.67 ms 60 fps deadline.
 */
public final class FrameBudgetScheduler {
    public static final long DEFAULT_BUDGET_NS = 4_000_000L; // 4 ms slice per 16.67 ms VSync

    private static final FrameBudgetScheduler INSTANCE = new FrameBudgetScheduler(DEFAULT_BUDGET_NS);

    private final long budgetNs;
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>(32);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean scheduled;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            scheduled = false;
            drainWithinBudget(System.nanoTime() + budgetNs);
        }
    };

    public FrameBudgetScheduler(long budgetNs) {
        this.budgetNs = Math.max(500_000L, budgetNs);
    }

    public static FrameBudgetScheduler instance() {
        return INSTANCE;
    }

    public void enqueue(@NonNull Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            enqueueOnMain(task);
        } else {
            mainHandler.post(() -> enqueueOnMain(task));
        }
    }

    private void enqueueOnMain(Runnable task) {
        queue.addLast(task);
        if (!scheduled) {
            scheduled = true;
            try {
                Choreographer.getInstance().postFrameCallback(frameCallback);
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    scheduled = false;
                    drainWithinBudget(System.nanoTime() + budgetNs);
                });
            }
        }
    }

    /** Executes queued tasks until empty or the frame deadline expires (always runs at least 1). */
    public int drainWithinBudget(long deadlineNs) {
        int executed = 0;
        while (!queue.isEmpty()) {
            Runnable r = queue.pollFirst();
            if (r != null) {
                try {
                    r.run();
                } catch (Throwable ignored) {
                }
                executed++;
            }
            if (!queue.isEmpty() && System.nanoTime() >= deadlineNs) {
                if (!scheduled) {
                    scheduled = true;
                    try {
                        Choreographer.getInstance().postFrameCallback(frameCallback);
                    } catch (Throwable t) {
                        mainHandler.post(() -> {
                            scheduled = false;
                            drainWithinBudget(System.nanoTime() + budgetNs);
                        });
                    }
                }
                break;
            }
        }
        return executed;
    }

    public int pendingCount() {
        return queue.size();
    }

    public void clear() {
        queue.clear();
        scheduled = false;
    }
}
