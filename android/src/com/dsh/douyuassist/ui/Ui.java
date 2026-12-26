package com.dsh.douyuassist.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Small programmatic-UI toolkit (no XML layouts, no AndroidX). */
public class Ui {
    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable roundStroke(Context c, int fill, int stroke, float strokeDp, float radiusDp) {
        GradientDrawable g = round(c, fill, radiusDp);
        g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lpWeight(float w, int h) {
        return new LinearLayout.LayoutParams(0, h, w);
    }

    public static LinearLayout.LayoutParams lpH(int h) {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h);
    }

    public static void margin(View v, Context c, int l, int t, int r, int b) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) p).setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        }
    }

    public static View space(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(lpH(dp(c, h)));
        return v;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    public static TextView button(Context c, Theme t, String label, boolean primary) {
        return button(c, t, label, primary, 15, 48);
    }

    public static TextView smallButton(Context c, Theme t, String label, boolean primary) {
        return button(c, t, label, primary, 13, 44);
    }

    private static TextView button(Context c, Theme t, String label, boolean primary, float sp, int minH) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(sp);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        b.setMinHeight(dp(c, minH));
        b.setClickable(true);
        b.setFocusable(true);
        b.setTextColor(primary ? t.onAccent : t.text);
        GradientDrawable base = round(c, primary ? t.accent : t.surfaceAlt, 12);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x33FFFFFF : 0x22000000), base, null));
        return b;
    }

    public static TextView tab(Context c, Theme t, String label, boolean selected) {
        TextView v = text(c, label, 14, selected ? t.onAccent : t.sub, selected);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        v.setMinHeight(dp(c, 40));
        v.setBackground(round(c, selected ? t.accent : t.surfaceAlt, 12));
        v.setClickable(true);
        return v;
    }

    public static EditText input(Context c, Theme t, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(t.sub);
        e.setTextColor(t.text);
        e.setTextSize(15);
        e.setBackground(round(c, t.surfaceAlt, 12));
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        return e;
    }

    public static LinearLayout card(Context c, Theme t) {
        LinearLayout l = col(c);
        l.setBackground(roundStroke(c, t.surface, t.border, 1, 16));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        return l;
    }

    public static TextView pill(Context c, Theme t, String s, boolean accent) {
        TextView v = text(c, s, 12, accent ? t.onAccent : t.sub, false);
        v.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
        v.setBackground(round(c, accent ? t.accent : t.surfaceAlt, 98));
        return v;
    }

    public static ProgressBar bar(Context c, Theme t) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setProgressTintList(ColorStateList.valueOf(t.accent));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(t.surfaceAlt));
        return p;
    }

    public static TextView section(Context c, Theme t, String s) {
        TextView v = text(c, s, 13, t.sub, true);
        return v;
    }

    public static String clip(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
