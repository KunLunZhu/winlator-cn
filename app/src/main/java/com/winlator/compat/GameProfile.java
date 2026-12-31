package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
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

        String baseDx = baseArgs.getExtra("dxwrapper", container.getDXWrapper());
        String effectiveDx = effectiveArgs.getExtra("dxwrapper", container.getDXWrapper());
        if (!baseDx.equals(effectiveDx)) {
            shortcut.putExtra("dxwrapper", effectiveDx);
            changed = true;
        }

        String basePreset = baseArgs.getExtra("box64Preset", container.getBox64Preset());
        String effectivePreset = effectiveArgs.getExtra("box64Preset", container.getBox64Preset());
        if (!basePreset.equals(effectivePreset)) {
            shortcut.putExtra("box64Preset", effectivePreset);
            changed = true;
        }

        String baseGraphics = baseArgs.getExtra("graphicsDriver", container.getGraphicsDriver());
        String effectiveGraphics = effectiveArgs.getExtra("graphicsDriver", container.getGraphicsDriver());
        if (!baseGraphics.equals(effectiveGraphics)) {
            shortcut.putExtra("graphicsDriver", effectiveGraphics);
            changed = true;
        }

        if (changed) shortcut.saveData();
        return changed;
    }

    private static String nonEmpty(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
