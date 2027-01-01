package com.antigem.streamx;

import android.content.Context;
import android.content.SharedPreferences;

public final class Lang {
    private static final String PREFS = "streamx_prefs";
    private static final String KEY_LANG = "app_lang";
    private static volatile String current = "en";

    private Lang() {
    }

    public static void init(Context context) {
        if (context == null) {
            return;
        }
        try {
            SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String saved = sp.getString(KEY_LANG, "en");
            current = "hi".equalsIgnoreCase(saved) ? "hi" : "en";
        } catch (Throwable ignored) {
        }
    }

    public static String get(Context context) {
        if (context != null) {
            init(context);
        }
        return current;
    }

    public static String get() {
        return current;
    }

    public static void set(Context context, String code) {
        String normalized = "hi".equalsIgnoreCase(code) ? "hi" : "en";
        current = normalized;
        if (context != null) {
            try {
                context.getApplicationContext()
                        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_LANG, normalized)
                        .apply();
            } catch (Throwable ignored) {
            }
        }
    }

    public static boolean isHindi() {
        return "hi".equals(current);
    }

    public static boolean isHindi(Context context) {
        return "hi".equals(get(context));
    }

    public static String tr(String en, String hi) {
        return isHindi() ? hi : en;
    }

    public static String tr(Context context, String en, String hi) {
        return isHindi(context) ? hi : en;
    }
}
