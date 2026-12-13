package com.decktop.status;

import android.app.Application;

/** 进程入口：任何组件（Activity/Widget/Receiver）启动前先装崩溃黑匣子。 */
public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
    }
}
