package com.winlator.compat;

import android.content.Context;
import android.util.Log;

import com.winlator.R;
import com.winlator.container.GraphicsDrivers;
import com.winlator.core.GPUHelper;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.util.ArrayList;

/**
 * Best-effort integrity check for the selected graphics backend: host
 * EGL/GLES availability, Wine WGL (opengl32.dll) and the extracted Vulkan /
 * OpenGL driver libraries. Warnings are attached to startup diagnostics.
 */
public abstract class GraphicsCheck {
    private static final String TAG = "GraphicsCheck";

    public static ArrayList<String> check(Context context, RootFS rootFS, String[] graphicsDriver, String dxwrapper) {
        ArrayList<String> warnings = new ArrayList<>();
        if (context == null || rootFS == null || graphicsDriver == null || graphicsDriver.length < 2) return warnings;
        File rootDir = rootFS.getRootDir();

        if (GraphicsDrivers.TURNIP.equals(graphicsDriver[0])) {
            require(warnings, context, new File(rootDir, "usr/lib/libvulkan_freedreno.so"),
                    R.string.graphics_check_turnip_missing);
        }
        else if (GraphicsDrivers.VORTEK.equals(graphicsDriver[0])) {
            require(warnings, context, new File(rootDir, "usr/lib/libvulkan_vortek.so"),
                    R.string.graphics_check_vortek_missing);
        }

        if (GraphicsDrivers.ZINK.equals(graphicsDriver[1]) || GraphicsDrivers.VIRGL.equals(graphicsDriver[1]) ||
                GraphicsDrivers.GLADIO.equals(graphicsDriver[1])) {
            checkAny(warnings, context, new String[]{"libGL.so.1.7.0", "libGL.so.1"}, new File(rootDir, "usr/lib"),
                    R.string.graphics_check_gl_missing);
        }

        File wineDir = new File(rootDir, rootFS.getWinePath());
        File opengl32 = new File(wineDir, "lib/wine/x86_64-windows/opengl32.dll");
        require(warnings, context, opengl32, R.string.graphics_check_wgl_missing);

        try {
            String renderer = GPUHelper.glGetRenderer(context);
            String version = GPUHelper.glGetVersion(context);
            if (renderer == null || renderer.isEmpty() || version == null || version.isEmpty()) {
                warnings.add(context.getString(R.string.graphics_check_egl_missing));
            }
        }
        catch (Throwable ignored) {
            warnings.add(context.getString(R.string.graphics_check_egl_missing));
        }

        for (String warning : warnings) Log.w(TAG, warning);
        if (!warnings.isEmpty()) Log.w(TAG, "backend vk="+graphicsDriver[0]+" gl="+graphicsDriver[1]+" dx="+dxwrapper);
        return warnings;
    }

    private static void require(ArrayList<String> warnings, Context context, File file, int stringRes) {
        if (!file.isFile()) warnings.add(context.getString(stringRes));
    }

    private static void checkAny(ArrayList<String> warnings, Context context, String[] names, File dir, int stringRes) {
        for (String name : names) {
            if (new File(dir, name).exists()) return;
        }
        warnings.add(context.getString(stringRes));
    }
}
