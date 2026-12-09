package ru.spinesmart.monitor;

import android.content.Context;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DeviceSelection {
    static final String ORIGINAL = "SpineSmart-C0C4";
    private static final String PREFERENCE = "device_name";
    private static final Pattern NAME = Pattern.compile("(?:SpineSmart-)?([0-9a-f]{4})", Pattern.CASE_INSENSITIVE);

    static String normalize(String input) {
        Matcher match = NAME.matcher(input.trim());
        return match.matches() ? "SpineSmart-" + match.group(1).toUpperCase(Locale.ROOT) : null;
    }

    static String get(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(PREFERENCE, ORIGINAL);
    }

    static void save(Context context, String name) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(PREFERENCE, name).apply();
    }
}
