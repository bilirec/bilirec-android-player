package io.github.bilirec.localplayer;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared player copy, selected independently of the device language. */
final class ReplayLocale {
    private static final String PREFS = "app_ui";
    private static final String LANGUAGE = "language";
    private static final Pattern SLOT = Pattern.compile("\\{(\\d+)\\}");
    private static volatile Map<String, String[]> catalog;
    private static volatile int selected;

    private ReplayLocale() {}

    static void init(Context context) {
        String system = Build.VERSION.SDK_INT >= 24
                ? context.getResources().getConfiguration().getLocales().get(0).toLanguageTag()
                : context.getResources().getConfiguration().locale.toLanguageTag();
        selected = index(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LANGUAGE, system));
        if (catalog == null) load(context);
    }

    static void set(Context context, String tag) {
        if (!"zh-CN".equals(tag) && !"zh-HK".equals(tag) && !"en".equals(tag) && !"ja".equals(tag)) return;
        selected = index(tag);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(LANGUAGE, tag).apply();
    }

    private static int index(String tag) {
        if (tag == null) return 2;
        String value = tag.toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("zh")) return value.matches(".*(?:hant|hk|mo|tw).*") ? 1 : 0;
        return value.startsWith("ja") ? 3 : 2;
    }

    private static synchronized void load(Context context) {
        if (catalog != null) return;
        Map<String, String[]> loaded = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("i18n-catalog.js"), StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                String[] row = line.split("\\|", -1);
                if (row.length != 4) continue;
                for (int i = 0; i < row.length; i++) row[i] = row[i].replace("\\n", "\n");
                loaded.put(row[0], row);
            }
        } catch (IOException error) {
            android.util.Log.w("ReplayLocale", "Unable to read player strings", error);
        }
        catalog = loaded;
    }

    static String text(String source) {
        Map<String, String[]> entries = catalog;
        if (source == null || entries == null || selected == 0) return source;
        String[] row = entries.get(source);
        return row == null ? source : row[selected];
    }

    static String format(String source, Object... arguments) {
        return fill(text(source), arguments);
    }

    static String fill(String source, Object... arguments) {
        Matcher matcher = SLOT.matcher(source);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            String value = index < arguments.length ? String.valueOf(arguments[index]) : "";
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        return matcher.appendTail(result).toString();
    }
}
