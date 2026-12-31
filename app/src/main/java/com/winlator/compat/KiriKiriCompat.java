package com.winlator.compat;

import android.content.Context;
import android.util.Log;

import com.winlator.container.Container;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.FileUtils;
import com.winlator.core.LaunchPathResolver;
import com.winlator.core.WineUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * Automatic compatibility handling for KiriKiri (TVP) games.
 *
 * KiriKiri 2 rejects non-ASCII executable paths (for example the Japanese
 * "名前は正しくありません" error), and its default renderer can leave a black
 * screen; both are fixed by running from an ASCII drive and passing
 * {@code -dbstyle=gdi} (see WineHQ #56947). The game files are never copied:
 * a small ASCII alias directory with symlinks is mapped as a new drive for the
 * session, and the generated launch arguments are captured by GameProfile.
 */
public abstract class KiriKiriCompat {
    private static final String TAG = "KiriKiriCompat";
    private static final int SWEET_STRING_SCAN_LIMIT = 2 * 1024 * 1024;

    /**
     * Applies KiriKiri workarounds to the session launch arguments. Returns the
     * executable path to use for the session, or null when the normal shortcut
     * path should be used.
     */
    public static String prepare(Context context, Container container, Shortcut shortcut, LaunchArgs launchArgs) {
        if (context == null || container == null || shortcut == null || launchArgs == null) return null;
        if (shortcut.path == null || shortcut.path.isEmpty()) return null;
        if (shortcut.isLinkPath()) return null;

        String mode = launchArgs.getExtra("kirikiri", "");
        if (mode.equals("0")) return null;

        File exeFile = resolveExecutable(shortcut.path, container);
        boolean detected = mode.equals("1") || (exeFile != null && isKiriKiri(exeFile, shortcut.path));
        if (!detected) return null;

        String execArgs = launchArgs.getExtra("execArgs", "");
        if (!execArgs.contains("-dbstyle")) {
            execArgs = execArgs.isEmpty() ? "-dbstyle=gdi" : execArgs+" -dbstyle=gdi";
            launchArgs.putSessionOverride("execArgs", execArgs);
            Log.i(TAG, "inject -dbstyle=gdi for "+(exeFile != null ? exeFile.getPath() : shortcut.path));
        }

        if (exeFile == null || !exeFile.isFile()) return null;
        String path = shortcut.path;
        if (!containsNonAscii(path) && !containsNonAscii(exeFile.getPath())) return null;

        String mapped = createAsciiAlias(container, launchArgs, exeFile);
        if (mapped != null) Log.i(TAG, "map "+shortcut.path+" -> "+mapped);
        return mapped;
    }

    private static File resolveExecutable(String path, Container container) {
        if (path.startsWith("/")) return new File(path);
        if (LaunchPathResolver.isDosPath(path)) {
            String unix = WineUtils.dosToUnixPath(path, container);
            if (!unix.isEmpty()) return new File(unix);
        }
        return null;
    }

    private static boolean isKiriKiri(File exeFile, String originalPath) {
        String lowerPath = originalPath.toLowerCase(Locale.ROOT);
        String lowerName = exeFile.getName().toLowerCase(Locale.ROOT);
        if (lowerName.contains("kirikiri") || lowerName.contains("krkr") ||
                lowerName.contains("tvp") || lowerPath.contains("kirikiri") ||
                originalPath.contains("吉里吉里")) {
            return true;
        }

        File dir = exeFile.getParentFile();
        if (dir != null) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    String name = file.getName().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".xp3") || name.equals("startup.tjs") ||
                            name.equals("seres.cf") || name.startsWith("kirikiri")) {
                        return true;
                    }
                }
            }
        }
        return containsKiriKiriSignature(exeFile);
    }

    private static boolean containsKiriKiriSignature(File exeFile) {
        byte[] data = new byte[SWEET_STRING_SCAN_LIMIT];
        int length = 0;
        try (FileInputStream input = new FileInputStream(exeFile)) {
            int read;
            while (length < data.length && (read = input.read(data, length, data.length - length)) > 0) {
                length += read;
            }
        }
        catch (IOException e) {
            return false;
        }
        return indexOf(data, length, "KiriKiri".getBytes()) >= 0 ||
                indexOf(data, length, "吉里吉里".getBytes(java.nio.charset.StandardCharsets.UTF_8)) >= 0;
    }

    private static int indexOf(byte[] data, int length, byte[] pattern) {
        outer:
        for (int i = 0; i <= length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i+j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static String createAsciiAlias(Container container, LaunchArgs launchArgs, File exeFile) {
        File gameDir = exeFile.getParentFile();
        if (gameDir == null) return null;

        String hash = Integer.toHexString((gameDir.getAbsolutePath()+"/"+exeFile.getName()).hashCode());
        File compatDir = new File(container.getRootDir(), ".compat/ascii");
        if (!compatDir.isDirectory() && !compatDir.mkdirs()) return null;
        File aliasDir = new File(compatDir, "game-"+hash);

        String exeName = exeFile.getName();
        boolean exeNameIsAscii = !containsNonAscii(exeName);

        if (exeNameIsAscii) {
            FileUtils.symlink(gameDir.getAbsolutePath(), aliasDir.getAbsolutePath());
        }
        else {
            if (aliasDir.isDirectory() && !FileUtils.isSymlink(aliasDir)) FileUtils.delete(aliasDir);
            if (FileUtils.isSymlink(aliasDir)) aliasDir.delete();
            if (!aliasDir.mkdirs()) return null;
            File[] files = gameDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.equals(exeFile)) continue;
                    FileUtils.symlink(file.getAbsolutePath(), new File(aliasDir, file.getName()).getAbsolutePath());
                }
            }
            String asciiExe = "game-"+hash+".exe";
            FileUtils.symlink(exeFile.getAbsolutePath(), new File(aliasDir, asciiExe).getAbsolutePath());
            exeName = asciiExe;
        }

        String drives = launchArgs.getExtra("drives", container.getDrives());
        String letter = LaunchPathResolver.findDriveLetter(drives, aliasDir.getAbsolutePath());
        if (letter == null) {
            letter = LaunchPathResolver.allocateDriveLetter(drives);
            if (letter == null) {
                Log.w(TAG, "no free drive letter for ASCII alias");
                return null;
            }
            drives = LaunchPathResolver.appendDrive(drives, letter, aliasDir.getAbsolutePath());
            launchArgs.putSessionOverride("drives", drives);
        }
        return letter+":\\"+exeName;
    }

    private static boolean containsNonAscii(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) return true;
        }
        return false;
    }
}
