package app.magora.smartyoutubetv2.common.app.views;

import app.magora.smartyoutubetv2.common.app.models.data.SettingsGroup;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import app.magora.smartyoutubetv2.common.app.models.data.BrowseSection;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;

public interface BrowseView {
    void addSection(int index, BrowseSection section);
    void removeSection(BrowseSection category);
    void removeAllSections();
    void selectSection(int index, boolean focusOnContent);
    void updateSection(VideoGroup group);
    void updateSection(SettingsGroup group);
    void clearSection(BrowseSection section);
    void selectSectionItem(int index);
    void selectSectionItem(Video item);
    void showError(ErrorFragmentData data);
    void showProgressBar(boolean show);
    boolean isProgressBarShowing();
    void focusOnContent();
    boolean isEmpty();
    void updateBadge();
}
