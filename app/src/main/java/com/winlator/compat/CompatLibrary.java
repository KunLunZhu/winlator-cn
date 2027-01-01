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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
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
            Profile profile = parseProfile(json, bundled);
            if (profile == null) continue;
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

    private static Profile parseProfile(JSONObject json, boolean bundled) {
        Profile profile = new Profile();
        profile.id = json.optString("id", "");
        if (profile.id.isEmpty()) return null;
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
        return profile;
    }

    private static File getUserProfileFile(Context context) {
        return new File(context.getFilesDir(), "compat/profiles.json");
    }

    private static JSONObject loadUserProfileRoot(Context context) {
        File file = getUserProfileFile(context);
        if (file.isFile()) {
            try {
                JSONObject root = new JSONObject(FileUtils.readString(file));
                if (root.has("profiles")) return root;
            }
            catch (Exception ignored) {}
        }
        JSONObject root = new JSONObject();
        try {
            root.put("profiles", new JSONArray());
        }
        catch (JSONException ignored) {}
        return root;
    }

    private static void saveUserProfileRoot(Context context, JSONObject root) throws JSONException {
        root.put("format", FORMAT+"-library");
        root.put("version", 1);
        File file = getUserProfileFile(context);
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        FileUtils.writeString(file, root.toString(2));
    }

    public static ArrayList<Profile> loadUserProfiles(Context context) {
        ArrayList<Profile> result = new ArrayList<>();
        JSONArray array = loadUserProfileRoot(context).optJSONArray("profiles");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) continue;
            Profile profile = parseProfile(json, false);
            if (profile == null) continue;
            boolean duplicate = false;
            for (Profile existing : result) {
                if (existing.id.equals(profile.id)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) result.add(profile);
        }
        return result;
    }

    public static class ImportResult {
        public int added;
        public int updated;
        public int droppedSettings;
        public String error;
        public final ArrayList<String> titles = new ArrayList<>();
        public final ArrayList<Profile> profiles = new ArrayList<>();

        public int total() {
            return added+updated;
        }
    }

    public static ImportResult importFromUri(Context context, Uri uri) {
        ImportResult result = new ImportResult();
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) {
                result.error = context.getString(R.string.compat_import_invalid);
                return result;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read, total = 0;
            while ((read = input.read(buffer)) > 0) {
                total += read;
                if (total > 1024*1024) {
                    result.error = context.getString(R.string.compat_import_invalid);
                    return result;
                }
                out.write(buffer, 0, read);
            }
            return importJson(context, new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
        catch (Exception e) {
            result.error = context.getString(R.string.compat_import_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return result;
        }
    }

    public static ImportResult importJson(Context context, String text) {
        ImportResult result = new ImportResult();
        JSONObject root;
        try {
            root = new JSONObject(text);
        }
        catch (JSONException e) {
            result.error = context.getString(R.string.compat_import_invalid);
            return result;
        }

        JSONArray input = root.optJSONArray("profiles");
        if (input == null) {
            if (!FORMAT.equals(root.optString("format")) && !root.has("overrides")) {
                result.error = context.getString(R.string.compat_import_invalid);
                return result;
            }
            try {
                input = new JSONArray().put(convertExportedProfile(root));
            }
            catch (JSONException e) {
                result.error = context.getString(R.string.compat_import_invalid);
                return result;
            }
        }
        if (input.length() == 0) {
            result.error = context.getString(R.string.compat_import_none);
            return result;
        }

        HashSet<String> bundledIds = new HashSet<>();
        for (Profile profile : loadProfiles(context)) {
            if (profile.bundled) bundledIds.add(profile.id);
        }

        JSONObject userRoot = loadUserProfileRoot(context);
        JSONArray existing = userRoot.optJSONArray("profiles");
        try {
            if (existing == null) {
                existing = new JSONArray();
                userRoot.put("profiles", existing);
            }
            for (int i = 0; i < input.length(); i++) {
                JSONObject source = input.optJSONObject(i);
                if (source == null) continue;
                JSONObject profile = sanitizeImportedProfile(context, source, result);
                if (profile == null) continue;
                String id = profile.getString("id");
                if (bundledIds.contains(id)) {
                    id = uniqueProfileId("user-"+id, existing, bundledIds);
                    profile.put("id", id);
                }
                int replaceIndex = indexOfProfile(existing, id);
                if (replaceIndex >= 0) {
                    existing.put(replaceIndex, profile);
                    result.updated++;
                }
                else {
                    existing.put(profile);
                    result.added++;
                }
                result.titles.add(profile.optString("title", id));
                Profile parsed = parseProfile(profile, false);
                if (parsed != null) result.profiles.add(parsed);
            }
            if (result.added+result.updated > 0) saveUserProfileRoot(context, userRoot);
            else if (result.error == null) result.error = context.getString(R.string.compat_import_none);
        }
        catch (JSONException e) {
            result.error = context.getString(R.string.compat_import_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return result;
    }

    private static JSONObject convertExportedProfile(JSONObject root) throws JSONException {
        JSONObject out = new JSONObject();
        JSONObject engine = root.optJSONObject("engine");
        String name = root.optString("name", "").trim();
        String engineId = engine != null ? engine.optString("engine", engine.optString("id", "")) : "";
        String title = !name.isEmpty() ? name : (engine != null ? engine.optString("engineName", engineId) : engineId);
        if (title.isEmpty()) title = "Imported profile";
        out.put("title", title);
        out.put("description", root.optString("description", "Imported compatibility profile"));
        String baseId = sanitizeId(root.optString("id", ""));
        if (baseId.isEmpty()) baseId = sanitizeId(title);
        if (baseId.isEmpty()) baseId = "profile-"+Long.toHexString(System.currentTimeMillis());
        out.put("id", "user-"+baseId);
        if (!engineId.isEmpty()) out.put("engines", new JSONArray().put(engineId));
        if (engine != null) {
            String exeName = engine.optString("exeName", "");
            if (!exeName.isEmpty()) out.put("exeNames", new JSONArray().put(exeName));
            String sha256 = engine.optString("exeSha256", "");
            if (!sha256.isEmpty()) out.put("sha256", new JSONArray().put(sha256));
            String quickHash = engine.optString("quickHash", "");
            if (!quickHash.isEmpty()) out.put("quickHash", new JSONArray().put(quickHash));
        }
        JSONObject overrides = root.optJSONObject("overrides");
        if (overrides != null) out.put("overrides", overrides);
        out.put("prompt", root.optBoolean("prompt", true));
        return out;
    }

    private static JSONObject sanitizeImportedProfile(Context context, JSONObject json, ImportResult result) {
        try {
            String title = cleanString(json.optString("title", ""), 120);
            String id = sanitizeId(json.optString("id", ""));
            if (id.isEmpty()) id = sanitizeId(title);
            if (id.isEmpty()) id = "profile-"+Long.toHexString(System.currentTimeMillis());
            if (title.isEmpty()) title = id;
            JSONObject out = new JSONObject();
            out.put("id", id);
            out.put("title", title);
            out.put("description", cleanString(json.optString("description", ""), 1000));
            copyStringArray(json, "engines", out, 32, 128, false);
            copyStringArray(json, "exeNames", out, 32, 256, true);
            copyStringArray(json, "sha256", out, 32, 64, true);
            copyStringArray(json, "quickHash", out, 32, 64, true);
            copyStringArray(json, "hints", out, 32, 300, false);
            out.put("prompt", json.optBoolean("prompt", true));
            JSONObject overrides = json.optJSONObject("overrides");
            if (overrides != null) {
                if (overrides.toString().length() > 16384) {
                    result.droppedSettings++;
                }
                else {
                    LaunchArgs.ValidationResult validation = LaunchArgs.validate(context, overrides.toString());
                    result.droppedSettings += validation.warnings.size()+validation.errors.size();
                    out.put("overrides", validation.overrides);
                }
            }
            return out;
        }
        catch (JSONException e) {
            result.droppedSettings++;
            return null;
        }
    }

    private static void copyStringArray(JSONObject source, String key, JSONObject dest,
                                        int maxItems, int maxLength, boolean lowerCase) throws JSONException {
        JSONArray input = source.optJSONArray(key);
        if (input == null) return;
        JSONArray output = new JSONArray();
        for (int i = 0; i < input.length() && output.length() < maxItems; i++) {
            String value = cleanString(input.optString(i, ""), maxLength);
            if (value.isEmpty()) continue;
            output.put(lowerCase ? value.toLowerCase(Locale.ROOT) : value);
        }
        if (output.length() > 0) dest.put(key, output);
    }

    private static String cleanString(String value, int maxLength) {
        if (value == null) return "";
        value = value.replace('\0', ' ').trim();
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private static String sanitizeId(String value) {
        if (value == null) return "";
        value = value.trim().replaceAll("[^A-Za-z0-9._-]", "-")
                .replaceAll("-{2,}", "-").replaceAll("^-+", "").replaceAll("-+$", "");
        return value.length() > 48 ? value.substring(0, 48) : value;
    }

    private static int indexOfProfile(JSONArray profiles, String id) {
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && id.equals(profile.optString("id", ""))) return i;
        }
        return -1;
    }

    private static String uniqueProfileId(String base, JSONArray existing, HashSet<String> bundledIds) {
        String candidate = base;
        int suffix = 2;
        while (bundledIds.contains(candidate) || indexOfProfile(existing, candidate) >= 0) {
            candidate = base+"-"+suffix++;
        }
        return candidate;
    }

    public static boolean removeUserProfile(Context context, String id) {
        if (id == null || id.isEmpty()) return false;
        JSONObject root = loadUserProfileRoot(context);
        JSONArray array = root.optJSONArray("profiles");
        if (array == null) return false;
        JSONArray remaining = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < array.length(); i++) {
            JSONObject profile = array.optJSONObject(i);
            if (profile != null && id.equals(profile.optString("id", ""))) removed = true;
            else if (profile != null) remaining.put(profile);
        }
        if (!removed) return false;
        try {
            root.put("profiles", remaining);
            saveUserProfileRoot(context, root);
            return true;
        }
        catch (JSONException e) {
            return false;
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
                    "box64Preset", "lcAll", "kirikiri", "box64Dynacache", "workDir",
                    "fexVersion", "fexPreset", "copyDrives"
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
            putIfNotEmpty(overrides, "copyDrives", target.getExtra("copyDrives", container.getExtra("copyDrives", "")));
            putIfNotEmpty(overrides, "fexVersion", target.getExtra("fexVersion", container.getExtra("fexVersion", "")));
            putIfNotEmpty(overrides, "fexPreset", target.getExtra("fexPreset", container.getExtra("fexPreset", "")));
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
