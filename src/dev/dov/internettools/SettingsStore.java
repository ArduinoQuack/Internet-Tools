package dev.dov.internettools;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

final class SettingsStore {
    static final String NORMAL_LINKS = "normal_links";
    static final String PRIVACY = "samsung_privacy";
    static final String SUMMARIZE_READABLE_PAGES = "summarize_readable_pages";
    static final Uri URI = Uri.parse("content://dev.dov.internettools.status/settings");

    SettingsStore() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("settings", 0);
    }

    static Bundle snapshot(Context context) {
        Bundle bundle = new Bundle();
        bundle.putBoolean(PRIVACY, prefs(context).getBoolean(PRIVACY, true));
        bundle.putBoolean(NORMAL_LINKS, prefs(context).getBoolean(NORMAL_LINKS, true));
        bundle.putBoolean(SUMMARIZE_READABLE_PAGES, prefs(context).getBoolean(SUMMARIZE_READABLE_PAGES, true));
        bundle.putString("browser_identity", prefs(context).getString("browser_identity", null));
        bundle.putString("browser_identity_sites", prefs(context).getString("browser_identity_sites", null));
        return bundle;
    }

    static void set(Context context, String str, boolean z) {
        if (!PRIVACY.equals(str) && !NORMAL_LINKS.equals(str) && !SUMMARIZE_READABLE_PAGES.equals(str)) {
            throw new IllegalArgumentException("Unknown setting");
        }
        prefs(context).edit().putBoolean(str, z).putBoolean("restart_pending", true).commit();
        context.getContentResolver().notifyChange(URI, null);
    }

    static IdentitySettings identity(Context context) {
        SharedPreferences sharedPreferencesPrefs = prefs(context);
        return new IdentitySettings(sharedPreferencesPrefs.getString("browser_identity", null), sharedPreferencesPrefs.getString("browser_identity_sites", null));
    }

    static void setIdentity(Context context, IdentitySettings.Mode mode) {
        prefs(context).edit().putString("browser_identity", mode.name()).apply();
        context.getContentResolver().notifyChange(URI, null);
    }

    static void setSiteIdentity(Context context, String str, IdentitySettings.Mode mode) {
        prefs(context).edit().putString("browser_identity_sites", identity(context).withRule(str, mode).toString()).apply();
        context.getContentResolver().notifyChange(URI, null);
    }
}
