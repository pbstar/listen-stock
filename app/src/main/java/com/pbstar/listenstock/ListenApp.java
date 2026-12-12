package com.pbstar.listenstock;

import android.app.Application;

public final class ListenApp extends Application {
    MarketEngine engine;

    @Override public void onCreate() {
        super.onCreate();
        engine = new MarketEngine(this);
    }
}
