package com.dsh.douyuassist;

import android.app.Application;

public class DouyuApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppCore.get(this);
    }
}
