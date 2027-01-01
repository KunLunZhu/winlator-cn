package com.winlator.aidiag;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.compat.FexCompat;
import com.winlator.core.Callback;
import com.winlator.core.DefaultVersion;
import com.winlator.renderer.FullscreenTransformation;
import com.winlator.renderer.GLRenderer;
import com.winlator.widget.XServerView;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.Window;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Collects X-window metadata, the app's own display capture, logs and local hints. */
public abstract class AiEvidenceCollector {
    public static void collect(final XServerDisplayActivity activity, final Callback<AiEvidence> callback) {
        final XServer xServer = activity.getXServer();
        final Container container = activity.getContainer();
        final XServerView xServerView = activity.getXServerView();
        if (xServer == null || container == null || xServerView == null) {
            callback.call(null);
            return;
        }

        final JSONArray windows = new JSONArray();
        final int[] focusedId = {-1};
        int[] chosen = {-1};
        try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
            Window focused = xServer.windowManager.getFocusedWindow();
            if (focused != null) focusedId[0] = focused.id;
            int[] order = {0};
            collectWindows(xServer.windowManager.rootWindow, focusedId[0], windows, order, 0);
            JSONObject best = chooseCropWindow(windows, xServer.screenInfo.width * xServer.screenInfo.height);
            if (best != null) chosen[0] = best.optInt("id", -1);
        }
        catch (Exception e) {
            callback.call(null);
            return;
        }

        final int cropWindowId = chosen[0];
        GLRenderer renderer = xServer.getRenderer();
        if (renderer == null) {
            collectBackground(activity, xServer, container, windows, focusedId[0], cropWindowId, null, callback);
            return;
        }
        renderer.takeScreenScreenshot(screen -> collectBackground(activity, xServer, container, windows, focusedId[0], cropWindowId, screen, callback));
    }

    private static void collectBackground(final XServerDisplayActivity activity, final XServer xServer,
                                          final Container container, final JSONArray windows,
                                          final int focusedId, final int cropWindowId,
                                          final Bitmap screen, final Callback<AiEvidence> callback) {
        new Thread(() -> {
            AiEvidence evidence = null;
            try {
                evidence = new AiEvidence();
                evidence.timestamp = System.currentTimeMillis();
                evidence.id = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date())+"-c"+container.id;
                evidence.appVersion = appVersion(activity);
                evidence.container = buildContainerJson(container);
                evidence.windows = windows;
                evidence.focusedWindowId = focusedId;
                evidence.cropWindowId = cropWindowId == -1 ? -1 : cropWindowId;
                evidence.screenWidth = screen != null ? screen.getWidth() : xServer.screenInfo.width;
                evidence.screenHeight = screen != null ? screen.getHeight() : xServer.screenInfo.height;

                AiLogcat.Result logs = AiLogcat.collect(activity);
                evidence.logcat = logs.logcat;
                evidence.crashes = logs.crashes;
                String allLogs = logs.logcat+"\n"+logs.crashes;
                evidence.localRules = AiLocalRules.analyze(activity, windows, allLogs);
                evidence.missingDlls = AiLocalRules.findMissingDlls(allLogs);
                evidence.missingDllDetails = AiLocalRules.findMissingDllDetails(allLogs);
                evidence.device = DeviceInfo.collect(activity);
                evidence.engine = activity.getCompatEngineInfo();
                evidence.lastLoadedModule = lastLoadedModule(allLogs);
                if (activity.getGraphicsWarnings() != null) {
                    for (String warning : activity.getGraphicsWarnings()) evidence.localRules.put(warning);
                }

                if (screen != null) {
                    evidence.screenshot = screen;
                    evidence.imageDataUrlFull = encodeJpeg(screen, 1280, 82);
                    JSONObject cropWindow = findWindow(windows, cropWindowId);
                    if (cropWindow != null) {
                        Bitmap crop = cropToWindow(screen, cropWindow);
                        if (crop != null) {
                            evidence.crop = crop;
                            evidence.imageDataUrlCrop = encodeJpeg(crop, 1024, 86);
                        }
                    }
                }
                if (screen != null && windows.length() > 0 && AiLocalRules.isMostlyBlack(screen)) {
                    evidence.localRules.put(activity.getString(R.string.ai_hint_black_screen));
                }
            }
            catch (Throwable t) {
                evidence = null;
            }
            final AiEvidence result = evidence;
            new Handler(Looper.getMainLooper()).post(() -> callback.call(result));
        }, "ai-evidence").start();
    }

    private static void collectWindows(Window window, int focusedId, JSONArray out, int[] order, int depth) {
        if (out.length() >= 40 || depth > 12) return;
        try {
            if (!window.isDesktopWindow() && window.isRenderable() &&
                    (!window.getName().isEmpty() || window.isSurface())) {
                int[] rect = getDisplayRect(window);
                if (rect[2] > 1 && rect[3] > 1) {
                    JSONObject item = new JSONObject();
                    item.put("id", window.id);
                    item.put("title", sanitize(window.getName(), 200));
                    item.put("className", sanitize(window.getClassName(), 120));
                    item.put("x", rect[0]);
                    item.put("y", rect[1]);
                    item.put("width", rect[2]);
                    item.put("height", rect[3]);
                    item.put("depth", depth);
                    item.put("order", order[0]++);
                    item.put("focused", window.id == focusedId);
                    item.put("dialog", window.isDialogBox());
                    item.put("surface", window.isSurface());
                    out.put(item);
                }
            }
        }
        catch (Exception ignored) {}
        for (Window child : window.getChildren()) {
            collectWindows(child, focusedId, out, order, depth+1);
            if (out.length() >= 40) break;
        }
    }

    private static JSONObject chooseCropWindow(JSONArray windows, int screenArea) {
        JSONObject best = null;
        int bestScore = Integer.MIN_VALUE;
        screenArea = Math.max(1, screenArea);
        for (int i = 0; i < windows.length(); i++) {
            JSONObject window = windows.optJSONObject(i);
            if (window == null) continue;
            int score = window.optInt("order", 0);
            if (window.optBoolean("focused")) score += 1000;
            if (window.optBoolean("dialog")) score += 200;
            if (!window.optString("title", "").isEmpty()) score += 60;
            long area = (long)window.optInt("width") * window.optInt("height");
            double ratio = screenArea > 0 ? (double)area / screenArea : 1;
            if (ratio >= 0.02 && ratio <= 0.65) score += 100;
            else if (ratio <= 0.85) score += 10;
            if (window.optBoolean("surface") && window.optString("title", "").isEmpty()) score -= 100;
            if (score > bestScore) {
                bestScore = score;
                best = window;
            }
        }
        return best;
    }

    private static int[] getDisplayRectInternal(Window window) {
        FullscreenTransformation ft = window.getFullscreenTransformation();
        if (ft != null) return new int[]{ft.x, ft.y, ft.width, ft.height};
        return new int[]{window.getRootX(), window.getRootY(), window.getWidth(), window.getHeight()};
    }

    public static int[] getDisplayRect(Window window) {
        return getDisplayRectInternal(window);
    }

    private static int[] getWindowRect(JSONObject window) {
        return new int[]{window.optInt("x"), window.optInt("y"), window.optInt("width"), window.optInt("height")};
    }

    private static JSONObject findWindow(JSONArray windows, int id) {
        if (id == -1) return null;
        for (int i = 0; i < windows.length(); i++) {
            JSONObject window = windows.optJSONObject(i);
            if (window != null && window.optInt("id", -1) == id) return window;
        }
        return null;
    }

    private static Bitmap cropToWindow(Bitmap screen, JSONObject window) {
        int[] rect = getWindowRect(window);
        int x = Math.max(0, rect[0]);
        int y = Math.max(0, rect[1]);
        int right = Math.min(screen.getWidth(), rect[0] + rect[2]);
        int bottom = Math.min(screen.getHeight(), rect[1] + rect[3]);
        int width = right - x;
        int height = bottom - y;
        if (width < 16 || height < 16) return null;
        long screenArea = (long)screen.getWidth() * screen.getHeight();
        if ((long)width * height >= screenArea * 0.85) return null;
        Bitmap crop = Bitmap.createBitmap(screen, x, y, width, height);
        int maxDim = Math.max(width, height);
        float scale = 1.0f;
        if (maxDim > 1024) scale = 1024.0f / maxDim;
        else if (maxDim < 1024) scale = Math.min(4.0f, 1024.0f / maxDim);
        if (Math.abs(scale - 1.0f) > 0.01f) {
            Bitmap scaled = Bitmap.createScaledBitmap(crop,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
            if (scaled != crop) crop.recycle();
            crop = scaled;
        }
        return crop;
    }

    private static String encodeJpeg(Bitmap source, int maxDim, int quality) {
        Bitmap bitmap = source;
        int max = Math.max(source.getWidth(), source.getHeight());
        if (max > maxDim) {
            float scale = (float)maxDim / max;
            bitmap = Bitmap.createScaledBitmap(source,
                    Math.max(1, Math.round(source.getWidth() * scale)),
                    Math.max(1, Math.round(source.getHeight() * scale)), true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null;
        if (bitmap != source) bitmap.recycle();
        return "data:image/jpeg;base64,"+Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private static JSONObject buildContainerJson(Container container) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", container.id);
        json.put("name", container.getName());
        AiChange.WinVersionInfo versionInfo = AiChange.readWinVersion(container);
        JSONObject version = new JSONObject();
        version.put("id", versionInfo.id);
        version.put("name", versionInfo.description);
        json.put("windowsVersion", version);
        json.put("graphicsDriver", container.getGraphicsDriver());
        json.put("dxwrapper", container.getDXWrapper());
        json.put("box64Preset", container.getBox64Preset());
        json.put("box64Version", container.getBox64Version());
        json.put("wineVersion", container.getWineVersion());
        json.put("wineArch", FexCompat.isArm64ec(container.getWineVersion()) ? "arm64ec" : "x86_64");
        json.put("fexVersion", container.getExtra("fexVersion", DefaultVersion.FEX));
        json.put("copyDrives", "1".equals(container.getExtra("copyDrives", "0")));
        json.put("audioDriver", container.getAudioDriver());
        json.put("wincomponents", container.getWinComponents());
        json.put("screenSize", container.getScreenSize());
        json.put("screenOrientation", container.getScreenOrientation());
        json.put("swapResolution", container.isSwapResolution());
        json.put("envVars", container.getEnvVars());
        return json;
    }

    private static String lastLoadedModule(String logs) {
        if (logs == null || logs.isEmpty()) return "";
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "(?i)(?:load|loaded|loading|import_dll|加载)[^\\n]{0,120}?([A-Za-z0-9_.+\\-]+\\.(?:dll|exe))");
        java.util.regex.Matcher matcher = pattern.matcher(logs);
        String last = "";
        int count = 0;
        while (matcher.find() && count++ < 200) last = matcher.group(1);
        if (!last.isEmpty()) return last;
        java.util.regex.Pattern fallback = java.util.regex.Pattern.compile(
                "(?i)([A-Za-z0-9_.+\\-]+\\.(?:dll|exe))");
        matcher = fallback.matcher(logs);
        count = 0;
        while (matcher.find() && count++ < 500) last = matcher.group(1);
        return last;
    }

    private static String appVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        }
        catch (Exception e) {
            return "";
        }
    }

    private static String sanitize(String text, int maxLength) {
        if (text == null) return "";
        text = text.replace('\n', ' ').replace('\r', ' ').trim();
        return text.length() > maxLength ? text.substring(0, maxLength)+"…" : text;
    }

    /**
     * Injects one left click at a normalized position inside the given X window.
     * Relative mouse mode is bypassed only for this click and restored afterwards.
     */
    public static boolean injectClick(XServerDisplayActivity activity, int windowId, float normalizedX, float normalizedY) {
        XServer xServer = activity.getXServer();
        if (xServer == null) return false;
        int x;
        int y;
        try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
            Window window = xServer.windowManager.getWindow(windowId);
            if (window == null || !window.isRenderable()) return false;
            int[] rect = getDisplayRect(window);
            normalizedX = Math.max(0, Math.min(1, normalizedX));
            normalizedY = Math.max(0, Math.min(1, normalizedY));
            x = rect[0] + Math.round(rect[2] * normalizedX);
            y = rect[1] + Math.round(rect[3] * normalizedY);
        }
        x = Math.max(0, Math.min(xServer.screenInfo.width-1, x));
        y = Math.max(0, Math.min(xServer.screenInfo.height-1, y));

        final boolean relative = xServer.isRelativeMouseMovement();
        if (relative) xServer.setRelativeMouseMovement(false);
        final XServer targetServer = xServer;
        final Handler handler = new Handler(Looper.getMainLooper());
        targetServer.injectPointerMove(x, y);
        handler.postDelayed(() -> targetServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT), 60);
        handler.postDelayed(() -> {
            targetServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
            if (relative) targetServer.setRelativeMouseMovement(true);
        }, 150);
        return true;
    }

}
