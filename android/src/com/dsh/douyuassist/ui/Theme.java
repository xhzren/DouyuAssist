package com.dsh.douyuassist.ui;

import android.content.Context;
import android.content.res.Configuration;

/** Colour tokens for light / dark (follows system uiMode). */
public class Theme {
    public final boolean dark;
    public final int bg;
    public final int surface;
    public final int surfaceAlt;
    public final int text;
    public final int sub;
    public final int border;
    public final int accent;
    public final int onAccent;
    public final int danger;
    public final int ok;
    public final int logBg;

    private Theme(boolean dark) {
        this.dark = dark;
        if (dark) {
            bg = 0xFF0F1115;
            surface = 0xFF1A1D23;
            surfaceAlt = 0xFF232831;
            text = 0xFFF5F6F8;
            sub = 0xFF8A8F99;
            border = 0xFF2A2F37;
            accent = 0xFFFF6B00;
            onAccent = 0xFFFFFFFF;
            danger = 0xFFE5484D;
            ok = 0xFF3DDC84;
            logBg = 0xFF14171C;
        } else {
            bg = 0xFFFAFAFA;
            surface = 0xFFFFFFFF;
            surfaceAlt = 0xFFF1F2F5;
            text = 0xFF16181C;
            sub = 0xFF6B7280;
            border = 0xFFE5E7EB;
            accent = 0xFFFF6B00;
            onAccent = 0xFFFFFFFF;
            danger = 0xFFE5484D;
            ok = 0xFF1F9D55;
            logBg = 0xFFF1F2F5;
        }
    }

    public static boolean isDark(Context c) {
        int mode = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Theme of(Context c) {
        return new Theme(isDark(c));
    }
}
