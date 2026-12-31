package com.winlator.aidiag;

import android.content.Context;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.core.EnvVars;
import com.winlator.core.KeyValueSet;
import com.winlator.core.WineRegistryEditor;
import com.winlator.core.WineUtils;
import com.winlator.win32.WinVersions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * A single, whitelist-validated setting change. The model never edits files directly;
 * it can only propose these keys and values.
 */
public class AiChange {
    private static final Set<String> ALLOWED_BOX64_PRESETS = new HashSet<>(Arrays.asList(
            "STABILITY", "CONSERVATIVE", "INTERMEDIATE", "PERFORMANCE"));
    private static final Set<String> DENIED_ENV = new HashSet<>(Arrays.asList(
            "PATH", "LD_PRELOAD", "LD_LIBRARY_PATH", "HOME", "USER", "SHELL",
            "ANDROID_ROOT", "ANDROID_DATA", "ANDROID_ART_ROOT", "ANDROID_I18N_ROOT",
            "ANDROID_TZDATA_ROOT", "EXTERNAL_STORAGE", "PYTHONHOME", "PYTHONPATH"));

    public String key;
    public String rawValue;
    public String value;
    public String reason;
    public String label;
    public String oldDisplay;
    public String newDisplay;
    public boolean applicable;
    public String error;
    public int winVersionIndex = -1;

    public AiChange() {}

    public static class WinVersionInfo {
        public int index = -1;
        public String id = "";
        public String description = "";
        public String rawProductName = "";
    }

    public static WinVersionInfo readWinVersion(Container container) {
        WinVersionInfo info = new WinVersionInfo();
        String stored = container.getExtra("winVersion", "");
        if (!stored.isEmpty()) {
            for (WinVersions.WinVersion version : WinVersions.getWinVersions()) {
                if (version.version.equals(stored)) {
                    info.index = indexOf(version.version);
                    info.id = version.version;
                    info.description = version.description;
                    info.rawProductName = "Microsoft "+version.description;
                    return info;
                }
            }
        }
        File systemRegFile = new File(container.getRootDir(), ".wine/system.reg");
        if (!systemRegFile.isFile()) return info;
        try (WineRegistryEditor editor = new WineRegistryEditor(systemRegFile)) {
            info.rawProductName = editor.getStringValue(
                    "Software\\Microsoft\\Windows NT\\CurrentVersion", "ProductName", "");
        }
        catch (Exception e) {
            return info;
        }
        if (info.rawProductName.isEmpty()) return info;

        String product = info.rawProductName.replaceAll("(Microsoft )|( Pro)", "");
        WinVersions.WinVersion[] versions = WinVersions.getWinVersions();
        for (int i = 0; i < versions.length; i++) {
            if (versions[i].description.equalsIgnoreCase(product) || versions[i].description.equalsIgnoreCase(info.rawProductName)) {
                info.index = i;
                info.id = versions[i].version;
                info.description = versions[i].description;
                return info;
            }
        }
        info.description = product;
        return info;
    }

    public static ArrayList<AiChange> parse(Context context, Container container, JSONArray array) {
        ArrayList<AiChange> changes = new ArrayList<>();
        if (array == null) return changes;
        for (int i = 0; i < array.length() && i < 8; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String key = item.optString("key", "").trim();
            String value = item.optString("value", "").trim();
            String reason = item.optString("reason", "").trim();
            if (key.isEmpty()) continue;
            changes.add(validate(context, container, key, value, reason));
        }
        return changes;
    }

    public static AiChange validate(Context context, Container container, String key, String value, String reason) {
        AiChange change = new AiChange();
        change.key = key;
        change.rawValue = value;
        change.reason = reason;

        if (key.equals("winVersion")) {
            change.label = context.getString(R.string.ai_diag_label_win_version);
            WinVersionInfo current = readWinVersion(container);
            change.oldDisplay = current.description.isEmpty() ? context.getString(R.string.ai_diag_unknown_value) : current.description;
            WinVersions.WinVersion match = null;
            for (WinVersions.WinVersion version : WinVersions.getWinVersions()) {
                if (version.version.equalsIgnoreCase(value) || version.description.equalsIgnoreCase(value)) {
                    match = version;
                    break;
                }
            }
            if (match == null) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = match.version;
            change.newDisplay = match.description;
            change.winVersionIndex = indexOf(match.version);
            if (match.version.equals(current.id)) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("graphicsDriver")) {
            change.label = context.getString(R.string.ai_diag_label_graphics_driver);
            change.oldDisplay = container.getGraphicsDriver();
            String[] parts = value.toLowerCase(Locale.ROOT).split(",");
            if (parts.length != 2) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            String vulkan = parts[0].trim();
            String opengl = parts[1].trim();
            if (!GraphicsDrivers.isVulkanDriver(vulkan) || !GraphicsDrivers.isOpenGLDriver(opengl)) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = vulkan+","+opengl;
            change.newDisplay = GraphicsDrivers.getName(vulkan)+" + "+GraphicsDrivers.getName(opengl);
            if (change.value.equals(container.getGraphicsDriver())) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("dxwrapper")) {
            change.label = context.getString(R.string.ai_diag_label_dxwrapper);
            change.oldDisplay = container.getDXWrapper();
            if (!value.equals(DXWrappers.DXVK) && !value.equals(DXWrappers.WINED3D)) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = value;
            change.newDisplay = DXWrappers.getName(value);
            if (value.equals(container.getDXWrapper())) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("box64Preset")) {
            change.label = context.getString(R.string.ai_diag_label_box64_preset);
            String preset = value.toUpperCase(Locale.ROOT);
            change.oldDisplay = box64PresetName(context, container.getBox64Preset());
            if (!ALLOWED_BOX64_PRESETS.contains(preset)) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = preset;
            change.newDisplay = box64PresetName(context, preset);
            if (preset.equals(container.getBox64Preset())) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("screenSize")) {
            change.label = context.getString(R.string.ai_diag_label_screen_size);
            change.oldDisplay = container.getScreenSize();
            if (!value.matches("^[0-9]{3,4}x[0-9]{3,4}$")) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            String[] parts = value.split("x");
            int width;
            int height;
            try {
                width = Integer.parseInt(parts[0]);
                height = Integer.parseInt(parts[1]);
            }
            catch (NumberFormatException e) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            if (width < 320 || height < 160 || width > 3840 || height > 2160) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = width+"x"+height;
            change.newDisplay = change.value;
            if (change.value.equals(container.getScreenSize())) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("screenOrientation")) {
            change.label = context.getString(R.string.ai_diag_label_screen_orientation);
            change.oldDisplay = container.getScreenOrientation();
            if (!value.equals("landscape") && !value.equals("portrait")) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = value;
            change.newDisplay = value;
            if (value.equals(container.getScreenOrientation())) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.equals("swapResolution")) {
            change.label = context.getString(R.string.ai_diag_label_swap_resolution);
            change.oldDisplay = String.valueOf(container.isSwapResolution());
            if (!value.equals("true") && !value.equals("false")) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = value;
            change.newDisplay = value;
            if (value.equals(String.valueOf(container.isSwapResolution()))) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.startsWith("envVars.")) {
            String name = key.substring("envVars.".length()).trim();
            change.label = context.getString(R.string.ai_diag_label_env, name);
            EnvVars env = new EnvVars(container.getEnvVars());
            change.oldDisplay = env.has(name) ? env.get(name) : "-";
            if (!name.matches("^[A-Za-z_][A-Za-z0-9_]*$") || DENIED_ENV.contains(name) || name.startsWith("PROOT_") ||
                    value.isEmpty() || value.length() > 256 || value.matches(".*[\\s=\\u0000].*")) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = value;
            change.newDisplay = value;
            if (value.equals(env.get(name))) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        if (key.startsWith("wincomponents.")) {
            String name = key.substring("wincomponents.".length()).trim();
            change.label = context.getString(R.string.ai_diag_label_wincomponent, name);
            KeyValueSet current = new KeyValueSet(container.getWinComponents());
            change.oldDisplay = current.get(name, "-");
            KeyValueSet defaults = new KeyValueSet(Container.DEFAULT_WINCOMPONENTS);
            if (!name.matches("^[A-Za-z0-9_]+$") || (current.get(name, "") + defaults.get(name, "")).isEmpty()) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            if (!value.equals("0") && !value.equals("1")) {
                change.error = context.getString(R.string.ai_diag_invalid_change, key+"="+value);
                return change;
            }
            change.value = value;
            change.newDisplay = value;
            if (value.equals(current.get(name, ""))) {
                change.error = context.getString(R.string.ai_diag_same_value, change.label);
                return change;
            }
            change.applicable = true;
            return change;
        }

        change.label = key;
        change.error = context.getString(R.string.ai_diag_invalid_change, key);
        return change;
    }

    private static String box64PresetName(Context context, String id) {
        if (id == null) return "";
        switch (id) {
            case "STABILITY": return context.getString(R.string.stability);
            case "CONSERVATIVE": return context.getString(R.string.conservative);
            case "INTERMEDIATE": return context.getString(R.string.intermediate);
            case "PERFORMANCE": return context.getString(R.string.performance);
            default: return id;
        }
    }

    public static int indexOf(String versionId) {
        WinVersions.WinVersion[] versions = WinVersions.getWinVersions();
        for (int i = 0; i < versions.length; i++) {
            if (versions[i].version.equals(versionId)) return i;
        }
        return -1;
    }

    /** Applies the applicable changes and saves the container configuration. */
    public static int applyAll(Container container, ArrayList<AiChange> changes) throws Exception {
        int applied = 0;
        for (AiChange change : changes) {
            if (change == null || !change.applicable) continue;
            if (change.key.equals("winVersion")) {
                if (change.winVersionIndex < 0) throw new IllegalArgumentException("invalid Windows version index");
                WineUtils.setWinVersion(container, change.winVersionIndex);
            }
            else if (change.key.equals("graphicsDriver")) container.setGraphicsDriver(change.value);
            else if (change.key.equals("dxwrapper")) container.setDXWrapper(change.value);
            else if (change.key.equals("box64Preset")) container.setBox64Preset(change.value);
            else if (change.key.equals("screenSize")) container.setScreenSize(change.value);
            else if (change.key.equals("screenOrientation")) container.setScreenOrientation(change.value);
            else if (change.key.equals("swapResolution")) container.setSwapResolution(Boolean.parseBoolean(change.value));
            else if (change.key.startsWith("envVars.")) {
                String name = change.key.substring("envVars.".length());
                EnvVars env = new EnvVars(container.getEnvVars());
                env.put(name, change.value);
                container.setEnvVars(env.toString());
            }
            else if (change.key.startsWith("wincomponents.")) {
                String name = change.key.substring("wincomponents.".length());
                KeyValueSet components = new KeyValueSet(container.getWinComponents());
                components.put(name, change.value);
                container.setWinComponents(components.toString());
            }
            else {
                continue;
            }
            applied++;
        }
        container.saveData();
        return applied;
    }
}
