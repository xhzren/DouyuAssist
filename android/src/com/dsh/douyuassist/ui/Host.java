package com.dsh.douyuassist.ui;

import android.app.Activity;
import android.content.Context;
import android.webkit.WebView;

import com.dsh.douyuassist.AppCore;

/** Services the pages ask of the activity shell. */
public interface Host {
    int TAB_HOME = 0;
    int TAB_PREVIEW = 1;
    int TAB_TASK = 2;
    int TAB_ME = 3;

    AppCore core();

    Context ctx();

    Activity act();

    WebView web();

    void toast(String msg);

    void goTab(int tab);

    void qrLogin();

    void openRoom(String room);

    void pickNovel();

    void pushNovelDetail(String novelId);

    void popPage();

    void refreshPages();

    /** Show/hide the preview page content (a task runs with the preview closed by default). */
    void setPreviewVisible(boolean visible);

    boolean isPreviewVisible();
}
