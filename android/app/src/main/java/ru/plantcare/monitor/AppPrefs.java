package ru.plantcare.monitor;

import android.content.Context;
import android.content.SharedPreferences;

import okhttp3.HttpUrl;

/** Локальные настройки клиента (адрес сервера). */
public final class AppPrefs {
    public static final String DEFAULT_BASE_URL = "http://10.0.2.2:8000";

    private static final String PREFS_NAME = "plantcare_prefs";
    private static final String KEY_BASE_URL = "base_url";

    private AppPrefs() {
    }

    public static String getBaseUrl(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String url = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL);
        String normalized = normalizeBaseUrl(url);
        return normalized.isEmpty() ? DEFAULT_BASE_URL : normalized;
    }

    public static void setBaseUrl(Context context, String rawUrl) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_BASE_URL, normalizeBaseUrl(rawUrl)).apply();
    }

    /** Добавляет схему http:// при необходимости и убирает завершающие слеши. */
    public static String normalizeBaseUrl(String rawUrl) {
        if (rawUrl == null) {
            return "";
        }
        String url = rawUrl.trim();
        if (url.isEmpty()) {
            return "";
        }
        if (!url.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            url = "http://" + url;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    public static boolean isValidBaseUrl(String url) {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            return false;
        }
        String scheme = parsed.scheme();
        return ("http".equals(scheme) || "https".equals(scheme)) && !parsed.host().isEmpty();
    }
}
