package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.FuzzySettingsIndex;
import com.liskovsoft.smartyoutubetv2.common.misc.FuzzySettingsIndex.Entry;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;

import java.util.ArrayList;
import java.util.List;

/**
 * #5412: Fuzzy Settings Search / Command Palette.
 * Lets TV users jump straight to any setting in 1 search instead of navigating 4-5 nested menus.
 */
public class SettingsSearchPresenter extends BasePresenter<Void> {
    private static final int MAX_RESULTS = 20;

    private SettingsSearchPresenter(Context context) {
        super(context);
    }

    public static SettingsSearchPresenter instance(Context context) {
        return new SettingsSearchPresenter(context);
    }

    public void show() {
        Context ctx = getContext();
        if (ctx == null) {
            return;
        }
        SimpleEditDialog.show(
                ctx,
                ctx.getString(R.string.search_settings),
                ctx.getString(R.string.search_settings_hint),
                "",
                query -> {
                    showResults(query);
                    return true;
                }
        );
    }

    private void showResults(String query) {
        Context ctx = getContext();
        if (ctx == null) {
            return;
        }

        List<Entry> results = FuzzySettingsIndex.search(query, MAX_RESULTS);
        if (results.isEmpty()) {
            MessageHelpers.showMessage(ctx, R.string.search_settings_no_matches);
            return;
        }

        AppDialogPresenter dialog = AppDialogPresenter.instance(ctx);
        List<OptionItem> items = new ArrayList<>(results.size());
        for (Entry entry : results) {
            items.add(UiOptionItem.from(entry.displayLabel(), option -> {
                dialog.closeDialog();
                entry.action.open(ctx);
            }));
        }

        String title = query != null && !query.trim().isEmpty()
                ? ctx.getString(R.string.search_settings) + ": " + query.trim()
                : ctx.getString(R.string.search_settings);
        dialog.appendStringsCategory(title, items);
        dialog.showDialog(title);
    }
}
