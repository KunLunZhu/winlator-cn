package com.winlator.aidiag;

import android.content.Context;
import android.graphics.Bitmap;

import com.winlator.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fast, offline hints that work without any API key. They never modify settings. */
public abstract class AiLocalRules {
    private static final Pattern DLL_AFTER_WORDS = Pattern.compile(
            "(?i)(?:library|failed to load|could not load|unable to load|cannot find|not found|missing)[^\\n]{0,100}?([A-Za-z0-9_.+-]+\\.dll)");
    private static final Pattern DLL_BEFORE_WORDS = Pattern.compile(
            "(?i)([A-Za-z0-9_.+-]+\\.dll)[^\\n]{0,60}?(?:not found|missing|could not be found|was not found)");

    public static JSONArray analyze(Context context, JSONArray windows, String logs) {
        LinkedHashSet<String> rules = new LinkedHashSet<>();
        boolean zh = Locale.getDefault().getLanguage().startsWith("zh");
        ArrayList<String> titles = new ArrayList<>();
        if (windows != null) {
            for (int i = 0; i < windows.length(); i++) {
                JSONObject window = windows.optJSONObject(i);
                if (window == null) continue;
                String title = window.optString("title", "");
                String className = window.optString("className", "");
                String combined = (title+" "+className).trim();
                if (!combined.isEmpty()) titles.add(combined);
            }
        }

        String[] anticheat = {"easy anti-cheat", "easyanticheat", "battleye", "vanguard", "ricochet",
                "denuvo", "securom", "safedisc", "punkbuster", "nprotect", "gameguard", "xigncode", "anticheat", "anti-cheat"};
        for (String title : titles) {
            String lower = title.toLowerCase(Locale.ROOT);
            if (lower.contains("kirikiri") || lower.contains("吉里吉里") ||
                    title.contains("名前は正しくありません")) {
                rules.add(context.getString(R.string.ai_hint_kirikiri));
            }
            for (String word : anticheat) {
                if (lower.contains(word)) {
                    rules.add(zh ? "窗口“"+clip(title)+"”疑似反作弊/DRM，通常无法靠容器配置解决"
                            : "Window \""+clip(title)+"\" looks like anti-cheat/DRM, which container settings usually cannot fix");
                    break;
                }
            }
        }

        String[] launchers = {"steam", "epic games", "ea app", "origin", "uplay", "ubisoft connect",
                "rockstar games", "battle.net", "wegame", "galaxyclient", "gog galaxy", "launcher"};
        for (String title : titles) {
            String lower = title.toLowerCase(Locale.ROOT);
            for (String word : launchers) {
                if (lower.contains(word)) {
                    rules.add(zh ? "窗口“"+clip(title)+"”像启动器/登录器，可能需要登录或联网"
                            : "Window \""+clip(title)+"\" looks like a launcher/login window; it may need an account or network");
                    break;
                }
            }
        }

        if (logs != null && !logs.isEmpty()) {
            for (String dll : findMissingDllList(logs)) {
                String lower = dll.toLowerCase(Locale.ROOT);
                if (lower.startsWith("msvcp") || lower.startsWith("msvcr") || lower.startsWith("vcruntime") || lower.startsWith("api-ms-win")) {
                    rules.add(zh ? "日志提示缺少 Visual C++ 运行库组件 "+dll+"，可尝试启用对应 Wine 组件或安装 VC 运行库"
                            : "Logs suggest a missing Visual C++ runtime component "+dll+"; try the matching Wine component or installing the runtime");
                }
                else {
                    rules.add(zh ? "日志提示缺少 DLL："+dll+"（可尝试启用对应组件或把该 DLL 放到游戏目录）"
                            : "Logs suggest a missing DLL: "+dll+" (enable a matching component or place the DLL next to the game)");
                }
            }

            String lowerLogs = logs.toLowerCase(Locale.ROOT);
            if (lowerLogs.contains("0xc0000602") || lowerLogs.contains("raisefailfastexception") ||
                    lowerLogs.contains("getprocessmitigationpolicy")) {
                rules.add(context.getString(R.string.ai_hint_process_mitigation));
            }
            if (lowerLogs.contains("kirikiri") || lowerLogs.contains("吉里吉里") ||
                    logs.contains("名前は正しくありません")) {
                rules.add(context.getString(R.string.ai_hint_kirikiri));
            }
            if (lowerLogs.contains("out of memory") || lowerLogs.contains("cannot allocate memory") ||
                    lowerLogs.contains("outofmemoryerror")) {
                rules.add(zh ? "日志出现内存不足，可尝试降低分辨率或关闭其他应用"
                        : "Logs mention out of memory; try a lower resolution or close other apps");
            }
            if (lowerLogs.contains("unhandled exception") || lowerLogs.contains("page fault")) {
                rules.add(zh ? "日志显示 Wine 进程发生了未处理异常" : "Logs show an unhandled exception inside the Wine process");
            }
            if (lowerLogs.contains("d3d11createdevice") || lowerLogs.contains("failed to create device") ||
                    lowerLogs.contains("no matching device")) {
                rules.add(zh ? "日志出现图形设备创建失败，可检查图形驱动和 DX Wrapper"
                        : "Logs show a graphics device creation failure; check the graphics driver and DX wrapper");
            }
            boolean eglError = lowerLogs.contains("eglinitialize failed") ||
                    lowerLogs.contains("eglinitialize() failed") ||
                    lowerLogs.contains("eglcreatecontext failed") ||
                    lowerLogs.contains("eglchooseconfig failed") ||
                    lowerLogs.contains("egl error") ||
                    lowerLogs.contains("could not create gl context") ||
                    lowerLogs.contains("failed to create an egl") ||
                    (lowerLogs.contains("wglcreatecontext") && lowerLogs.contains("fail")) ||
                    (lowerLogs.contains("wglmakecurrent") && lowerLogs.contains("fail")) ||
                    lowerLogs.contains("libegl.so: cannot open") ||
                    lowerLogs.contains("libglesv2.so: cannot open") ||
                    lowerLogs.contains("libgl error");
            if (eglError) {
                rules.add(zh ? "日志出现 EGL/GLES/WGL 创建失败，可检查图形驱动、Zink/VirGL 与 Box64 预设"
                        : "Logs show an EGL/GLES/WGL creation failure; check the graphics driver, Zink/VirGL and Box64 preset");
            }
            if (lowerLogs.contains("box64") && (lowerLogs.contains("sigsegv") || lowerLogs.contains("segfault") ||
                    lowerLogs.contains("signal 11") || lowerLogs.contains("sigabrt"))) {
                rules.add(zh ? "Box64 报告段错误/崩溃，可尝试 Box64 稳定预设或关闭动态重编译"
                        : "Box64 reported a segfault/crash; try the Box64 stability preset or disabling dynarec");
            }
            if ((lowerLogs.contains("libwow64fex") || lowerLogs.contains("libarm64ecfex") ||
                    lowerLogs.contains("starting fex")) &&
                    (lowerLogs.contains("failed") || lowerLogs.contains("could not") ||
                            lowerLogs.contains("c0000135") || lowerLogs.contains("segfault") ||
                            lowerLogs.contains("segmentation"))) {
                rules.add(context.getString(R.string.ai_hint_fex));
            }
            if (lowerLogs.contains("d3d12") && (lowerLogs.contains("fail") || lowerLogs.contains("error")) ||
                    lowerLogs.contains("vkd3d") && (lowerLogs.contains("err:") || lowerLogs.contains("failed"))) {
                rules.add(zh ? "Direct3D 12 / VKD3D 出现错误，可检查 VKD3D 版本与图形驱动"
                        : "Direct3D 12 / VKD3D reported errors; check the VKD3D version and graphics driver");
            }
        }

        if (titles.isEmpty()) {
            rules.add(zh ? "没有检测到可见游戏窗口，可能启动失败或窗口尚未出现"
                    : "No visible game window was detected; startup may have failed or the window may not have appeared yet");
        }

        JSONArray result = new JSONArray();
        int count = 0;
        for (String rule : rules) {
            if (count++ >= 8) break;
            result.put(rule);
        }
        return result;
    }

    public static JSONArray findMissingDlls(String logs) {
        JSONArray array = new JSONArray();
        if (logs == null || logs.isEmpty()) return array;
        int count = 0;
        for (String dll : findMissingDllList(logs)) {
            if (count++ >= 16) break;
            array.put(dll);
        }
        return array;
    }

    /** Same detections as {@link #findMissingDlls(String)} but with the context line. */
    public static JSONArray findMissingDllDetails(String logs) {
        JSONArray array = new JSONArray();
        if (logs == null || logs.isEmpty()) return array;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        int count = 0;
        for (String line : logs.split("\n")) {
            String lower = line.toLowerCase(Locale.ROOT);
            if (!lower.contains("dll") && !lower.contains("library")) continue;
            if (!(lower.contains("not found") || lower.contains("missing") || lower.contains("failed") ||
                    lower.contains("could not") || lower.contains("unable") || lower.contains("无法"))) continue;
            LinkedHashSet<String> found = new LinkedHashSet<>();
            Matcher matcher = DLL_AFTER_WORDS.matcher(line);
            while (matcher.find()) found.add(matcher.group(1));
            matcher = DLL_BEFORE_WORDS.matcher(line);
            while (matcher.find()) found.add(matcher.group(1));
            for (String dll : found) {
                if (!seen.add(dll)) continue;
                try {
                    JSONObject item = new JSONObject();
                    item.put("dll", dll);
                    String clipped = line.replace('\r', ' ').trim();
                    item.put("line", clipped.length() > 180 ? clipped.substring(0, 180)+"…" : clipped);
                    array.put(item);
                    if (count++ >= 16) return array;
                }
                catch (Exception ignored) {}
            }
        }
        return array;
    }

    private static LinkedHashSet<String> findMissingDllList(String logs) {
        LinkedHashSet<String> dlls = new LinkedHashSet<>();
        if (logs == null) return dlls;
        Matcher matcher = DLL_AFTER_WORDS.matcher(logs);
        while (matcher.find()) dlls.add(matcher.group(1));
        matcher = DLL_BEFORE_WORDS.matcher(logs);
        while (matcher.find()) dlls.add(matcher.group(1));
        return dlls;
    }

    public static boolean isMostlyBlack(Bitmap bitmap) {
        if (bitmap == null || bitmap.getWidth() < 2 || bitmap.getHeight() < 2) return false;
        int stepX = Math.max(1, bitmap.getWidth() / 32);
        int stepY = Math.max(1, bitmap.getHeight() / 32);
        long total = 0;
        int count = 0;
        for (int y = 0; y < bitmap.getHeight(); y += stepY) {
            for (int x = 0; x < bitmap.getWidth(); x += stepX) {
                int color = bitmap.getPixel(x, y);
                int red = (color >> 16) & 0xff;
                int green = (color >> 8) & 0xff;
                int blue = color & 0xff;
                total += (red * 299 + green * 587 + blue * 114) / 1000;
                count++;
            }
        }
        return count > 0 && total / count < 10;
    }

    private static String clip(String text) {
        return text.length() > 80 ? text.substring(0, 80)+"…" : text;
    }
}
