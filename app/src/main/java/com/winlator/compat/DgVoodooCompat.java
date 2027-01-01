package com.winlator.compat;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.winlator.R;
import com.winlator.core.FileUtils;
import com.winlator.core.ZipUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Optional dgVoodoo2 support. The package is NOT bundled with the app because
 * its redistribution terms do not allow bundling it in launchers; users import
 * the original zip themselves. The DLLs for the executable's bitness are copied
 * into the game directory when the per-game mode is set to dgVoodoo.
 */
public abstract class DgVoodooCompat {
    public static final String MODE = "dgvoodoo";
    private static final String TAG = "DgVoodooCompat";

    public static File getDir(Context context) {
        return new File(context.getFilesDir(), "dgvoodoo");
    }

    public static boolean isInstalled(Context context) {
        File dir = getDir(context);
        return new File(dir, "dgVoodoo.conf").isFile() &&
                (new File(dir, "MS/x86").isDirectory() || new File(dir, "MS/x64").isDirectory());
    }

    public static boolean importZip(Context context, Uri uri) {
        File tempZip = FileUtils.copyUriToTempFile(context, uri, "dgvoodoo");
        if (tempZip == null) return false;
        File tempDir = new File(context.getCacheDir(), "dgvoodoo-import");
        FileUtils.delete(tempDir);
        if (!tempDir.mkdirs() || !ZipUtils.extract(tempZip, tempDir)) {
            FileUtils.delete(tempDir);
            tempZip.delete();
            return false;
        }
        tempZip.delete();
        File root = findPackageRoot(tempDir);
        if (root == null) {
            FileUtils.delete(tempDir);
            return false;
        }
        File dest = getDir(context);
        FileUtils.delete(dest);
        if (!dest.mkdirs()) {
            FileUtils.delete(tempDir);
            return false;
        }
        boolean ok = FileUtils.copy(root, dest);
        FileUtils.delete(tempDir);
        return ok && isInstalled(context);
    }

    private static File findPackageRoot(File dir) {
        if (new File(dir, "MS").isDirectory() || new File(dir, "dgVoodoo.conf").isFile()) return dir;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (!file.isDirectory()) continue;
            File found = findPackageRoot(file);
            if (found != null) return found;
        }
        return null;
    }

    /** Copies the matching DLL set into the game directory. Warnings are reported via the list. */
    public static void apply(Context context, File exeFile, ArrayList<String> warnings) {
        if (!isInstalled(context)) {
            warnings.add(context.getString(R.string.dgvoodoo_missing));
            return;
        }
        if (exeFile == null || !exeFile.isFile()) {
            warnings.add(context.getString(R.string.dgvoodoo_no_exe));
            return;
        }
        File gameDir = exeFile.getParentFile();
        if (gameDir == null) return;
        boolean is64 = isPe64(exeFile);
        String archDir = is64 ? "MS/x64" : "MS/x86";
        File sourceDir = new File(getDir(context), archDir);
        if (!sourceDir.isDirectory()) {
            warnings.add(context.getString(R.string.dgvoodoo_missing));
            return;
        }
        File[] files = sourceDir.listFiles();
        int copied = 0;
        if (files != null) {
            for (File source : files) {
                if (!source.isFile() || !source.getName().toLowerCase(Locale.ROOT).endsWith(".dll")) continue;
                File target = new File(gameDir, source.getName());
                if (target.isFile()) {
                    File backup = new File(gameDir, source.getName()+".before-dgvoodoo");
                    if (!backup.isFile()) FileUtils.copy(target, backup);
                }
                if (FileUtils.copy(source, target)) copied++;
            }
        }
        File conf = new File(getDir(context), "dgVoodoo.conf");
        File targetConf = new File(gameDir, "dgVoodoo.conf");
        if (conf.isFile() && !targetConf.exists()) FileUtils.copy(conf, targetConf);
        if (copied == 0) warnings.add(context.getString(R.string.dgvoodoo_copy_failed));
        else Log.i(TAG, "copied "+copied+" dlls ("+archDir+") to "+gameDir);
    }

    private static boolean isPe64(File file) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            if (raf.readShort() != 0x4d5a) return false;
            raf.seek(0x3c);
            int peOffset = Integer.reverseBytes(raf.readInt());
            if (peOffset <= 0 || peOffset > 1024 * 1024) return false;
            raf.seek(peOffset);
            if (raf.readInt() != 0x50450000) return false;
            raf.seek(peOffset + 4);
            int machine = Short.reverseBytes(raf.readShort()) & 0xffff;
            return machine == 0x8664 || machine == 0xaa64;
        }
        catch (Exception e) {
            return false;
        }
    }
}
