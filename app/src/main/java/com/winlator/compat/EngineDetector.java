package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.core.LaunchPathResolver;
import com.winlator.core.WineUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;

/**
 * Lightweight game-engine detection used for automatic locale / path handling,
 * the compatibility profile library and diagnostics. Detection is purely local
 * and only looks at file names, nearby files and a bounded part of the
 * executable.
 */
public abstract class EngineDetector {
    public static final String GENERIC = "generic";
    public static final String KIRIKIRI = "kirikiri";
    public static final String UNITY = "unity";
    public static final String UNREAL = "unreal";
    public static final String RENPY = "renpy";
    public static final String RPGMAKER = "rpgmaker";
    public static final String NSCripter = "nscripter";
    public static final String REALIVE = "reallive";
    public static final String CATSYSTEM2 = "cs2";
    public static final String CHAKRACORE = "chakracore";

    private static final HashSet<String> LEGACY_ASCII_ALIAS = new HashSet<>();
    static {
        LEGACY_ASCII_ALIAS.add(KIRIKIRI);
        LEGACY_ASCII_ALIAS.add(NSCripter);
        LEGACY_ASCII_ALIAS.add(REALIVE);
        LEGACY_ASCII_ALIAS.add(RPGMAKER);
        LEGACY_ASCII_ALIAS.add(CATSYSTEM2);
    }

    public static class Info {
        public String id = GENERIC;
        public String name = "";
        public String localeHint = "";
        public boolean needsAsciiAlias = false;
        public boolean nonAsciiPath = false;
        public boolean longPath = false;
        public String exeName = "";
        public String gameDirName = "";
        public String exeSha256 = "";
        public String quickHash = "";
        public long exeSize = 0;

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("engine", id);
                json.put("engineName", name);
                json.put("localeHint", localeHint);
                json.put("needsAsciiAlias", needsAsciiAlias);
                json.put("nonAsciiPath", nonAsciiPath);
                json.put("longPath", longPath);
                json.put("exeName", exeName);
                json.put("gameDirName", gameDirName);
                if (!exeSha256.isEmpty()) json.put("exeSha256", exeSha256);
                if (!quickHash.isEmpty()) json.put("quickHash", quickHash);
                json.put("exeSize", exeSize);
            }
            catch (JSONException ignored) {}
            return json;
        }
    }

    public static Info detect(Container container, String originalPath) {
        Info info = new Info();
        File exeFile = resolveExecutable(originalPath, container);
        String pathForFlags = exeFile != null ? exeFile.getAbsolutePath() : originalPath;
        info.nonAsciiPath = containsNonAscii(originalPath) || (exeFile != null && containsNonAscii(exeFile.getAbsolutePath()));
        info.longPath = pathForFlags != null && pathForFlags.length() > 200;
        if (exeFile != null) {
            info.exeName = exeFile.getName();
            info.exeSize = exeFile.isFile() ? exeFile.length() : 0;
            File parent = exeFile.getParentFile();
            if (parent != null) info.gameDirName = parent.getName();
            if (exeFile.isFile()) {
                info.quickHash = quickHash(exeFile);
                if (exeFile.length() <= 16L * 1024 * 1024) info.exeSha256 = sha256(exeFile);
            }
        }
        else if (originalPath != null) {
            info.exeName = new File(originalPath.replace('\\', '/')).getName();
        }

        if (originalPath == null || originalPath.isEmpty()) {
            info.id = GENERIC;
            info.name = nameOf(GENERIC);
            return info;
        }

        File dir = exeFile != null ? exeFile.getParentFile() : null;
        ArrayList<String> names = collectNames(dir);
        String lowerExe = info.exeName.toLowerCase(Locale.ROOT);
        String lowerDir = dir != null ? dir.getName().toLowerCase(Locale.ROOT) : "";

        String engine = null;
        if (exeFile != null && KiriKiriCompat.detect(exeFile, originalPath)) engine = KIRIKIRI;
        if (engine == null && isUnity(names, lowerExe, dir)) engine = UNITY;
        if (engine == null && isUnreal(names, dir)) engine = UNREAL;
        if (engine == null && isRenPy(names)) engine = RENPY;
        if (engine == null && isRpgMaker(names)) engine = RPGMAKER;
        if (engine == null && isNScripter(names)) engine = NSCripter;
        if (engine == null && isRealLive(names)) engine = REALIVE;
        if (engine == null && isCatSystem2(names, lowerExe)) engine = CATSYSTEM2;
        if (engine == null && isChakraCore(names, exeFile)) engine = CHAKRACORE;

        if (engine == null) {
            if (lowerExe.endsWith(".bat") || lowerExe.endsWith(".cmd")) engine = GENERIC;
            else engine = GENERIC;
        }
        info.id = engine;
        info.name = nameOf(engine);
        info.needsAsciiAlias = LEGACY_ASCII_ALIAS.contains(engine);
        info.localeHint = detectLocaleHint(pathForFlags, names, engine);
        return info;
    }

    public static String nameOf(String engine) {
        switch (engine) {
            case KIRIKIRI: return "KiriKiri / 吉里吉里";
            case UNITY: return "Unity";
            case UNREAL: return "Unreal Engine";
            case RENPY: return "Ren'Py";
            case RPGMAKER: return "RPG Maker";
            case NSCripter: return "NScripter / ONScripter";
            case REALIVE: return "RealLive";
            case CATSYSTEM2: return "CatSystem2";
            case CHAKRACORE: return "ChakraCore";
            default: return "通用 Windows 程序";
        }
    }

    public static File resolveExecutable(String path, Container container) {
        if (path == null || path.isEmpty()) return null;
        File file = null;
        if (path.startsWith("/")) file = new File(path);
        if (LaunchPathResolver.isDosPath(path) && container != null) {
            String unix = WineUtils.dosToUnixPath(path, container);
            if (!unix.isEmpty()) file = new File(unix);
        }
        if (file == null) return null;
        if (file.exists()) return file;
        return findCaseInsensitive(file);
    }

    /** Falls back to a case-insensitive match for Windows paths on a Linux filesystem. */
    private static File findCaseInsensitive(File file) {
        String absolute = file.getAbsolutePath();
        String[] parts = absolute.split("/");
        File current = new File("/");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty()) continue;
            File next = new File(current, part);
            if (!next.exists()) {
                File[] children = current.listFiles();
                File match = null;
                if (children != null) {
                    for (File child : children) {
                        if (child.getName().equalsIgnoreCase(part)) {
                            match = child;
                            break;
                        }
                    }
                }
                if (match == null) return null;
                next = match;
            }
            current = next;
        }
        return current.exists() ? current : null;
    }

    public static boolean containsNonAscii(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) return true;
        }
        return false;
    }

    private static boolean isUnity(ArrayList<String> names, String lowerExe, File dir) {
        for (String name : names) {
            if (name.equals("unityplayer.dll")) return true;
            if (name.endsWith("_data") && dir != null) {
                File dataDir = new File(dir, name);
                if (dataDir.isDirectory()) return true;
            }
            if (name.endsWith("_data/globalgamemanagers") || name.endsWith("_data/managed/assembly-csharp.dll")) return true;
        }
        return false;
    }

    private static boolean isUnreal(ArrayList<String> names, File dir) {
        boolean hasEngine = false;
        boolean hasContent = false;
        for (String name : names) {
            if (name.equals("engine")) hasEngine = true;
            if (name.equals("content")) hasContent = true;
            if (name.endsWith(".pak") && (name.contains("content/paks/") || name.startsWith("paks/"))) return true;
            if (name.endsWith("-win64-shipping.exe") || name.endsWith("-win32-shipping.exe")) return true;
            if (name.endsWith("unrealcefsubprocess.exe")) return true;
        }
        if (dir != null) {
            File paks = new File(dir, "Content/Paks");
            if (paks.isDirectory()) return true;
            File paks2 = new File(dir, "Paks");
            if (paks2.isDirectory() && hasContent) return true;
        }
        return hasEngine && hasContent;
    }

    private static boolean isRenPy(ArrayList<String> names) {
        boolean renpy = false;
        boolean rpa = false;
        for (String name : names) {
            if (name.equals("renpy")) renpy = true;
            if (name.endsWith(".rpa")) rpa = true;
            if (name.equals("renpy.exe")) return true;
        }
        return renpy || rpa;
    }

    private static boolean isRpgMaker(ArrayList<String> names) {
        for (String name : names) {
            if (name.startsWith("rgss") && name.endsWith(".dll")) return true;
            if (name.endsWith(".rxdata") || name.endsWith(".rvdata") || name.endsWith(".rvdata2")) return true;
            if (name.equals("game.ini") || name.equals("game.rgss3a")) return true;
            if (name.equals("nw.dll") || name.equals("www/index.html")) return true;
        }
        return false;
    }

    private static boolean isNScripter(ArrayList<String> names) {
        for (String name : names) {
            if (name.equals("nscript.dat") || name.equals("nscr_sec.dat") ||
                    name.equals("arc.nsa") || name.equals("onscript") ||
                    name.equals("nscript.___")) return true;
        }
        return false;
    }

    private static boolean isRealLive(ArrayList<String> names) {
        for (String name : names) {
            if (name.equals("gameexe.ini") || name.equals("seen.txt") || name.equals("gameroot.ini")) return true;
        }
        return false;
    }

    private static boolean isCatSystem2(ArrayList<String> names, String lowerExe) {
        if (lowerExe.contains("cs2")) return true;
        for (String name : names) {
            if (name.equals("cs2sys.dll") || name.equals("catsystem2.exe") ||
                    name.equals("cs2engine.dll") || name.equals("catroot")) return true;
        }
        return false;
    }

    private static boolean isChakraCore(ArrayList<String> names, File exeFile) {
        for (String name : names) {
            if (name.equals("chakracore.dll")) return true;
        }
        if (exeFile != null && exeFile.isFile()) {
            byte[] data = new byte[2 * 1024 * 1024];
            int length = 0;
            try (FileInputStream input = new FileInputStream(exeFile)) {
                int read;
                while (length < data.length && (read = input.read(data, length, data.length - length)) > 0) {
                    length += read;
                }
            }
            catch (IOException ignored) {}
            byte[] needle = "ChakraCore".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            outer:
            for (int i = 0; i <= length - needle.length; i++) {
                for (int j = 0; j < needle.length; j++) {
                    if (data[i+j] != needle[j]) continue outer;
                }
                return true;
            }
        }
        return false;
    }

    private static String detectLocaleHint(String path, ArrayList<String> names, String engine) {
        boolean kana = false;
        boolean cjk = false;
        if (path != null) {
            for (int i = 0; i < path.length(); i++) {
                char c = path.charAt(i);
                if (isKana(c)) kana = true;
                else if (isCjk(c)) cjk = true;
            }
        }
        for (String name : names) {
            if (name.contains("_data") && name.length() > 200) continue;
            for (int i = 0; i < name.length() && i < 300; i++) {
                char c = name.charAt(i);
                if (isKana(c)) kana = true;
                else if (isCjk(c)) cjk = true;
            }
            if (kana) break;
        }
        if (kana) return "ja_JP.UTF-8";
        if (cjk) return "zh_CN.UTF-8";
        return "";
    }

    private static ArrayList<String> collectNames(File dir) {
        ArrayList<String> names = new ArrayList<>();
        if (dir == null) return names;
        collectNames(dir, "", 0, names, new int[]{0});
        return names;
    }

    private static void collectNames(File dir, String prefix, int depth, ArrayList<String> out, int[] count) {
        if (dir == null || depth > 2 || count[0] > 4000) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (count[0]++ > 4000) return;
            String name = file.getName().toLowerCase(Locale.ROOT);
            if (file.isDirectory()) {
                out.add(prefix + name);
                if (depth < 2 && !name.equals("windows") && !name.equals("system32")) {
                    collectNames(file, prefix + name + "/", depth + 1, out, count);
                }
            }
            else {
                out.add(prefix + name);
            }
        }
    }

    private static boolean isKana(char c) {
        return (c >= 0x3040 && c <= 0x30FF) || (c >= 0x31F0 && c <= 0x31FF);
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }

    private static String quickHash(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = file.length();
            digest.update((size+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            try (FileInputStream input = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                int remaining = (int)Math.min(size, 1024 * 1024);
                while (remaining > 0) {
                    int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
                    if (read <= 0) break;
                    digest.update(buffer, 0, read);
                    remaining -= read;
                }
                if (size > 2L * 1024 * 1024) {
                    input.getChannel().position(Math.max(0, size - 1024 * 1024));
                    remaining = 1024 * 1024;
                    while (remaining > 0) {
                        int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
                        if (read <= 0) break;
                        digest.update(buffer, 0, read);
                        remaining -= read;
                    }
                }
            }
            return hex(digest.digest());
        }
        catch (Exception e) {
            return "";
        }
    }

    private static String sha256(File file) {
        try (FileInputStream input = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) > 0) digest.update(buffer, 0, read);
            return hex(digest.digest());
        }
        catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) builder.append(String.format(Locale.ROOT, "%02x", b));
        return builder.toString();
    }
}
