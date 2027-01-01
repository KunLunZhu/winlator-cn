package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.WineUtils;
import com.winlator.winhandler.GamepadHandler;

/**
 * Per-game compatibility profile stored in the shortcut's [Extra Data] block
 * (or in a direct-launch profile). The existing format supports most launch
 * overrides; this helper locks the effective configuration on the first
 * successful launch and writes successful automatic fallbacks back.
 */
public abstract class GameProfile {
    public static boolean isAutoFallbackEnabled(Shortcut shortcut) {
        return isAutoFallbackEnabled(ProfileTarget.forShortcut(shortcut));
    }

    public static boolean isAutoFallbackEnabled(ProfileTarget target) {
        return target != null && !target.getExtra("autoFallback", "1").equals("0");
    }

    public static boolean isAutoCaptureEnabled(Shortcut shortcut) {
        return isAutoCaptureEnabled(ProfileTarget.forShortcut(shortcut));
    }

    public static boolean isAutoCaptureEnabled(ProfileTarget target) {
        return target != null && !target.getExtra("autoCapture", "1").equals("0");
    }

    public static boolean isCaptured(Shortcut shortcut) {
        return isCaptured(ProfileTarget.forShortcut(shortcut));
    }

    public static boolean isCaptured(ProfileTarget target) {
        return target != null && target.getExtra("profileCaptured", "0").equals("1");
    }

    /**
     * Locks all settings that a shortcut can currently override, using the values
     * that were actually used for the successful launch (including any fallbacks).
     */
    public static boolean captureEffective(Shortcut shortcut, Container container, LaunchArgs launchArgs) {
        return captureEffective(ProfileTarget.forShortcut(shortcut), container, launchArgs);
    }

    public static boolean captureEffective(ProfileTarget target, Container container, LaunchArgs launchArgs) {
        if (target == null || container == null || launchArgs == null) return false;

        target.putExtra("screenSize", launchArgs.getExtra("screenSize", container.getScreenSize()));
        target.putExtra("screenOrientation", launchArgs.getExtra("screenOrientation", container.getScreenOrientation()));
        target.putExtra("swapResolution", launchArgs.getExtra("swapResolution", String.valueOf(container.isSwapResolution())));
        target.putExtra("graphicsDriver", launchArgs.getExtra("graphicsDriver", container.getGraphicsDriver()));
        target.putExtra("graphicsDriverConfig", nonEmpty(launchArgs.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig())));
        target.putExtra("dxwrapper", launchArgs.getExtra("dxwrapper", container.getDXWrapper()));
        target.putExtra("dxwrapperConfig", nonEmpty(launchArgs.getExtra("dxwrapperConfig", container.getDXWrapperConfig())));
        target.putExtra("audioDriver", launchArgs.getExtra("audioDriver", container.getAudioDriver()));
        target.putExtra("audioDriverConfig", nonEmpty(launchArgs.getExtra("audioDriverConfig", container.getAudioDriverConfig())));
        target.putExtra("wincomponents", launchArgs.getExtra("wincomponents", container.getWinComponents()));
        target.putExtra("envVars", nonEmpty(launchArgs.getExtra("envVars", container.getEnvVars())));
        target.putExtra("box64Version", launchArgs.getExtra("box64Version", container.getBox64Version()));
        target.putExtra("box64Preset", launchArgs.getExtra("box64Preset", container.getBox64Preset()));
        target.putExtra("controlsProfile", launchArgs.getExtra("controlsProfile", container.getExtra("controlsProfile", "0")));
        target.putExtra("dinputMapperType", launchArgs.getExtra("dinputMapperType",
                container.getExtra("dinputMapperType", String.valueOf(GamepadHandler.DINPUT_MAPPER_TYPE_STANDARD))));
        target.putExtra("forceFullscreen", launchArgs.getExtra("forceFullscreen", "0"));
        target.putExtra("toggleFullscreen", launchArgs.getExtra("toggleFullscreen", "0"));
        target.putExtra("execArgs", nonEmpty(launchArgs.getExtra("execArgs", "")));
        target.putExtra("winVersion", nonEmpty(launchArgs.getExtra("winVersion", WineUtils.getWinVersionId(container))));
        target.putExtra("wineVersion", nonEmpty(launchArgs.getExtra("wineVersion", container.getWineVersion())));
        target.putExtra("workDir", nonEmpty(launchArgs.getExtra("workDir", "")));
        target.putExtra("lcAll", nonEmpty(launchArgs.getExtra("lcAll", "")));
        target.putExtra("tz", nonEmpty(launchArgs.getExtra("tz", "")));
        target.putExtra("drives", nonEmpty(launchArgs.getExtra("drives", container.getDrives())));
        target.putExtra("kirikiri", nonEmpty(launchArgs.getExtra("kirikiri", "")));
        target.putExtra("seresCf", nonEmpty(launchArgs.getExtra("seresCf", "")));
        target.putExtra("graphicsCompat", nonEmpty(launchArgs.getExtra("graphicsCompat", "")));
        target.putExtra("box64Dynacache", nonEmpty(launchArgs.getExtra("box64Dynacache", "")));
        target.putExtra("cpuList", launchArgs.getExtra("cpuList", container.getCPUList()));
        target.putExtra("cpuListWoW64", launchArgs.getExtra("cpuListWoW64", container.getCPUListWoW64()));
        target.putExtra("pathCompat", nonEmpty(launchArgs.getExtra("pathCompat", "")));
        target.putExtra("copyDrives", nonEmpty(launchArgs.getExtra("copyDrives", container.getExtra("copyDrives", ""))));
        target.putExtra("fexVersion", nonEmpty(launchArgs.getExtra("fexVersion", container.getExtra("fexVersion", ""))));
        target.putExtra("fexPreset", nonEmpty(launchArgs.getExtra("fexPreset", container.getExtra("fexPreset", ""))));
        target.putExtra("profileCaptured", "1");
        target.save();
        return true;
    }

    /**
     * Persists only the settings that were changed by automatic fallback. This is
     * used when the profile had already been captured before this launch.
     */
    public static boolean saveFallback(Shortcut shortcut, Container container, LaunchArgs baseArgs, LaunchArgs effectiveArgs) {
        return saveFallback(ProfileTarget.forShortcut(shortcut), container, baseArgs, effectiveArgs);
    }

    public static boolean saveFallback(ProfileTarget target, Container container, LaunchArgs baseArgs, LaunchArgs effectiveArgs) {
        if (target == null || container == null || baseArgs == null || effectiveArgs == null) return false;
        boolean changed = false;

        String[][] fallbacks = {
                {"dxwrapper", container.getDXWrapper()},
                {"box64Preset", container.getBox64Preset()},
                {"graphicsDriver", container.getGraphicsDriver()},
                {"winVersion", WineUtils.getWinVersionId(container)},
                {"wineVersion", container.getWineVersion()},
                {"envVars", container.getEnvVars()},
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
                target.putExtra(key, nonEmpty(effectiveValue));
                changed = true;
            }
        }

        if (changed) target.save();
        return changed;
    }

    private static String nonEmpty(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
