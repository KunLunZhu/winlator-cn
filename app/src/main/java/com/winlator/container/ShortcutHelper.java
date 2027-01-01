package com.winlator.container;

import com.winlator.core.FileUtils;
import com.winlator.core.StringUtils;
import com.winlator.core.WineUtils;

import java.io.File;
import java.util.Locale;

/** Creates/finds .desktop shortcuts for executables inside a container. */
public abstract class ShortcutHelper {
    public static Shortcut find(Container container, File exeFile) {
        if (container == null || exeFile == null || !exeFile.isFile()) return null;
        String dosPath = WineUtils.unixToDOSPath(exeFile.getPath(), container);
        File desktopDir = new File(container.getUserDir(), "Desktop");
        File[] files = desktopDir.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (!file.getName().endsWith(".desktop") || !file.isFile()) continue;
            Shortcut shortcut = new Shortcut(container, file);
            if (shortcut.path == null || shortcut.path.isEmpty()) continue;
            if (shortcut.path.equalsIgnoreCase(dosPath) || shortcut.path.replace('\\', '/').equalsIgnoreCase(dosPath.replace('\\', '/'))) {
                return shortcut;
            }
            if (shortcut.isLinkPath()) continue;
            File target = new File(shortcut.path.startsWith("/") ? shortcut.path : WineUtils.dosToUnixPath(shortcut.path, container));
            try {
                if (target.getCanonicalPath().equals(exeFile.getCanonicalPath())) return shortcut;
            }
            catch (Exception ignored) {}
        }
        return null;
    }

    public static Shortcut findOrCreate(Container container, File exeFile) {
        if (container == null || exeFile == null || !exeFile.isFile()) return null;
        Shortcut existing = find(container, exeFile);
        if (existing != null) return existing;

        File desktopDir = new File(container.getUserDir(), "Desktop");
        if (!desktopDir.isDirectory() && !desktopDir.mkdirs()) return null;

        String baseName = FileUtils.getBasename(exeFile.getName());
        baseName = StringUtils.clearReservedChars(baseName).trim();
        if (baseName.isEmpty()) baseName = "Game";
        String displayName = baseName;
        File desktopFile = new File(desktopDir, baseName+".desktop");
        for (int i = 2; desktopFile.exists(); i++) {
            baseName = FileUtils.getBasename(exeFile.getName()).trim();
            if (baseName.isEmpty()) baseName = "Game";
            baseName = StringUtils.clearReservedChars(baseName)+"_"+i;
            desktopFile = new File(desktopDir, baseName+".desktop");
        }
        String dosPath = WineUtils.unixToDOSPath(exeFile.getPath(), container).replace('\\', '/');
        String content = "[Desktop Entry]\n" +
                "Name="+displayName+"\n" +
                "Exec=wine \""+dosPath+"\"\n" +
                "Type=Application\n";
        if (!FileUtils.writeString(desktopFile, content)) return null;
        return new Shortcut(container, desktopFile);
    }
}
