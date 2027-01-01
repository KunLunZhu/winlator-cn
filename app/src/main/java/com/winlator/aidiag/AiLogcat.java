package com.winlator.aidiag;

import android.content.Context;
import android.os.Environment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Reads bounded logcat / crash evidence without holding any API credentials. */
public abstract class AiLogcat {
    public static class Result {
        public String logcat = "";
        public String crashes = "";
    }

    private static final String[] KEYWORDS = {
            "wine", "box64", "winlator", "dxvk", "vkd3d", "turnip", "vulkan", "mesa", "adreno",
            "zink", "system.out", "winhandler", "crashhandler", "hook_impl", "qtimapper",
            "linkernsbypass", "fatal signal", "androidruntime", "libc", "d3d", "dxgi", "xaudio",
            "dsound", "alsa", "pulseaudio", "err:", "fixme:", "warn:", "exception",
            "winlatorguest", "egl", "wgl", "vkd3d", "box64_log", "thermalguard", "graphicscheck", "compat"
    };

    public static Result collect(Context context) {
        Result result = new Result();
        result.logcat = readCommandLogcat();
        if (result.logcat.isEmpty()) result.logcat = readSavedLogcat(context);
        result.crashes = readCrashLogs(context);
        return result;
    }

    private static String readCommandLogcat() {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "threadtime", "-t", "3000"});
            final Process target = process;
            Thread killer = new Thread(() -> {
                try {
                    Thread.sleep(3500);
                    target.destroy();
                }
                catch (Exception ignored) {}
            });
            killer.setDaemon(true);
            killer.start();
            String raw = readLimited(process.getInputStream(), 512 * 1024);
            process.waitFor(1, TimeUnit.SECONDS);
            killer.interrupt();
            if (raw.isEmpty() || raw.startsWith("logcat:")) return "";
            return filterTail(raw, 220);
        }
        catch (Exception e) {
            return "";
        }
        finally {
            if (process != null) process.destroy();
        }
    }

    private static String readSavedLogcat(Context context) {
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File file = new File(dir, "WinlatorCN-logcat.txt");
        if (!file.isFile()) return "";
        try {
            String raw = readTail(file, 384 * 1024);
            return filterTail(raw, 220);
        }
        catch (Exception e) {
            return "";
        }
    }

    private static String readCrashLogs(Context context) {
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        StringBuilder builder = new StringBuilder();
        long now = System.currentTimeMillis();
        String[] names = {"WinlatorCN-Crash.txt", "WinlatorCN-NativeCrash.txt"};
        for (String name : names) {
            File file = new File(dir, name);
            if (!file.isFile()) continue;
            if (now - file.lastModified() > 24L * 60 * 60 * 1000) continue;
            try {
                String tail = lastLines(readTail(file, 256 * 1024), 120);
                if (tail.trim().isEmpty()) continue;
                if (builder.length() > 0) builder.append("\n\n");
                builder.append("=== ").append(name).append(" · ")
                        .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(file.lastModified())))
                        .append(" ===\n").append(tail);
            }
            catch (Exception ignored) {}
        }
        if (builder.length() > 12000) builder.delete(0, builder.length() - 12000);
        return builder.toString();
    }

    private static String readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (out.size() + count > limit) {
                out.write(buffer, 0, Math.max(0, limit - out.size()));
                break;
            }
            out.write(buffer, 0, count);
        }
        return out.toString("UTF-8");
    }

    private static String readTail(File file, int maxBytes) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            long start = Math.max(0, length - maxBytes);
            raf.seek(start);
            byte[] data = new byte[(int)(length - start)];
            raf.readFully(data);
            String text = new String(data, StandardCharsets.UTF_8);
            int newline = text.indexOf('\n');
            if (start > 0 && newline >= 0 && newline < 300) text = text.substring(newline+1);
            return text;
        }
    }

    private static String filterTail(String raw, int maxLines) {
        String[] lines = raw.replace("\r", "").split("\n");
        ArrayList<String> kept = new ArrayList<>();
        for (String line : lines) {
            String lower = line.toLowerCase(Locale.ROOT);
            for (String keyword : KEYWORDS) {
                if (lower.contains(keyword)) {
                    kept.add(clip(line));
                    break;
                }
            }
            if (kept.size() > 4000) kept.remove(0);
        }
        if (kept.isEmpty()) {
            int start = Math.max(0, lines.length-100);
            for (int i = start; i < lines.length; i++) kept.add(clip(lines[i]));
        }

        StringBuilder builder = new StringBuilder();
        int start = Math.max(0, kept.size()-maxLines);
        for (int i = start; i < kept.size(); i++) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(kept.get(i));
        }
        if (builder.length() > 16000) builder.delete(0, builder.length() - 16000);
        return builder.toString();
    }

    private static String clip(String line) {
        line = line.replace('\r', ' ').replace('\n', ' ');
        return line.length() > 500 ? line.substring(0, 500)+"…" : line;
    }

    private static String lastLines(String text, int count) {
        String[] lines = text.replace("\r", "").split("\n");
        int start = Math.max(0, lines.length - count);
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(lines[i]);
        }
        return builder.toString();
    }
}
