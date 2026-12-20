package dev.dov.internettools;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

final class BrowserSettings {
    static volatile boolean privacy = true;
    static volatile boolean normalLinks = true;
    static volatile boolean summarizeReadablePages = true;
    static volatile IdentitySettings identity = IdentitySettings.DEFAULT;

    private static boolean observing;

    static void attach(Context context, Runnable identityChanged) {
        Context application = context.getApplicationContext();
        Context app = application == null ? context : application;
        refresh(app);
        if (observing) return;

        try {
            app.getContentResolver().registerContentObserver(SettingsStore.URI, false,
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override public void onChange(boolean selfChange) {
                        refresh(app);
                        if (identityChanged != null) identityChanged.run();
                    }
                });
            observing = true;
        } catch (RuntimeException ignored) {
            // A settings observer failure must not interrupt browser startup.
        }
        if (identityChanged != null) identityChanged.run();
    }

    static boolean refresh(Context context) {
        try {
            Bundle config = context.getContentResolver().call(SettingsStore.URI, "settings", null, null);
            if (config == null) return false;
            privacy = config.getBoolean(SettingsStore.PRIVACY, true);
            normalLinks = config.getBoolean(SettingsStore.NORMAL_LINKS, true);
            summarizeReadablePages = config.getBoolean(SettingsStore.SUMMARIZE_READABLE_PAGES, true);
            identity = new IdentitySettings(config.getString(IdentitySettings.GLOBAL),
                config.getString(IdentitySettings.SITES));
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
