package app.magora.smartyoutubetv2.common.misc;

/**
 * 8-byte foveal-cone focus coordinate tracker for perceptual Glide thumbnail prioritization.
 *
 * <p>Computes Manhattan distance from the user's currently focused card {@code (row, col)} so
 * cards inside the viewer's foveal cone ({@code d <= 2}) decode at highest priority ahead of
 * far peripheral thumbnails on slow Wi-Fi.
 */
public final class FovealPriorityTracker {
    public static final int TIER_IMMEDIATE = 3;
    public static final int TIER_HIGH = 2;
    public static final int TIER_NORMAL = 1;
    public static final int TIER_LOW = 0;

    private static volatile int sFocusedRow;
    private static volatile int sFocusedCol;

    private FovealPriorityTracker() {}

    public static void setFocused(int row, int col) {
        sFocusedRow = Math.max(0, row);
        sFocusedCol = Math.max(0, col);
    }

    public static int getFocusedRow() {
        return sFocusedRow;
    }

    public static int getFocusedCol() {
        return sFocusedCol;
    }

    public static int priorityTierFor(int row, int col) {
        int dist = Math.abs(row - sFocusedRow) + Math.abs(col - sFocusedCol);
        if (dist <= 1) {
            return TIER_IMMEDIATE;
        }
        if (dist <= 3) {
            return TIER_HIGH;
        }
        if (dist <= 6) {
            return TIER_NORMAL;
        }
        return TIER_LOW;
    }
}
