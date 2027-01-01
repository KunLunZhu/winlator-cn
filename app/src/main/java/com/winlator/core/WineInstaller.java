package com.winlator.core;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.box64.Box64Preset;
import com.winlator.container.Container;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public abstract class WineInstaller {
    public static final String ARM64EC_IDENTIFIER = "wine-10.14-arm64ec";
    public static final String ARM64EC_FULL_VERSION = "10.14-arm64ec";
    private static final String ARM64EC_WINE_ASSET = "wine/arm64ec-wine-10.14.tzst";
    private static final String BUNDLED_WINE_10_15_ASSET = "wine/wine-10.15.2-x86_64.whp";
    private static final String BUNDLED_WINE_11_8_ASSET = "wine/wine-11.8-x86_64.tar.xz";
    private static final String ARM64EC_PATTERN_ASSET = "arm64ec-container_pattern.tzst";
    private static final String GLIBC_IMAGE_FS_PREFIX = "/data/data/com.winlator.glibc/files/imagefs";
    private static final String WINLATOR_IMAGE_FS_PREFIX = "/data/data/com.winlator/files/imagefs";

    public static void generateWineprefix(WineInfo wineInfo, XEnvironment environment) {
        Activity activity = (Activity)environment.getContext();
        RootFS rootFS = environment.getRootFS();
        final File rootDir = rootFS.getRootDir();
        final File installedWineDir = rootFS.getInstalledWineDir();
        rootFS.setWinePath(wineInfo.path);

        final File containerPatternDir = new File(installedWineDir, "/preinstall/container-pattern");
        if (containerPatternDir.isDirectory()) FileUtils.delete(containerPatternDir);
        containerPatternDir.mkdirs();

        File linkFile = new File(rootDir, RootFS.HOME_PATH);
        FileUtils.symlink(containerPatternDir.getPath(), linkFile.getPath());

        GuestProgramLauncherComponent guestProgramLauncherComponent = environment.getComponent(GuestProgramLauncherComponent.class);
        guestProgramLauncherComponent.setBox64Preset(Box64Preset.STABILITY);
        guestProgramLauncherComponent.setGuestExecutable("wine explorer /desktop=shell,"+ Container.DEFAULT_SCREEN_SIZE+" C:\\windows\\system32\\winecfg.exe");
        EnvVars envVars = guestProgramLauncherComponent.getEnvVars();
        if (envVars == null) {
            envVars = new EnvVars();
            guestProgramLauncherComponent.setEnvVars(envVars);
        }
        if (!envVars.has("WINEDLLOVERRIDES")) envVars.put("WINEDLLOVERRIDES", "mscoree,mshtml=");

        final PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
        guestProgramLauncherComponent.setTerminationCallback((status) -> Executors.newSingleThreadExecutor().execute(() -> {
            if (status > 0) {
                AppUtils.showToast(activity, R.string.unable_to_install_wine);
                FileUtils.delete(new File(installedWineDir, "/preinstall"));
                AppUtils.restartApplication(activity);
                return;
            }

            preloaderDialog.showOnUiThread(R.string.finishing_installation);
            FileUtils.writeString(new File(rootDir, RootFS.WINEPREFIX+"/.update-timestamp"), "disable\n");

            File userDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/users/xuser");
            File[] userFiles = userDir.listFiles();
            if (userFiles != null) {
                for (File userFile : userFiles) {
                    if (FileUtils.isSymlink(userFile)) {
                        String path = userFile.getPath();
                        userFile.delete();
                        (new File(path)).mkdirs();
                    }
                }
            }

            File containerPatternFile = new File(installedWineDir, "/preinstall/container-pattern-"+wineInfo.fullVersion()+".tzst");
            TarCompressorUtils.compress(TarCompressorUtils.Type.ZSTD, new File(rootDir, RootFS.WINEPREFIX), containerPatternFile, MainActivity.CONTAINER_PATTERN_COMPRESSION_LEVEL);

            if (!containerPatternFile.renameTo(new File(installedWineDir, containerPatternFile.getName())) ||
                    !(new File(wineInfo.path)).renameTo(new File(installedWineDir, wineInfo.identifier()))) {
                containerPatternFile.delete();
            }

            FileUtils.delete(new File(installedWineDir, "/preinstall"));

            preloaderDialog.closeOnUiThread();
            AppUtils.RestartApplicationOptions options = new AppUtils.RestartApplicationOptions();
            options.selectedMenuItemId = R.id.menu_item_settings;
            AppUtils.restartApplication(activity, options);
        }));
    }

    public static void extractWineFileForInstallAsync(Context context, Uri uri, Callback<File> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            File destination = new File(RootFS.find(context).getInstalledWineDir(), "/preinstall/wine");
            FileUtils.delete(destination);
            destination.mkdirs();
            boolean success = TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, context, uri, destination);
            if (!success) FileUtils.delete(destination);
            if (callback != null) callback.call(success ? destination : null);
        });
    }

    public static void extractWineFileForInstallAsync(Context context, File archive, Callback<File> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            File destination = new File(RootFS.find(context).getInstalledWineDir(), "/preinstall/wine");
            FileUtils.delete(destination);
            destination.mkdirs();
            boolean success = archive != null && archive.isFile() &&
                    TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, archive, destination);
            if (!success) FileUtils.delete(destination);
            if (callback != null) callback.call(success ? destination : null);
        });
    }

    public static void findWineVersionAsync(Context context, File wineDir, Callback<WineInfo> callback) {
        if (wineDir == null || !wineDir.isDirectory()) {
            callback.call(null);
            return;
        }
        File[] files = wineDir.listFiles();
        if (files == null || files.length == 0) {
            callback.call(null);
            return;
        }

        if (files.length == 1) {
            if (!files[0].isDirectory()) {
                callback.call(null);
                return;
            }
            wineDir = files[0];
            files = wineDir.listFiles();
            if (files == null || files.length == 0) {
                callback.call(null);
                return;
            }
        }

        File binDir = null;
        for (File file : files) {
            if (file.isDirectory() && file.getName().equals("bin")) {
                binDir = file;
                break;
            }
        }

        if (binDir == null) {
            callback.call(null);
            return;
        }

        File wineBin = new File(binDir, "wine");
        File wineBin64 = new File(binDir, "wine64");

        if (!wineBin.isFile()) {
            callback.call(null);
            return;
        }

        final boolean is64Bit = (wineBin64.isFile() && ElfHelper.is64Bit(wineBin64)) || ElfHelper.is64Bit(wineBin);
        if (!is64Bit) {
            callback.call(null);
            return;
        }

        RootFS rootFS = RootFS.find(context);
        File rootDir = rootFS.getRootDir();
        final String winePath = wineDir.getPath();
        rootFS.setWinePath(wineDir.getPath());

        final AtomicReference<WineInfo> wineInfoRef = new AtomicReference<>();
        final String detectedArch = detectWineArch(wineDir);
        Callback<String> debugCallback = (line) -> {
            Pattern pattern = Pattern.compile("^(wine|proton)\\-([0-9\\.]+)\\-?([0-9\\.]+)?", Pattern.CASE_INSENSITIVE);
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                String prefix = matcher.group(1);
                String version = matcher.group(2);
                String subversion = matcher.groupCount() >= 3 ? matcher.group(3) : null;
                wineInfoRef.set(new WineInfo(prefix, version, subversion, winePath, detectedArch));
            }
        };

        ProcessHelper.addDebugCallback(debugCallback);

        File linkFile = new File(rootDir, RootFS.HOME_PATH);
        linkFile.delete();
        FileUtils.symlink(wineDir, linkFile);

        XEnvironment environment = new XEnvironment(context, rootFS);
        GuestProgramLauncherComponent guestProgramLauncherComponent = new GuestProgramLauncherComponent();
        guestProgramLauncherComponent.setGuestExecutable("wine --version");
        guestProgramLauncherComponent.setTerminationCallback((status) -> {
            callback.call(wineInfoRef.get());
            ProcessHelper.removeDebugCallback(debugCallback);
        });
        environment.addComponent(guestProgramLauncherComponent);
        environment.startEnvironmentComponents();
    }

    /**
     * WoW64/FEX Wine builds are usually named with an arm64ec marker. Keeping
     * the marker in the identifier lets the launcher pick the FEX path
     * (HODLL/registry keys) and allows per-game Wine selection and fallback.
     */
    private static String detectWineArch(File wineDir) {
        if (wineDir == null) return null;
        String lower = wineDir.getAbsolutePath().toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("arm64ec")) return "arm64ec";
        File[] files = wineDir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.getName().toLowerCase(java.util.Locale.ROOT).contains("arm64ec")) return "arm64ec";
            }
        }
        if (new File(wineDir, "lib/wine/aarch64-windows").isDirectory() ||
                new File(wineDir, "lib/aarch64-windows").isDirectory()) {
            return "arm64ec";
        }
        return null;
    }

    public static ArrayList<WineInfo> getInstalledWineInfos(Context context) {
        ArrayList<WineInfo> wineInfos = new ArrayList<>();
        wineInfos.add(WineInfo.MAIN_WINE_INFO);
        File installedWineDir = RootFS.find(context).getInstalledWineDir();

        File[] files = installedWineDir.listFiles();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (name.startsWith("wine") || name.startsWith("proton")) wineInfos.add(WineInfo.fromIdentifier(context, name));
            }
        }

        return wineInfos;
    }

    public static boolean hasBundledArm64ecWine(Context context) {
        return hasBundledAsset(context, ARM64EC_WINE_ASSET);
    }

    public static final class BundledWine {
        public final String label;
        public final String prefix;
        public final String version;
        public final String arch;
        public final String asset;
        public final boolean xz;
        public final boolean arm64ec;

        private BundledWine(String label, String prefix, String version, String arch, String asset, boolean xz, boolean arm64ec) {
            this.label = label;
            this.prefix = prefix;
            this.version = version;
            this.arch = arch;
            this.asset = asset;
            this.xz = xz;
            this.arm64ec = arm64ec;
        }

        public String identifier() {
            return prefix+"-"+version+(arch != null ? "-"+arch : "");
        }

        public WineInfo wineInfo(String path) {
            return new WineInfo(prefix, version, null, path, arch);
        }
    }

    public static ArrayList<BundledWine> getBundledWines(Context context) {
        ArrayList<BundledWine> wines = new ArrayList<>();
        if (hasBundledArm64ecWine(context)) {
            wines.add(new BundledWine("ARM64EC Wine 10.14", "wine", "10.14", "arm64ec", ARM64EC_WINE_ASSET, false, true));
        }
        if (hasBundledAsset(context, BUNDLED_WINE_10_15_ASSET)) {
            wines.add(new BundledWine("Wine 10.15.2 (x86_64)", "wine", "10.15.2", null, BUNDLED_WINE_10_15_ASSET, true, false));
        }
        if (hasBundledAsset(context, BUNDLED_WINE_11_8_ASSET)) {
            wines.add(new BundledWine("Wine 11.8 (x86_64)", "wine", "11.8", null, BUNDLED_WINE_11_8_ASSET, true, false));
        }
        return wines;
    }

    private static boolean hasBundledAsset(Context context, String assetPath) {
        int slash = assetPath.lastIndexOf('/');
        String dir = slash >= 0 ? assetPath.substring(0, slash) : "";
        String name = slash >= 0 ? assetPath.substring(slash+1) : assetPath;
        try {
            String[] files = context.getAssets().list(dir);
            if (files != null) {
                for (String file : files) {
                    if (file.equals(name)) return true;
                }
            }
        }
        catch (Exception ignored) {}
        return false;
    }

    public static void prepareBundledX86WineAsync(Context context, BundledWine wine, Callback<WineInfo> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            WineInfo wineInfo = prepareBundledX86Wine(context, wine);
            if (callback != null) callback.call(wineInfo);
        });
    }

    /**
     * Installs a bundled x86_64 Wine without opening XServer/winecfg: the
     * prefix is generated by a headless "wineboot -u", then compressed into
     * container-pattern-<version>.tzst and moved next to the Wine directory.
     */
    public static void installBundledX86WineAsync(Context context, BundledWine wine, Callback<WineInfo> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            long startTime = System.currentTimeMillis();
            WineInfo result = null;
            try {
                result = prepareBundledX86Wine(context, wine);
                if (result != null) result = installWineHeadless(context, result);
            }
            catch (Throwable t) {
                Log.e("WineInstaller", "Bundled Wine installation crashed", t);
                result = null;
            }
            Log.i("WineInstaller", "Bundled Wine "+wine.identifier()+" install "+(result != null ? "succeeded" : "failed")+
                    " in "+(System.currentTimeMillis()-startTime)+" ms");
            if (callback != null) callback.call(result);
        });
    }

    /**
     * Generates the Wine prefix in the background and finishes the install
     * (write .update-timestamp, convert user symlinks, compress pattern, move
     * Wine directory into installed-wine). Restores the active container's
     * HOME symlink when done.
     */
    private static WineInfo installWineHeadless(Context context, WineInfo wineInfo) {
        RootFS rootFS = RootFS.find(context);
        File rootDir = rootFS.getRootDir();
        File installedWineDir = rootFS.getInstalledWineDir();
        File wineRoot = new File(wineInfo.path).getAbsoluteFile();
        if (!new File(wineRoot, "bin/wine").isFile()) {
            Log.w("WineInstaller", "Headless install: missing Wine binary in "+wineRoot);
            return null;
        }

        File finalDir = new File(installedWineDir, wineInfo.identifier());
        File patternFinal = new File(installedWineDir, "container-pattern-"+wineInfo.fullVersion()+".tzst");
        if (new File(finalDir, "bin/wine").isFile() && patternFinal.isFile()) {
            return wineInfoAt(wineInfo, finalDir);
        }
        boolean wineInPlace = samePath(wineRoot, finalDir);
        if (finalDir.exists() && !wineInPlace) {
            Log.w("WineInstaller", "Headless install: "+finalDir+" already exists");
            return null;
        }

        File homeLink = new File(rootDir, RootFS.HOME_PATH);
        String previousHomeTarget = null;
        boolean hadHomeSymlink = FileUtils.isSymlink(homeLink);
        if (hadHomeSymlink) previousHomeTarget = FileUtils.readSymlink(homeLink);
        else if (homeLink.exists()) {
            Log.w("WineInstaller", "Headless install: HOME path is not a symlink: "+homeLink);
            return null;
        }

        File preinstallDir = new File(installedWineDir, "preinstall");
        File workspaceDir = new File(preinstallDir, "container-pattern");
        FileUtils.delete(workspaceDir);
        if (!workspaceDir.mkdirs()) {
            Log.w("WineInstaller", "Headless install: could not create "+workspaceDir);
            return null;
        }
        FileUtils.symlink(workspaceDir.getAbsolutePath(), homeLink.getAbsolutePath());
        rootFS.setWinePath(wineRoot.getPath());
        ensureImageFsLink(context, rootFS);

        long startTime = System.currentTimeMillis();
        Log.i("WineInstaller", "Generating Wine prefix headlessly for "+wineInfo.identifier());
        try {
            EnvVars envVars = new EnvVars();
            envVars.put("WINEPREFIX", rootDir+RootFS.WINEPREFIX);
            envVars.put("WINEDLLOVERRIDES", "mscoree,mshtml=");
            envVars.put("WINEDEBUG", "-all");

            int status = runWineCommand(context, rootFS, "wine wineboot -u", envVars, 10*60*1000L);
            if (status != 0) {
                Log.w("WineInstaller", "Headless wineboot failed with status "+status);
                return null;
            }
            runWineCommand(context, rootFS, "wineserver -k", envVars, 60*1000L);
            sleep(500);

            File prefixDir = new File(workspaceDir, ".wine");
            if (!new File(prefixDir, "system.reg").isFile() || !new File(prefixDir, "user.reg").isFile()) {
                Log.w("WineInstaller", "Headless wineboot did not create a usable prefix at "+prefixDir);
                return null;
            }

            FileUtils.writeString(new File(prefixDir, ".update-timestamp"), "disable\n");
            replaceUserSymlinks(prefixDir);
            int removed = removeWineTempDlls(prefixDir);
            if (removed > 0) Log.i("WineInstaller", "Removed "+removed+" leftover Wine temp DLLs");

            File tempPattern = new File(preinstallDir, patternFinal.getName());
            FileUtils.delete(tempPattern);
            TarCompressorUtils.compress(TarCompressorUtils.Type.ZSTD, prefixDir, tempPattern, MainActivity.CONTAINER_PATTERN_COMPRESSION_LEVEL);
            if (!tempPattern.isFile() || tempPattern.length() == 0) {
                Log.w("WineInstaller", "Could not compress the generated Wine prefix");
                return null;
            }

            FileUtils.delete(patternFinal);
            if (!tempPattern.renameTo(patternFinal)) {
                Log.w("WineInstaller", "Could not move pattern to "+patternFinal);
                FileUtils.delete(tempPattern);
                return null;
            }
            if (!wineInPlace && !wineRoot.renameTo(finalDir)) {
                if (!FileUtils.copy(wineRoot, finalDir)) {
                    Log.w("WineInstaller", "Could not move Wine to "+finalDir);
                    FileUtils.delete(patternFinal);
                    return null;
                }
            }

            Log.i("WineInstaller", "Headless Wine prefix ready for "+wineInfo.identifier()+", pattern="+patternFinal.getName()+
                    " size="+patternFinal.length()+", elapsed="+(System.currentTimeMillis()-startTime)+" ms");
            return wineInfoAt(wineInfo, finalDir);
        }
        catch (Throwable t) {
            Log.e("WineInstaller", "Headless Wine prefix generation failed", t);
            return null;
        }
        finally {
            if (hadHomeSymlink) {
                String restoreTarget = chooseHomeRestoreTarget(homeLink, previousHomeTarget);
                if (restoreTarget != null) {
                    FileUtils.symlink(restoreTarget, homeLink.getAbsolutePath());
                }
                else if (FileUtils.isSymlink(homeLink)) {
                    FileUtils.delete(homeLink);
                }
            }
            else if (FileUtils.isSymlink(homeLink)) {
                FileUtils.delete(homeLink);
            }
            FileUtils.delete(workspaceDir);
            FileUtils.delete(preinstallDir);
        }
    }

    private static int runWineCommand(Context context, RootFS rootFS, String guestExecutable, EnvVars envVars, long timeoutMs) {
        XEnvironment environment = new XEnvironment(context, rootFS);
        final GuestProgramLauncherComponent launcher = new GuestProgramLauncherComponent();
        launcher.setBox64Preset(Box64Preset.STABILITY);
        launcher.setGuestExecutable(guestExecutable);
        launcher.setEnvVars(envVars);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger status = new AtomicInteger(-1);
        launcher.setTerminationCallback((value) -> {
            status.set(value);
            done.countDown();
        });
        environment.addComponent(launcher);
        environment.startEnvironmentComponents();
        try {
            if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                Log.w("WineInstaller", "Timed out running "+guestExecutable);
                launcher.stop();
                return -1;
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            launcher.stop();
            return -1;
        }
        return status.get();
    }

    /**
     * Restores the HOME symlink to the previous container user directory. A
     * symlink left by an older winecfg prefix generation points into the
     * deleted preinstall directory, so fall back to the latest xuser-N folder.
     */
    private static String chooseHomeRestoreTarget(File homeLink, String previousHomeTarget) {
        if (previousHomeTarget != null && !previousHomeTarget.isEmpty()) {
            File target = new File(previousHomeTarget);
            if (!target.isAbsolute()) target = new File(homeLink.getParentFile(), previousHomeTarget);
            if (target.isDirectory() && target.getName().startsWith(RootFS.USER+"-")) return previousHomeTarget;
        }
        File[] files = homeLink.getParentFile().listFiles();
        File latest = null;
        int latestId = -1;
        if (files != null) {
            for (File file : files) {
                if (!file.isDirectory() || FileUtils.isSymlink(file)) continue;
                String name = file.getName();
                if (!name.startsWith(RootFS.USER+"-")) continue;
                try {
                    int id = Integer.parseInt(name.substring(RootFS.USER.length()+1));
                    if (id > latestId) {
                        latestId = id;
                        latest = file;
                    }
                }
                catch (NumberFormatException ignored) {}
            }
        }
        return latest != null ? latest.getName() : null;
    }

    private static void replaceUserSymlinks(File prefixDir) {
        File userDir = new File(prefixDir, "drive_c/users/"+RootFS.USER);
        File[] userFiles = userDir.listFiles();
        if (userFiles == null) return;
        for (File userFile : userFiles) {
            if (FileUtils.isSymlink(userFile)) {
                String path = userFile.getPath();
                userFile.delete();
                (new File(path)).mkdirs();
            }
        }
    }

    private static int removeWineTempDlls(File prefixDir) {
        int removed = 0;
        File[] dirs = {
                new File(prefixDir, "drive_c/windows/system32"),
                new File(prefixDir, "drive_c/windows/syswow64")
        };
        Pattern pattern = Pattern.compile("dll[0-9a-fA-F]+\\.tmp");
        for (File dir : dirs) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File file : files) {
                if (file.isFile() && pattern.matcher(file.getName()).matches() && file.delete()) removed++;
            }
        }
        return removed;
    }

    private static boolean samePath(File first, File second) {
        try {
            return first.getCanonicalFile().equals(second.getCanonicalFile());
        }
        catch (IOException e) {
            return first.getAbsoluteFile().equals(second.getAbsoluteFile());
        }
    }

    private static WineInfo wineInfoAt(WineInfo source, File dir) {
        return new WineInfo(source.prefix, source.version, source.subversion, dir.getPath(), source.arch);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static WineInfo prepareBundledX86Wine(Context context, BundledWine wine) {
        RootFS rootFS = RootFS.find(context);
        File installedWineDir = rootFS.getInstalledWineDir();
        if (!installedWineDir.isDirectory() && !installedWineDir.mkdirs()) return null;

        File finalDir = new File(installedWineDir, wine.identifier());
        if (new File(finalDir, "bin/wine").isFile()) {
            return wine.wineInfo(finalDir.getPath());
        }

        File preinstall = new File(installedWineDir, "preinstall");
        FileUtils.delete(preinstall);
        File temp = new File(preinstall, "wine");
        if (!temp.mkdirs()) return null;

        boolean extracted = TarCompressorUtils.extract(
                wine.xz ? TarCompressorUtils.Type.XZ : TarCompressorUtils.Type.ZSTD,
                context, wine.asset, temp);
        if (!extracted) {
            FileUtils.delete(preinstall);
            return null;
        }

        File wineRoot = findWineRoot(temp, 0);
        if (wineRoot == null || !new File(wineRoot, "bin/wine").isFile()) {
            FileUtils.delete(preinstall);
            return null;
        }

        ensureImageFsLink(context, rootFS);
        String rootPath = rootFS.getRootDir().getPath();
        patchWinePrefixPaths(wineRoot, GLIBC_IMAGE_FS_PREFIX, rootPath);
        patchWinePrefixPaths(wineRoot, WINLATOR_IMAGE_FS_PREFIX, rootPath);
        chmodWineTree(wineRoot);
        return wine.wineInfo(wineRoot.getPath());
    }

    private static File findWineRoot(File dir, int depth) {
        if (dir == null || depth > 4) return null;
        if (new File(dir, "bin/wine").isFile()) return dir;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (!child.isDirectory()) continue;
                File found = findWineRoot(child, depth+1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void ensureImageFsLink(Context context, RootFS rootFS) {
        File rootDir = rootFS.getRootDir();
        File imageFs = new File(context.getFilesDir(), "imagefs");
        if (rootDir.isDirectory() && !imageFs.exists()) {
            FileUtils.symlink(rootDir.getAbsolutePath(), imageFs.getAbsolutePath());
        }
    }

    public static WineInfo getInstalledArm64ecWine(Context context) {
        File dir = new File(RootFS.find(context).getInstalledWineDir(), ARM64EC_IDENTIFIER);
        if (new File(dir, "bin/wine").isFile()) {
            return new WineInfo("wine", "10.14", null, dir.getPath(), "arm64ec");
        }
        return null;
    }

    public static void installBundledArm64ecWineAsync(Context context, Callback<WineInfo> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            WineInfo wineInfo = installBundledArm64ecWine(context);
            if (callback != null) callback.call(wineInfo);
        });
    }

    private static WineInfo installBundledArm64ecWine(Context context) {
        RootFS rootFS = RootFS.find(context);
        File installedWineDir = rootFS.getInstalledWineDir();
        if (!installedWineDir.isDirectory() && !installedWineDir.mkdirs()) return null;

        File finalDir = new File(installedWineDir, ARM64EC_IDENTIFIER);
        File pattern = new File(installedWineDir, "container-pattern-"+ARM64EC_FULL_VERSION+".tzst");
        if (finalDir.isDirectory() && new File(finalDir, "bin/wine").isFile()) {
            ensureArm64ecPattern(context, pattern);
            return new WineInfo("wine", "10.14", null, finalDir.getPath(), "arm64ec");
        }

        File preinstall = new File(installedWineDir, "preinstall");
        FileUtils.delete(preinstall);
        File temp = new File(preinstall, "wine");
        if (!temp.mkdirs()) return null;

        boolean extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context,
                ARM64EC_WINE_ASSET, temp);
        if (!extracted) {
            FileUtils.delete(preinstall);
            return null;
        }

        File wineRoot = new File(temp, "arm64ec-wine");
        if (!wineRoot.isDirectory()) wineRoot = temp;
        if (!new File(wineRoot, "bin/wine").isFile()) {
            FileUtils.delete(preinstall);
            return null;
        }

        String rootPath = rootFS.getRootDir().getPath();
        patchWinePrefixPaths(wineRoot, GLIBC_IMAGE_FS_PREFIX, rootPath);
        patchWinePrefixPaths(wineRoot, WINLATOR_IMAGE_FS_PREFIX, rootPath);
        chmodWineTree(wineRoot);

        if (finalDir.exists()) FileUtils.delete(finalDir);
        if (!wineRoot.renameTo(finalDir)) {
            if (!FileUtils.copy(wineRoot, finalDir)) {
                FileUtils.delete(preinstall);
                return null;
            }
        }
        FileUtils.delete(preinstall);

        if (!ensureArm64ecPattern(context, pattern)) {
            Log.w("WineInstaller", "ARM64EC container pattern asset is missing");
        }
        Log.i("WineInstaller", "Installed bundled ARM64EC Wine to "+finalDir.getAbsolutePath());
        return new WineInfo("wine", "10.14", null, finalDir.getPath(), "arm64ec");
    }

    private static boolean ensureArm64ecPattern(Context context, File pattern) {
        if (pattern.isFile() && pattern.length() > 0) return true;
        FileUtils.copy(context, ARM64EC_PATTERN_ASSET, pattern);
        return pattern.isFile() && pattern.length() > 0;
    }

    /**
     * The bundled ARM64EC Wine was built for the Winlator-Glibc image path.
     * Its ELF interpreters, RUNPATH and data paths must point at this app's rootfs.
     * Replacement is in place and requires the new path to be no longer than
     * the old one (it is shorter for normal Android app data paths).
     */
    private static void patchWinePrefixPaths(File wineRoot, String oldPrefix, String newPrefix) {
        byte[] oldBytes = oldPrefix.getBytes(StandardCharsets.UTF_8);
        byte[] newBytes = newPrefix.getBytes(StandardCharsets.UTF_8);
        if (newBytes.length > oldBytes.length) {
            Log.w("WineInstaller", "Root path is longer than baked-in path, cannot patch "+oldPrefix);
            return;
        }
        File[] roots = {
                new File(wineRoot, "bin"),
                new File(wineRoot, "lib/wine/aarch64-unix")
        };
        int patchedFiles = 0;
        for (File root : roots) {
            java.util.ArrayList<File> stack = new java.util.ArrayList<>();
            stack.add(root);
            while (!stack.isEmpty()) {
                File current = stack.remove(stack.size()-1);
                if (current.isDirectory()) {
                    File[] children = current.listFiles();
                    if (children != null) for (File child : children) stack.add(child);
                }
                else if (current.isFile() && current.length() < 64L*1024*1024) {
                    try {
                        byte[] data = readAllBytes(current);
                        if (indexOf(data, oldBytes, 0) < 0) continue;
                        if (patchNulTerminatedStrings(data, oldBytes, newBytes)) {
                            writeAllBytes(current, data);
                            patchedFiles++;
                        }
                    }
                    catch (IOException e) {
                        Log.w("WineInstaller", "Could not patch "+current.getAbsolutePath()+": "+e.getMessage());
                    }
                }
            }
        }
        Log.i("WineInstaller", "Patched "+patchedFiles+" ARM64EC Wine files ("+oldPrefix+" -> "+newPrefix+")");
    }

    private static boolean patchNulTerminatedStrings(byte[] data, byte[] oldBytes, byte[] newBytes) {
        boolean changed = false;
        int scan = 0;
        while (true) {
            int index = indexOf(data, oldBytes, scan);
            if (index < 0) break;
            int start = index;
            while (start > 0 && data[start-1] != 0) start--;
            int end = index;
            while (end < data.length && data[end] != 0) end++;

            ByteArrayOutputStream out = new ByteArrayOutputStream(end-start);
            int position = start;
            while (position < end) {
                int next = indexOf(data, oldBytes, position);
                if (next < 0 || next >= end) {
                    out.write(data, position, end-position);
                    break;
                }
                out.write(data, position, next-position);
                out.write(newBytes, 0, newBytes.length);
                position = next+oldBytes.length;
            }
            byte[] value = out.toByteArray();
            if (value.length <= end-start) {
                System.arraycopy(value, 0, data, start, value.length);
                Arrays.fill(data, start+value.length, end, (byte)0);
                changed = true;
            }
            scan = end+1;
        }
        return changed;
    }

    private static int indexOf(byte[] data, byte[] pattern, int from) {
        outer:
        for (int i = Math.max(0, from); i <= data.length-pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i+j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static byte[] readAllBytes(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int)file.length());
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static void writeAllBytes(File file, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }

    private static void chmodWineTree(File dir) {
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    FileUtils.chmod(child, 0755);
                    chmodWineTree(child);
                }
                else if (child.isFile()) {
                    FileUtils.chmod(child, 0755);
                }
            }
        }
        FileUtils.chmod(dir, 0755);
    }
}
