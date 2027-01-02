package app.magora.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.util.Pair;
import app.magora.smartyoutubetv2.common.prefs.MainUIData;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.ui.browse.video.GridFragmentHelper;

public class TinyCardPresenter extends VideoCardPresenter {
    @Override
    protected Pair<Integer, Integer> getCardDimensPx(Context context) {
        return GridFragmentHelper.getCardDimensPx(context, R.dimen.tiny_card_width, R.dimen.tiny_card_height, MainUIData.instance(context).getVideoGridScale());
    }

    @Override
    protected boolean isCardMultilineTitleEnabled(Context context) {
        return false;
    }

    @Override
    protected boolean isContentEnabled() {
        return false;
    }
}
