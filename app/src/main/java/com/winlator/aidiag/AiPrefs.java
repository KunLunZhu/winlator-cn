package com.winlator.aidiag;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import java.net.URI;

public abstract class AiPrefs {
    public static final int MAX_ACTIONS = 3;

    private static final String PREF_BASE_URL = "ai_base_url";
    private static final String PREF_MODEL = "ai_model";

    public static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    public static String getBaseUrl(Context context) {
        return prefs(context).getString(PREF_BASE_URL, "").trim();
    }

    public static String getModel(Context context) {
        return prefs(context).getString(PREF_MODEL, "").trim();
    }

    public static void saveBaseUrlAndModel(Context context, String baseUrl, String model) {
        prefs(context).edit()
                .putString(PREF_BASE_URL, baseUrl == null ? "" : baseUrl.trim())
                .putString(PREF_MODEL, model == null ? "" : model.trim())
                .apply();
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length()-1);
        return value;
    }

    public static String normalizeEndpoint(String baseUrl) {
        String base = normalizeBaseUrl(baseUrl);
        if (base.isEmpty()) return "";
        if (base.endsWith("/chat/completions")) return base;
        try {
            URI uri = new URI(base);
            String path = uri.getPath();
            if (path == null || path.isEmpty() || path.equals("/")) return base+"/v1/chat/completions";
        }
        catch (Exception e) {
            return base+"/v1/chat/completions";
        }
        return base+"/chat/completions";
    }

    public static boolean isValidBaseUrl(String raw) {
        String value = normalizeBaseUrl(raw);
        if (value.isEmpty()) return false;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) return false;
            if (uri.getHost() == null || uri.getHost().isEmpty()) return false;
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    public static boolean isInsecureNonLocal(String raw) {
        try {
            URI uri = new URI(normalizeBaseUrl(raw));
            if (uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("http")) return false;
            String host = uri.getHost();
            if (host == null) return true;
            host = host.toLowerCase();
            return !(host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1") || host.startsWith("10.") ||
                    host.startsWith("192.168.") || host.startsWith("172.16.") || host.startsWith("172.17.") ||
                    host.startsWith("172.18.") || host.startsWith("172.19.") || host.startsWith("172.2") ||
                    host.startsWith("172.30.") || host.startsWith("172.31."));
        }
        catch (Exception e) {
            return true;
        }
    }

    public static boolean hasUsableKey(Context context) {
        if (!AiKeys.hasKey(context)) return false;
        try {
            String key = AiKeys.load(context);
            return key != null && !key.trim().isEmpty();
        }
        catch (Exception e) {
            return false;
        }
    }

    public static String loadApiKey(Context context) throws Exception {
        String key = AiKeys.load(context);
        return key != null ? key.trim() : "";
    }
}
