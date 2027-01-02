package app.magora.smartyoutubetv2.common.app.models.playback.ui;

public interface OptionCallback {
    void onSelect(OptionItem optionItem);
    default void onLongPress() {}
}
