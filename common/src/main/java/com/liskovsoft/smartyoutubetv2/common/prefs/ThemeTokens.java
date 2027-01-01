package com.liskovsoft.smartyoutubetv2.common.prefs;

/**
 * Calibrated matte-graphite surface and luminance token system for 10-foot living-room displays.
 * Avoids harsh pure-black OLED smearing by default (Pure OLED Black remains optional in Settings)
 * and uses Cobalt Blue (#5B93FF) + Warm Amber (#FFBE3D) as the default accent family.
 */
public final class ThemeTokens {
    public final int canvas;        // Deep matte graphite (#111215) or pure OLED black (#000000)
    public final int surface1;      // Left rail, drawers, settings tiles, dialogs (#181A1F)
    public final int surface2;      // Elevated focused pills, cards, HUD controls (#23262E)
    public final int hairline;      // Subtle 1dp structural divider (#1AFFFFFF)
    public final int inkPrimary;    // High-contrast primary text (#F2F4F8, >15:1)
    public final int inkResting;    // Calm resting card title / body (#CFD4DD)
    public final int inkSecondary;  // Secondary metadata (#8E95A5, >6.5:1)
    public final int accent;        // Active accent (left indicator bars, primary CTAs, badges)
    public final int secondary;     // Warm complementary highlight (#FFBE3D)
    public final int linkColor;     // WCAG AAA readable link tint (#7AABFF, >7.5:1 on surface1)
    public final int watchedRed;    // Semantic red reserved for watched progress & live badges

    public static final String[] ACCENT_NAMES = {
            "Cobalt Blue",
            "Warm Amber",
            "Crimson",
            "Electric Cyan",
            "Emerald",
            "Violet",
            "Coral",
            "Sky Blue",
            "Rose",
            "Teal",
            "Mint",
            "Pure White"
    };

    public static final int[] ACCENT_COLORS = {
            0xFF5B93FF, // 0: Cobalt Blue (default)
            0xFFFFBE3D, // 1: Warm Amber
            0xFFE53935, // 2: Crimson
            0xFF22D3EE, // 3: Electric Cyan
            0xFF10B981, // 4: Emerald
            0xFFA78BFA, // 5: Violet
            0xFFFB7185, // 6: Coral
            0xFF38BDF8, // 7: Sky Blue
            0xFFF472B6, // 8: Rose
            0xFF2DD4BF, // 9: Teal
            0xFF34D399, // 10: Mint
            0xFFF5F5F7  // 11: Pure White
    };

    public ThemeTokens(int canvas, int surface1, int surface2, int inkPrimary,
                       int inkResting, int inkSecondary, int accent) {
        this.canvas = canvas;
        this.surface1 = surface1;
        this.surface2 = surface2;
        this.hairline = 0x1AFFFFFF;
        this.inkPrimary = inkPrimary;
        this.inkResting = inkResting;
        this.inkSecondary = inkSecondary;
        this.accent = accent;
        this.secondary = 0xFFFFBE3D;
        this.linkColor = 0xFF7AABFF;
        this.watchedRed = 0xFFE53935;
    }

    public static ThemeTokens of(int accentIndex, boolean oledBlack) {
        int safeIdx = (accentIndex >= 0 && accentIndex < ACCENT_COLORS.length) ? accentIndex : 0;
        int canvas = oledBlack ? 0xFF000000 : 0xFF111215;
        int surface1 = oledBlack ? 0xFF0E1014 : 0xFF181A1F;
        int surface2 = oledBlack ? 0xFF1A1D24 : 0xFF23262E;
        return new ThemeTokens(
                canvas,
                surface1,
                surface2,
                0xFFF2F4F8,
                0xFFCFD4DD,
                0xFF8E95A5,
                ACCENT_COLORS[safeIdx]
        );
    }
}
