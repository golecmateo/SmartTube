package app.magora.smartyoutubetv2.tv.launchers;

import android.os.Bundle;
import app.magora.mediaserviceinterfaces.data.MediaGroup;
import app.magora.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import app.magora.smartyoutubetv2.common.misc.MotherActivity;

public class SubscriptionsLauncherActivity extends MotherActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        BrowsePresenter.instance(this).selectSection(MediaGroup.TYPE_SUBSCRIPTIONS);

        finish();
    }
}
