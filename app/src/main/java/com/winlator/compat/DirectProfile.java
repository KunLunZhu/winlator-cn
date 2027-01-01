package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.core.FileUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;

/**
 * Per-executable compatibility profile for launches from the container file
 * manager ({@code exec_path}) that have no .desktop shortcut.
 *
 * The profile lives next to the container's other compatibility data and uses
 * the same key/value shape as a shortcut's [Extra Data] block, so the existing
 * launch overrides, startup recovery and capture logic can be shared.
 */
public final class DirectProfile {
    private static final String DIR = ".compat/direct";
    private static final HashMap<String, DirectProfile> CACHE = new HashMap<>();

    private final File file;
    private final String execPath;
    private final JSONObject data;

    private DirectProfile(File file, String execPath, JSONObject data) {
        this.file = file;
        this.execPath = execPath;
        this.data = data;
    }

    public static File getFile(Container container, String execPath) {
        String hash = sha1(execPath == null ? "" : execPath);
        return new File(container.getRootDir(), DIR+"/"+hash+".json");
    }

    public static synchronized DirectProfile load(Container container, String execPath) {
        if (container == null || execPath == null || execPath.isEmpty()) return null;
        File file = getFile(container, execPath);
        String key = file.getAbsolutePath();
        DirectProfile cached = CACHE.get(key);
        if (cached != null) return cached;
        if (!file.isFile()) return null;
        try {
            JSONObject data = new JSONObject(FileUtils.readString(file));
            DirectProfile profile = new DirectProfile(file, execPath, data);
            CACHE.put(key, profile);
            return profile;
        }
        catch (Exception e) {
            return null;
        }
    }

    public static synchronized DirectProfile loadOrCreate(Container container, String execPath) {
        DirectProfile profile = load(container, execPath);
        if (profile != null) return profile;
        if (container == null || execPath == null || execPath.isEmpty()) return null;
        File file = getFile(container, execPath);
        JSONObject data = new JSONObject();
        try {
            data.put("execPath", execPath);
        }
        catch (JSONException ignored) {}
        DirectProfile created = new DirectProfile(file, execPath, data);
        CACHE.put(file.getAbsolutePath(), created);
        return created;
    }

    public String getExecPath() {
        return execPath;
    }

    public String getExtra(String name, String fallback) {
        try {
            return data.has(name) ? data.getString(name) : fallback;
        }
        catch (JSONException e) {
            return fallback;
        }
    }

    public void putExtra(String name, String value) {
        try {
            if (value != null) data.put(name, value);
            else data.remove(name);
        }
        catch (JSONException ignored) {}
    }

    public void save() {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            data.put("execPath", execPath);
            FileUtils.writeString(file, data.toString(2));
        }
        catch (Exception ignored) {}
    }

    /** Values to merge below the Intent launch overrides. */
    public JSONObject toLaunchOverrides() {
        JSONObject copy = new JSONObject();
        Iterator<String> keys = data.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key.equals("execPath")) continue;
            try {
                copy.put(key, data.optString(key, ""));
            }
            catch (JSONException ignored) {}
        }
        return copy;
    }

    public JSONObject toJson() {
        return data;
    }

    private static String sha1(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
            return hex.toString();
        }
        catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
