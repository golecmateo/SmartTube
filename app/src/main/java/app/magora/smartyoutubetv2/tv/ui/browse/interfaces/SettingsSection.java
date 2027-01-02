package app.magora.smartyoutubetv2.tv.ui.browse.interfaces;

import app.magora.smartyoutubetv2.common.app.models.data.SettingsGroup;

public interface SettingsSection extends Section {
    void update(SettingsGroup items);
}
