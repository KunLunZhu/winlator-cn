package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.WineUtils;
import com.winlator.winhandler.GamepadHandler;

/**
 * Per-game compatibility profile stored in the shortcut's [Extra Data] block.
 * The existing {@link Shortcut} format already supports most launch overrides; this
 * helper locks the effective configuration on the first successful launch and
 * writes successful automatic fallbacks back to the same profile.
 */
public abstract class GameProfile {
    public static boolean isAutoFallbackEnabled(Shortcut shortcut) {
        return shortcut != null && !shortcut.getExtra("autoFallback", "1").equals("0");
    }

    public static boolean isAutoCaptureEnabled(Shortcut shortcut) {
        return shortcut != null && !shortcut.getExtra("autoCapture", "1").equals("0");
    }

    public static boolean isCaptured(Shortcut shortcut) {
        return shortcut != null && shortcut.getExtra("profileCaptured", "0").equals("1");
    }

    /**
     * Locks all settings that a shortcut can currently override, using the values
     * that were actually used for the successful launch (including any fallbacks).
     */
    public static boolean captureEffective(Shortcut shortcut, Container container, LaunchArgs launchArgs) {
        if (shortcut == null || container == null || launchArgs == null) return false;

        shortcut.putExtra("screenSize", launchArgs.getExtra("screenSize", container.getScreenSize()));
        shortcut.putExtra("screenOrientation", launchArgs.getExtra("screenOrientation", container.getScreenOrientation()));
        shortcut.putExtra("swapResolution", launchArgs.getExtra("swapResolution", String.valueOf(container.isSwapResolution())));
        shortcut.putExtra("graphicsDriver", launchArgs.getExtra("graphicsDriver", container.getGraphicsDriver()));
        shortcut.putExtra("graphicsDriverConfig", nonEmpty(launchArgs.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig())));
        shortcut.putExtra("dxwrapper", launchArgs.getExtra("dxwrapper", container.getDXWrapper()));
        shortcut.putExtra("dxwrapperConfig", nonEmpty(launchArgs.getExtra("dxwrapperConfig", container.getDXWrapperConfig())));
        shortcut.putExtra("audioDriver", launchArgs.getExtra("audioDriver", container.getAudioDriver()));
        shortcut.putExtra("audioDriverConfig", nonEmpty(launchArgs.getExtra("audioDriverConfig", container.getAudioDriverConfig())));
        shortcut.putExtra("wincomponents", launchArgs.getExtra("wincomponents", container.getWinComponents()));
        shortcut.putExtra("envVars", nonEmpty(launchArgs.getExtra("envVars", container.getEnvVars())));
        shortcut.putExtra("box64Version", launchArgs.getExtra("box64Version", container.getBox64Version()));
        shortcut.putExtra("box64Preset", launchArgs.getExtra("box64Preset", container.getBox64Preset()));
        shortcut.putExtra("controlsProfile", launchArgs.getExtra("controlsProfile", container.getExtra("controlsProfile", "0")));
        shortcut.putExtra("dinputMapperType", launchArgs.getExtra("dinputMapperType",
                container.getExtra("dinputMapperType", String.valueOf(GamepadHandler.DINPUT_MAPPER_TYPE_STANDARD))));
        shortcut.putExtra("forceFullscreen", launchArgs.getExtra("forceFullscreen", "0"));
        shortcut.putExtra("toggleFullscreen", launchArgs.getExtra("toggleFullscreen", "0"));
        shortcut.putExtra("execArgs", nonEmpty(launchArgs.getExtra("execArgs", "")));
        shortcut.putExtra("winVersion", nonEmpty(launchArgs.getExtra("winVersion", WineUtils.getWinVersionId(container))));
        shortcut.putExtra("wineVersion", nonEmpty(launchArgs.getExtra("wineVersion", container.getWineVersion())));
        shortcut.putExtra("workDir", nonEmpty(launchArgs.getExtra("workDir", "")));
        shortcut.putExtra("lcAll", nonEmpty(launchArgs.getExtra("lcAll", "")));
        shortcut.putExtra("tz", nonEmpty(launchArgs.getExtra("tz", "")));
        shortcut.putExtra("drives", nonEmpty(launchArgs.getExtra("drives", container.getDrives())));
        shortcut.putExtra("kirikiri", nonEmpty(launchArgs.getExtra("kirikiri", "")));
        shortcut.putExtra("seresCf", nonEmpty(launchArgs.getExtra("seresCf", "")));
        shortcut.putExtra("profileCaptured", "1");
        shortcut.saveData();
        return true;
    }

    /**
     * Persists only the settings that were changed by automatic fallback. This is
     * used when the profile had already been captured before this launch.
     */
    public static boolean saveFallback(Shortcut shortcut, Container container, LaunchArgs baseArgs, LaunchArgs effectiveArgs) {
        if (shortcut == null || container == null || baseArgs == null || effectiveArgs == null) return false;
        boolean changed = false;

        String[][] fallbacks = {
                {"dxwrapper", container.getDXWrapper()},
                {"box64Preset", container.getBox64Preset()},
                {"graphicsDriver", container.getGraphicsDriver()},
                {"winVersion", WineUtils.getWinVersionId(container)},
                {"wineVersion", container.getWineVersion()},
                {"workDir", ""},
                {"lcAll", ""},
                {"tz", ""},
                {"drives", container.getDrives()},
                {"execArgs", ""},
        };
        for (String[] entry : fallbacks) {
            String key = entry[0];
            String fallback = entry[1];
            String baseValue = baseArgs.getExtra(key, fallback);
            String effectiveValue = effectiveArgs.getExtra(key, fallback);
            if (!baseValue.equals(effectiveValue)) {
                shortcut.putExtra(key, nonEmpty(effectiveValue));
                changed = true;
            }
        }

        if (changed) shortcut.saveData();
        return changed;
    }

    private static String nonEmpty(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
