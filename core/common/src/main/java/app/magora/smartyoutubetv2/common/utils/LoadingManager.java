package app.magora.smartyoutubetv2.common.utils;

import android.app.Activity;
import android.content.Context;
import app.magora.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import app.magora.smartyoutubetv2.common.app.presenters.ChannelPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.SearchPresenter;
import app.magora.smartyoutubetv2.common.app.views.BrowseView;
import app.magora.smartyoutubetv2.common.app.views.ChannelUploadsView;
import app.magora.smartyoutubetv2.common.app.views.ChannelView;
import app.magora.smartyoutubetv2.common.app.views.PlaybackView;
import app.magora.smartyoutubetv2.common.app.views.SearchView;
import app.magora.smartyoutubetv2.common.app.views.ViewManager;

public class LoadingManager {
    public static void showLoading(Context context, boolean show, Class<?> view) {
        Class<?> topView = ViewManager.instance(context).getTopView();
        if (topView == view) {
            showLoading(context, show);
        }
    }

    public static void showLoading(Context context, boolean show) {
        if (!(context instanceof Activity)) {
            return;
        }

        Class<?> topView = ViewManager.instance(context).getView(((Activity) context).getClass());

        if (topView == BrowseView.class) {
            BrowseView browseView = BrowsePresenter.instance(context).getView();
            if (browseView != null) {
                browseView.showProgressBar(show);
            }
        } else if (topView == SearchView.class) {
            SearchView searchView = SearchPresenter.instance(context).getView();
            if (searchView != null) {
                searchView.showProgressBar(show);
            }
        } else if (topView == ChannelView.class) {
            ChannelView channelView = ChannelPresenter.instance(context).getView();
            if (channelView != null) {
                channelView.showProgressBar(show);
            }
        } else if (topView == ChannelUploadsView.class) {
            ChannelUploadsView uploadsView = ChannelUploadsPresenter.instance(context).getView();
            if (uploadsView != null) {
                uploadsView.showProgressBar(show);
            }
        } else if (topView == PlaybackView.class) {
            PlaybackView playbackView = PlaybackPresenter.instance(context).getView();
            if (playbackView != null) {
                playbackView.showProgressBar(show);
            }
        }
    }
}
