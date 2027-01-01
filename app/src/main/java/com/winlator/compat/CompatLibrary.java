package com.winlator.compat;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.content.FileProvider;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.container.DXWrappers;
import com.winlator.container.LaunchArgs;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.WineUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Local, shareable compatibility profile library. Bundled profiles describe
 * known engines and failure patterns and can carry validated launch overrides.
 * User profiles can be added in files/compat/profiles.json.
 */
public abstract class CompatLibrary {
    public static final String FORMAT = "winlatorcn-compat-profile";

    public static class Profile {
        public String id = "";
        public String title = "";
        public String description = "";
        public final ArrayList<String> engines = new ArrayList<>();
        public final ArrayList<String> exeNames = new ArrayList<>();
        public final ArrayList<String> sha256 = new ArrayList<>();
        public final ArrayList<String> quickHash = new ArrayList<>();
        public final ArrayList<String> hints = new ArrayList<>();
        public JSONObject overrides = new JSONObject();
        public boolean prompt = false;
        public boolean bundled = true;

        public boolean matches(EngineDetector.Info info) {
            if (info == null) return false;
            if (!info.id.isEmpty() && engines.contains(info.id)) return true;
            if (!info.exeName.isEmpty() && exeNames.contains(info.exeName.toLowerCase(Locale.ROOT))) return true;
            if (!info.exeSha256.isEmpty() && sha256.contains(info.exeSha256.toLowerCase(Locale.ROOT))) return true;
            return !info.quickHash.isEmpty() && quickHash.contains(info.quickHash.toLowerCase(Locale.ROOT));
        }

        public boolean hasOverrides() {
            return overrides != null && overrides.length() > 0;
        }
    }

    public static ArrayList<Profile> loadProfiles(Context context) {
        ArrayList<Profile> profiles = new ArrayList<>();
        try {
            InputStream input = context.getResources().openRawResource(R.raw.compat_library);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) out.write(buffer, 0, read);
            input.close();
            parseProfiles(new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)), profiles, true);
        }
        catch (Exception ignored) {}

        File userFile = new File(context.getFilesDir(), "compat/profiles.json");
        if (userFile.isFile()) {
            try {
                parseProfiles(new JSONObject(FileUtils.readString(userFile)), profiles, false);
            }
            catch (Exception ignored) {}
        }
        return profiles;
    }

    private static void parseProfiles(JSONObject root, ArrayList<Profile> out, boolean bundled) {
        JSONArray array = root.optJSONArray("profiles");
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) continue;
            Profile profile = new Profile();
            profile.id = json.optString("id", "");
            if (profile.id.isEmpty()) continue;
            profile.title = json.optString("title", profile.id);
            profile.description = json.optString("description", "");
            profile.bundled = bundled;
            profile.prompt = json.optBoolean("prompt", false);
            readStrings(json, "engines", profile.engines);
            readStrings(json, "exeNames", profile.exeNames);
            readStrings(json, "sha256", profile.sha256);
            readStrings(json, "quickHash", profile.quickHash);
            readStrings(json, "hints", profile.hints);
            JSONObject overrides = json.optJSONObject("overrides");
            if (overrides != null) profile.overrides = overrides;
            boolean duplicate = false;
            for (Profile existing : out) {
                if (existing.id.equals(profile.id)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) out.add(profile);
        }
    }

    private static void readStrings(JSONObject json, String key, ArrayList<String> out) {
        JSONArray array = json.optJSONArray(key);
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "");
            if (!value.isEmpty()) out.add(key.equals("exeNames") || key.equals("sha256") || key.equals("quickHash") ? value.toLowerCase(Locale.ROOT) : value);
        }
    }

    public static ArrayList<Profile> findMatches(Context context, EngineDetector.Info info) {
        ArrayList<Profile> matches = new ArrayList<>();
        if (info == null) return matches;
        for (Profile profile : loadProfiles(context)) {
            if (profile.matches(info)) matches.add(profile);
        }
        return matches;
    }

    public static Profile firstPromptMatch(Context context, EngineDetector.Info info) {
        for (Profile profile : findMatches(context, info)) {
            if (profile.prompt) return profile;
        }
        return null;
    }

    public static Profile findById(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Profile profile : loadProfiles(context)) {
            if (profile.id.equals(id)) return profile;
        }
        return null;
    }

    public static String describePrompt(Context context, Profile profile) {
        StringBuilder builder = new StringBuilder();
        if (profile.description != null && !profile.description.isEmpty()) builder.append(profile.description);
        if (profile.hasOverrides()) {
            if (builder.length() > 0) builder.append("\n\n");
            builder.append(context.getString(R.string.compat_overrides_header)).append('\n');
            String[] keys = new String[]{
                    "winVersion", "wineVersion", "graphicsDriver", "dxwrapper", "graphicsCompat",
                    "box64Preset", "lcAll", "kirikiri", "box64Dynacache", "workDir"
            };
            for (String key : keys) {
                if (!profile.overrides.has(key)) continue;
                builder.append("• ").append(key).append(" = ").append(profile.overrides.optString(key, "")).append('\n');
            }
        }
        if (!profile.hints.isEmpty()) {
            if (builder.length() > 0) builder.append('\n');
            for (String hint : profile.hints) builder.append("• ").append(hint).append('\n');
        }
        return builder.toString().trim();
    }

    /** Validates and writes the profile's overrides to the target. Returns applied count. */
    public static int applyOverrides(Context context, Profile profile, ProfileTarget target) throws JSONException {
        if (profile == null || target == null || !profile.hasOverrides()) return 0;
        LaunchArgs.ValidationResult result = LaunchArgs.validate(context, profile.overrides.toString());
        int count = 0;
        java.util.Iterator<String> keys = result.overrides.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            String value = result.overrides.optString(key, "");
            target.putExtra(key, value);
            count++;
        }
        target.putExtra("compatProfileId", profile.id);
        target.save();
        return count;
    }

    public static void markHandled(ProfileTarget target, String id) {
        if (target == null || id == null) return;
        target.putExtra("compatHinted", id);
        target.save();
    }

    public static JSONObject buildExportJson(Context context, Container container, ProfileTarget target, EngineDetector.Info engine) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("format", FORMAT);
        json.put("version", 1);
        json.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()));
        json.put("name", target != null ? target.getName() : "");
        if (engine != null) json.put("engine", engine.toJson());
        JSONObject overrides = new JSONObject();
        if (target != null && container != null) {
            putIfNotEmpty(overrides, "screenSize", target.getExtra("screenSize", container.getScreenSize()));
            putIfNotEmpty(overrides, "screenOrientation", target.getExtra("screenOrientation", container.getScreenOrientation()));
            putIfNotEmpty(overrides, "swapResolution", target.getExtra("swapResolution", String.valueOf(container.isSwapResolution())));
            putIfNotEmpty(overrides, "graphicsDriver", target.getExtra("graphicsDriver", container.getGraphicsDriver()));
            putIfNotEmpty(overrides, "graphicsDriverConfig", target.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig()));
            putIfNotEmpty(overrides, "dxwrapper", target.getExtra("dxwrapper", container.getDXWrapper()));
            putIfNotEmpty(overrides, "dxwrapperConfig", target.getExtra("dxwrapperConfig", container.getDXWrapperConfig()));
            putIfNotEmpty(overrides, "audioDriver", target.getExtra("audioDriver", container.getAudioDriver()));
            putIfNotEmpty(overrides, "audioDriverConfig", target.getExtra("audioDriverConfig", container.getAudioDriverConfig()));
            putIfNotEmpty(overrides, "wincomponents", target.getExtra("wincomponents", container.getWinComponents()));
            putIfNotEmpty(overrides, "envVars", target.getExtra("envVars", container.getEnvVars()));
            putIfNotEmpty(overrides, "box64Version", target.getExtra("box64Version", container.getBox64Version()));
            putIfNotEmpty(overrides, "box64Preset", target.getExtra("box64Preset", container.getBox64Preset()));
            putIfNotEmpty(overrides, "winVersion", target.getExtra("winVersion", WineUtils.getWinVersionId(container)));
            putIfNotEmpty(overrides, "wineVersion", target.getExtra("wineVersion", container.getWineVersion()));
            putIfNotEmpty(overrides, "workDir", target.getExtra("workDir", ""));
            putIfNotEmpty(overrides, "lcAll", target.getExtra("lcAll", ""));
            putIfNotEmpty(overrides, "tz", target.getExtra("tz", ""));
            putIfNotEmpty(overrides, "drives", target.getExtra("drives", container.getDrives()));
            putIfNotEmpty(overrides, "kirikiri", target.getExtra("kirikiri", ""));
            putIfNotEmpty(overrides, "seresCf", target.getExtra("seresCf", ""));
            putIfNotEmpty(overrides, "graphicsCompat", target.getExtra("graphicsCompat", ""));
            putIfNotEmpty(overrides, "box64Dynacache", target.getExtra("box64Dynacache", ""));
            putIfNotEmpty(overrides, "cpuList", target.getExtra("cpuList", ""));
            putIfNotEmpty(overrides, "cpuListWoW64", target.getExtra("cpuListWoW64", ""));
            putIfNotEmpty(overrides, "execArgs", target.getExtra("execArgs", ""));
            putIfNotEmpty(overrides, "controlsProfile", target.getExtra("controlsProfile",
                    container.getExtra("controlsProfile", "")));
        }
        json.put("overrides", overrides);
        return json;
    }

    private static void putIfNotEmpty(JSONObject json, String key, String value) throws JSONException {
        if (value != null && !value.isEmpty()) json.put(key, value);
    }

    public static File exportAndShare(Context context, Container container, ProfileTarget target, EngineDetector.Info engine) {
        try {
            File dir = new File(context.getFilesDir(), "compat-exports");
            if (!dir.isDirectory()) dir.mkdirs();
            String safeName = (target != null ? target.getName() : "profile").replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]", "_");
            if (safeName.length() > 48) safeName = safeName.substring(0, 48);
            File file = new File(dir, safeName+"-"+System.currentTimeMillis()+".json");
            JSONObject json = buildExportJson(context, container, target, engine);
            FileUtils.writeString(file, json.toString(2));
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName()+".FileProvider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.compat_export_share_title)));
            return file;
        }
        catch (Exception e) {
            AppUtils.showToast(context, context.getString(R.string.compat_export_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            return null;
        }
    }
}
