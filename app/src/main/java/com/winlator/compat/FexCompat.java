package com.winlator.compat;

import android.content.Context;
import android.util.Log;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.DefaultVersion;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineInfo;
import com.winlator.core.WineRegistryEditor;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

/**
 * FEX (WoW64 CPU emulator) support for ARM64EC Wine. The bundled FEX DLLs are
 * extracted into the container's system32 directory and a small set of FEXCore
 * environment variables can be selected per game.
 */
public abstract class FexCompat {
    public static final String TAG = "FexCompat";
    public static final String ASSET_DIR = "FEXCore";
    public static final String DEFAULT_VERSION = DefaultVersion.FEX;
    public static final String DLL_WOW64 = "libwow64fex.dll";
    public static final String DLL_ARM64EC = "libarm64ecfex.dll";

    public static boolean isArm64ec(WineInfo info) {
        if (info == null) return false;
        if ("arm64ec".equalsIgnoreCase(info.arch)) return true;
        if (info.path == null) return false;
        String lower = info.path.toLowerCase(Locale.ROOT);
        return lower.contains("arm64ec") || lower.contains("aarch64");
    }

    public static boolean isArm64ec(String wineVersion) {
        if (wineVersion == null) return false;
        String lower = wineVersion.toLowerCase(Locale.ROOT);
        return lower.contains("arm64ec");
    }

    public static String resolveVersion(Container container, LaunchArgs launchArgs, Shortcut shortcut) {
        String version = launchArgs != null ? launchArgs.getExtra("fexVersion", "") : "";
        if (version.isEmpty() && shortcut != null) version = shortcut.getExtra("fexVersion", "");
        if (version.isEmpty() && container != null) version = container.getExtra("fexVersion", "");
        if (version.isEmpty()) version = DEFAULT_VERSION;
        return version;
    }

    public static File getInstalledArchive(Context context, String version) {
        File dir = GeneralComponents.getComponentDir(GeneralComponents.Type.FEX, context);
        return new File(dir, "fex-"+version+".tzst");
    }

    public static boolean hasAsset(Context context, String version) {
        try {
            String[] files = context.getAssets().list(ASSET_DIR);
            if (files != null) {
                for (String file : files) {
                    if (file.equals("fex-"+version+".tzst")) return true;
                }
            }
        }
        catch (Exception ignored) {}
        return false;
    }

    public static boolean isAvailable(Context context, String version) {
        return getInstalledArchive(context, version).isFile() || hasAsset(context, version);
    }

    public static File getWineDir(Context context, WineInfo wineInfo) {
        RootFS rootFS = RootFS.find(context);
        if (wineInfo != null && wineInfo.path != null && !wineInfo.path.isEmpty()) {
            File dir = new File(wineInfo.path);
            if (!dir.isAbsolute()) dir = new File(rootFS.getRootDir(), wineInfo.path);
            return dir;
        }
        return new File(rootFS.getRootDir(), rootFS.getWinePath());
    }

    /** Extracts the FEX DLLs into the container prefix (drive_c/windows/system32). */
    public static boolean extract(Context context, Container container, String version, boolean force) {
        if (container == null || version == null || version.isEmpty()) return false;
        File windowsDir = new File(container.getRootDir(), ".wine/drive_c/windows");
        File system32 = new File(windowsDir, "system32");
        File wow = new File(system32, DLL_WOW64);
        File arm = new File(system32, DLL_ARM64EC);
        File marker = new File(windowsDir, ".winlator-fex");

        File installed = getInstalledArchive(context, version);
        if (!force && marker.isFile() && wow.isFile() && arm.isFile() &&
                version.equals(FileUtils.readString(marker).trim())) {
            return true;
        }

        boolean success;
        if (installed.isFile()) {
            success = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, installed, windowsDir);
        }
        else if (hasAsset(context, version)) {
            success = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context,
                    ASSET_DIR+"/fex-"+version+".tzst", windowsDir);
        }
        else {
            Log.w(TAG, "FEX "+version+" archive not found");
            return false;
        }

        if (!success || !wow.isFile() || !arm.isFile()) {
            Log.w(TAG, "FEX "+version+" extraction failed");
            return false;
        }
        FileUtils.writeString(marker, version+"\n");
        Log.i(TAG, "Extracted FEX "+version+" to "+system32.getAbsolutePath());
        return true;
    }

    /**
     * Some ARM64EC Wine builds have the old Winlator/imagefs paths compiled in for
     * nls/certificate data. Point them at the currently selected Wine installation.
     */
    public static void ensureWineData(Context context, WineInfo wineInfo) {
        RootFS rootFS = RootFS.find(context);
        File rootDir = rootFS.getRootDir();
        File wineDir = getWineDir(context, wineInfo);
        File nls = new File(wineDir, "share/wine/nls");
        if (nls.isDirectory()) {
            String[][] links = {
                    {"usr/share/wine/nls", nls.getAbsolutePath()},
                    {"share/wine/nls", nls.getAbsolutePath()}
            };
            for (String[] link : links) {
                File target = new File(rootDir, link[0]);
                if (target.exists() || FileUtils.isSymlink(target)) continue;
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                FileUtils.symlink(link[1], target.getAbsolutePath());
            }
        }
        File caCert = new File(rootDir, "etc/ca-certificates/cacert.pem");
        if (!caCert.exists()) {
            File source = new File(rootDir, "etc/ssl/certs/ca-certificates.crt");
            if (source.isFile()) {
                File parent = caCert.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                FileUtils.copy(source, caCert);
            }
        }
    }

    /** Makes sure the WoW64 CPU emulator keys point at the FEX DLLs. */
    public static void ensureWow64Registry(Container container) {
        if (container == null) return;
        File systemReg = new File(container.getRootDir(), ".wine/system.reg");
        if (!systemReg.isFile()) return;
        try (WineRegistryEditor registryEditor = new WineRegistryEditor(systemReg)) {
            boolean changed = false;
            String x86 = registryEditor.getStringValue("Software\\Microsoft\\Wow64\\x86", (String) null);
            if (!DLL_WOW64.equals(x86)) {
                registryEditor.setStringValue("Software\\Microsoft\\Wow64\\x86", (String) null, DLL_WOW64);
                changed = true;
            }
            String amd64 = registryEditor.getStringValue("Software\\Microsoft\\Wow64\\amd64", (String) null);
            if (!DLL_ARM64EC.equals(amd64)) {
                registryEditor.setStringValue("Software\\Microsoft\\Wow64\\amd64", (String) null, DLL_ARM64EC);
                changed = true;
            }
            if (changed) Log.i(TAG, "Updated WoW64 FEX registry keys");
        }
        catch (Exception e) {
            Log.w(TAG, "Could not update WoW64 registry: "+e.getMessage());
        }
    }

    /** Non-mutating checks shown before the guest starts. */
    public static ArrayList<String> check(Context context, Container container, WineInfo wineInfo, String version) {
        ArrayList<String> warnings = new ArrayList<>();
        if (!isArm64ec(wineInfo)) return warnings;

        if (!isAvailable(context, version)) {
            warnings.add(context.getString(R.string.fex_missing_archive, version));
            return warnings;
        }

        File wineDir = getWineDir(context, wineInfo);
        boolean hasWow64 = new File(wineDir, "lib/wine/aarch64-windows/wow64.dll").isFile() ||
                new File(wineDir, "lib/wow64/wow64.dll").isFile() ||
                new File(wineDir, "lib/wine/aarch64-windows/ntdll.dll").isFile();
        if (!hasWow64) {
            warnings.add(context.getString(R.string.fex_wine_unsupported));
        }

        return warnings;
    }

    public static String prepare(Context context, Container container, LaunchArgs launchArgs, Shortcut shortcut, WineInfo wineInfo) {
        if (!isArm64ec(wineInfo)) return null;
        String version = resolveVersion(container, launchArgs, shortcut);
        ensureWineData(context, wineInfo);
        ensureWow64Registry(container);
        if (!isAvailable(context, version)) {
            String message = context.getString(R.string.fex_missing_archive, version);
            Log.w(TAG, message);
            return message;
        }
        if (!extract(context, container, version, false)) {
            String message = context.getString(R.string.fex_extract_failed);
            Log.w(TAG, message);
            return message;
        }
        Log.i(TAG, "ARM64EC Wine ready with FEX "+version+" ("+wineInfo.identifier()+")");
        return null;
    }
}
