package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.time;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.TextView;

import com.liskovsoft.sharedutils.helpers.DateHelper;
import com.liskovsoft.smartyoutubetv2.common.misc.TickleManager;
import com.liskovsoft.smartyoutubetv2.common.misc.TickleManager.TickleListener;

/**
 * Note, same view is used inside player and in as global time view
 */
@SuppressLint("AppCompatCustomView")
public class DateTimeView extends TextView implements TickleListener {
    private static final float[] OLED_SHIFT_X = {0f, 2f, 0f, -2f};
    private static final float[] OLED_SHIFT_Y = {0f, 0f, 2f, 0f};
    private TickleManager mTickleManager;
    private boolean mIsDateEnabled = true;
    private boolean mIsTimeEnabled = true;
    private int mOledTickCounter;
    private int mOledShiftIndex;

    public DateTimeView(Context context) {
        super(context);
        init();
    }

    public DateTimeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DateTimeView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        mTickleManager = TickleManager.instance();
        // Translucent OLED-safe default opacity (#4895).
        setAlpha(0.75f);
        updateListener();
    }

    private void updateListener() {
        if (getVisibility() == View.VISIBLE) {
            mTickleManager.addListener(this);
        } else {
            mTickleManager.removeListener(this);
        }
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);

        updateListener();
    }

    @Override
    public void onTickle() {
        if (getVisibility() == View.VISIBLE) {
            String time;

            if (mIsDateEnabled && !mIsTimeEnabled) {
                time = DateHelper.getCurrentDateShort();
            } else if (!mIsDateEnabled && mIsTimeEnabled) {
                time = DateHelper.getCurrentTimeShort();
            } else {
                time = DateHelper.getCurrentDateTimeShort();
            }

            // https://stackoverflow.com/questions/5437674/what-unicode-characters-represent-time/9454080
            //setText(String.format("⌚ %s", time));
            setText(time);

            // Anti-burn-in +/-2px OLED pixel shift every 5 minutes (#4895).
            if (++mOledTickCounter >= 5) {
                mOledTickCounter = 0;
                mOledShiftIndex = (mOledShiftIndex + 1) & 3;
                setTranslationX(OLED_SHIFT_X[mOledShiftIndex]);
                setTranslationY(OLED_SHIFT_Y[mOledShiftIndex]);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        // Player has been closed
        mTickleManager.removeListener(this);
    }

    /**
     * Note, same view is used inside player and in as global time view
     */
    public void showDate(boolean show) {
        mIsDateEnabled = show;
    }

    public void showTime(boolean show) {
        mIsTimeEnabled = show;
    }
}
