package com.winlator.compat;

import android.content.Context;
import android.util.Log;

import com.winlator.container.Container;
import com.winlator.core.FileUtils;
import com.winlator.core.KeyValueSet;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** Installs/removes one Windows component inside a container's wineprefix. */
public abstract class ComponentInstaller {
    private static final String TAG = "ComponentInstaller";

    public static String setEnabled(String wincomponents, String identifier, boolean enabled) {
        KeyValueSet set = new KeyValueSet(Container.normalizeWinComponents(wincomponents));
        set.put(identifier, enabled ? "1" : "0");
        return set.toString();
    }

    public static boolean isEnabled(String wincomponents, String identifier) {
        return new KeyValueSet(Container.normalizeWinComponents(wincomponents)).get(identifier, "0").equals("1");
    }

    public static boolean verify(Context context, String identifier) {
        JSONObject meta = WinComponents.getMeta(context, identifier);
        String expected = meta.optString("sha256", "");
        if (expected.isEmpty()) return true;
        WinComponents.Source source = WinComponents.getSource(context, identifier);
        if (source == null) return false;
        String actual = WinComponents.sha256(source, context);
        boolean ok = expected.equalsIgnoreCase(actual);
        if (!ok) Log.w(TAG, "checksum mismatch for "+identifier+": "+actual);
        return ok;
    }

    public static File getDestination(Context context, Container container, JSONObject meta) {
        File driveC = new File(container.getRootDir(), ".wine/drive_c");
        String destination = WinComponents.getDestination(meta);
        if (destination.equals("drive_c")) return driveC;
        if (destination.equals("rootfs")) return new File(context.getFilesDir(), "rootfs");
        return new File(driveC, "windows");
    }

    /** True when the files described by the component metadata exist. */
    public static boolean isInstalled(Context context, Container container, String identifier) {
        JSONObject meta = WinComponents.getMeta(context, identifier);
        File destination = getDestination(context, container, meta);
        JSONArray files = meta.optJSONArray("files");
        if (files != null && files.length() > 0) {
            for (int i = 0; i < files.length(); i++) {
                String path = files.optString(i, "");
                if (path.isEmpty() || !new File(destination, path).isFile()) return false;
            }
            return true;
        }
        JSONArray directories = meta.optJSONArray("directories");
        if (directories != null && directories.length() > 0) {
            for (int i = 0; i < directories.length(); i++) {
                String path = directories.optString(i, "");
                if (path.isEmpty() || !new File(destination, path).isDirectory()) return false;
            }
            return true;
        }
        JSONArray dlnames = meta.optJSONArray("dlnames");
        if (dlnames != null && dlnames.length() > 0) {
            for (int i = 0; i < dlnames.length(); i++) {
                String name = dlnames.optString(i, "");
                if (name.isEmpty()) continue;
                if (!name.endsWith(".exe")) name += ".dll";
                if (!new File(destination, "system32/"+name).exists() &&
                        !new File(destination, "syswow64/"+name).exists()) return false;
            }
            return true;
        }
        return false;
    }

    public static boolean install(Context context, Container container, String identifier) {
        JSONObject meta = WinComponents.getMeta(context, identifier);
        WinComponents.Source source = WinComponents.getSource(context, identifier);
        if (source == null) return false;
        String expected = meta.optString("sha256", "");
        if (!expected.isEmpty() && !expected.equalsIgnoreCase(WinComponents.sha256(source, context))) {
            Log.w(TAG, "refusing to install "+identifier+": checksum mismatch");
            return false;
        }
        File destination = getDestination(context, container, meta);
        if (!destination.isDirectory() && !destination.mkdirs()) return false;
        boolean ok = source.asset
                ? TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, source.assetPath, destination)
                : TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, source.file, destination);
        if (ok && identifier.equals("fonts")) {
            WineUtils.registerBundledFonts(new File(container.getRootDir(), ".wine/system.reg"), true);
        }
        return ok;
    }

    public static void remove(Context context, Container container, String identifier) {
        JSONObject meta = WinComponents.getMeta(context, identifier);
        File destination = getDestination(context, container, meta);
        JSONArray files = meta.optJSONArray("files");
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                String path = files.optString(i, "");
                if (path.isEmpty() || path.contains("..")) continue;
                FileUtils.delete(new File(destination, path));
            }
        }
        JSONArray directories = meta.optJSONArray("directories");
        if (directories != null) {
            for (int i = 0; i < directories.length(); i++) {
                String path = directories.optString(i, "");
                if (path.isEmpty() || path.contains("..")) continue;
                FileUtils.delete(new File(destination, path));
            }
        }
        if (identifier.equals("fonts")) {
            WineUtils.registerBundledFonts(new File(container.getRootDir(), ".wine/system.reg"), false);
        }
    }
}
