package com.winlator.compat;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.winlator.box64.Box64Preset;
import com.winlator.container.Container;
import com.winlator.container.DXWrappers;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.CPUStatus;
import com.winlator.core.KeyValueSet;

import java.io.File;
import java.util.ArrayList;

/**
 * Coordinates per-game compatibility preparation that happens before the guest
 * starts: engine detection, KiriKiri handling, ASCII path aliases, automatic
 * locale selection and quick graphics modes.
 */
public abstract class GameCompat {
    private static final String TAG = "GameCompat";

    public static class Result {
        public String execPath;
        public EngineDetector.Info engine = new EngineDetector.Info();
        public ArrayList<CompatLibrary.Profile> matches = new ArrayList<>();
        public CompatLibrary.Profile promptProfile;
        public final ArrayList<String> warnings = new ArrayList<>();
    }

    public static Result prepare(Context context, Container container, Shortcut shortcut, LaunchArgs launchArgs, String directExecPath) {
        Result result = new Result();
        if (context == null || container == null || launchArgs == null) return result;

        String originalPath = shortcut != null ? shortcut.path : directExecPath;
        result.engine = EngineDetector.detect(container, originalPath);
        Log.i(TAG, "engine="+result.engine.id+" name="+result.engine.name+" locale="+result.engine.localeHint+
                " nonAscii="+result.engine.nonAsciiPath+" longPath="+result.engine.longPath);

        boolean linkPath = shortcut != null ? shortcut.isLinkPath() :
                (originalPath != null && (originalPath.endsWith(".lnk") || originalPath.contains("://")));

        String mapped = null;
        if (originalPath != null && !originalPath.isEmpty() && !linkPath) {
            mapped = KiriKiriCompat.prepareForExecutable(context, container, originalPath, launchArgs);
            if (mapped == null) {
                String pathCompat = launchArgs.getExtra("pathCompat", "");
                boolean force = pathCompat.equals("1");
                boolean disabled = pathCompat.equals("0");
                boolean problematic = result.engine.nonAsciiPath || result.engine.longPath;
                if (!disabled && problematic && (force || result.engine.needsAsciiAlias)) {
                    File exeFile = EngineDetector.resolveExecutable(originalPath, container);
                    if (exeFile != null && exeFile.isFile()) {
                        mapped = KiriKiriCompat.createAsciiAlias(container, launchArgs, exeFile);
                        if (mapped != null) Log.i(TAG, "ASCII alias "+originalPath+" -> "+mapped);
                    }
                }
            }
        }
        result.execPath = mapped;

        if (!launchArgs.getExtra("lcAll", "").isEmpty()) {
            // Explicit per-game locale wins.
        }
        else if (!result.engine.localeHint.isEmpty() && !launchArgs.getExtra("encodingAuto", "1").equals("0")) {
            launchArgs.putSessionOverride("lcAll", result.engine.localeHint);
            Log.i(TAG, "auto locale="+result.engine.localeHint);
        }

        applyGraphicsCompat(context, container, launchArgs);
        applyThermalGuard(context, launchArgs);
        if (DgVoodooCompat.MODE.equals(launchArgs.getExtra("graphicsCompat", ""))) {
            File exeFile = EngineDetector.resolveExecutable(originalPath, container);
            DgVoodooCompat.apply(context, exeFile, result.warnings);
        }

        result.matches = CompatLibrary.findMatches(context, result.engine);
        result.promptProfile = CompatLibrary.firstPromptMatch(context, result.engine);
        return result;
    }

    private static void applyGraphicsCompat(Context context, Container container, LaunchArgs launchArgs) {
        String mode = launchArgs.getExtra("graphicsCompat", "");
        if (mode.isEmpty() || mode.equals("auto")) return;

        String dxwrapper = launchArgs.getExtra("dxwrapper", container.getDXWrapper());
        String config = launchArgs.getExtra("dxwrapperConfig", container.getDXWrapperConfig());
        if (mode.equals("gdi")) {
            dxwrapper = DXWrappers.WINED3D;
            KeyValueSet[] configs = DXWrappers.parseConfigs(dxwrapper, config);
            configs[0].put("renderer", "gdi");
            config = configs[0].toString()+"|"+configs[1].toString();
            launchArgs.putSessionOverride("dxwrapper", dxwrapper);
            launchArgs.putSessionOverride("dxwrapperConfig", config);
            Log.i(TAG, "graphics compat gdi");
        }
        else if (mode.equals(DXWrappers.CNC_DDRAW) || mode.equals(DXWrappers.D7VK)) {
            KeyValueSet[] configs = DXWrappers.parseConfigs(dxwrapper, config);
            configs[0].put("ddrawWrapper", mode);
            config = configs[0].toString()+"|"+configs[1].toString();
            launchArgs.putSessionOverride("dxwrapperConfig", config);
            Log.i(TAG, "graphics compat ddraw="+mode);
        }
    }

    private static void applyThermalGuard(Context context, LaunchArgs launchArgs) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        if (!preferences.getBoolean("thermal_guard", false)) return;
        int temperature = CPUStatus.getTemperature();
        if (temperature <= 0 || temperature < 60) return;
        launchArgs.putSessionOverride("box64Preset", Box64Preset.CONSERVATIVE);
        launchArgs.putSessionOverride("box64Dynacache", "0");
        String little = CPUStatus.getLittleCPUList();
        if (!little.isEmpty()) {
            launchArgs.putSessionOverride("cpuList", little);
            launchArgs.putSessionOverride("cpuListWoW64", little);
        }
        Log.i("ThermalGuard", "temperature="+temperature+" little="+little);
    }
}
