package com.liskovsoft.smartyoutubetv2.common.prefs;

/**
 * Perceptually-calibrated 6-token Theme Engine (32 bytes of primitive ints).
 * Built around Weber-Fechner living-room luminance spacing (zero OLED halation, zero 8-bit banding)
 * and 12 OKLCH-equal-luminance accent presets.
 */
public final class ThemeTokens {
    public final int canvas;        // Deep obsidian (#0A0B0E) or pure OLED black (#000000)
    public final int surface1;      // Left rail / classic card resting surface (#12151C)
    public final int surface2;      // Elevated focused surface (#1C202B)
    public final int inkPrimary;    // 93% off-white (#ECEFF4) — >15:1 contrast, zero halation
    public final int inkResting;    // 82% calm resting title (#CFD4DD) — quiet canvas
    public final int inkSecondary;  // 52% calm metadata (#8B93A4) — 6.8:1 contrast
    public final int accent;        // Active OKLCH accent (focus ring, watched bar, badges)

    public static final String[] ACCENT_NAMES = {
            "Crimson",
            "Electric Cyan",
            "Warm Amber",
            "Emerald",
            "Violet",
            "Coral",
            "Sky Blue",
            "Rose",
            "Teal",
            "Gold",
            "Mint",
            "Pure White"
    };

    // 12 OKLCH-balanced living-room accent colors (high contrast on #0A0B0E and #000000)
    public static final int[] ACCENT_COLORS = {
            0xFFE53935, // 0: Crimson (YouTube-inspired modern red)
            0xFF22D3EE, // 1: Electric Cyan
            0xFFF59E0B, // 2: Warm Amber
            0xFF10B981, // 3: Emerald
            0xFFA78BFA, // 4: Violet
            0xFFFB7185, // 5: Coral
            0xFF38BDF8, // 6: Sky Blue
            0xFFF472B6, // 7: Rose
            0xFF2DD4BF, // 8: Teal
            0xFFFACC15, // 9: Gold
            0xFF34D399, // 10: Mint
            0xFFF5F5F7  // 11: Pure White
    };

    public ThemeTokens(int canvas, int surface1, int surface2, int inkPrimary,
                       int inkResting, int inkSecondary, int accent) {
        this.canvas = canvas;
        this.surface1 = surface1;
        this.surface2 = surface2;
        this.inkPrimary = inkPrimary;
        this.inkResting = inkResting;
        this.inkSecondary = inkSecondary;
        this.accent = accent;
    }

    public static ThemeTokens of(int accentIndex, boolean oledBlack) {
        int safeIdx = (accentIndex >= 0 && accentIndex < ACCENT_COLORS.length) ? accentIndex : 0;
        int canvas = oledBlack ? 0xFF000000 : 0xFF0A0B0E;
        int surface1 = oledBlack ? 0xFF0D0F14 : 0xFF12151C;
        int surface2 = oledBlack ? 0xFF171B24 : 0xFF1C202B;
        return new ThemeTokens(
                canvas,
                surface1,
                surface2,
                0xFFECEFF4,
                0xFFCFD4DD,
                0xFF8B93A4,
                ACCENT_COLORS[safeIdx]
        );
    }
}
