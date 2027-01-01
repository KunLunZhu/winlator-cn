package com.winlator.compat;

import com.winlator.container.Container;
import com.winlator.container.Shortcut;

import java.io.File;

/**
 * Uniform access to a shortcut's [Extra Data] block or a direct-launch
 * executable profile. Used by launch capture and startup recovery so both
 * launch paths get the same per-game profile behavior.
 */
public final class ProfileTarget {
    private final Shortcut shortcut;
    private final DirectProfile direct;

    private ProfileTarget(Shortcut shortcut, DirectProfile direct) {
        this.shortcut = shortcut;
        this.direct = direct;
    }

    public static ProfileTarget forShortcut(Shortcut shortcut) {
        return shortcut != null ? new ProfileTarget(shortcut, null) : null;
    }

    public static ProfileTarget forDirect(Container container, String execPath) {
        DirectProfile profile = DirectProfile.loadOrCreate(container, execPath);
        return profile != null ? new ProfileTarget(null, profile) : null;
    }

    public boolean isDirect() {
        return direct != null;
    }

    public Shortcut getShortcut() {
        return shortcut;
    }

    public DirectProfile getDirectProfile() {
        return direct;
    }

    public String getExtra(String name, String fallback) {
        if (direct != null) return direct.getExtra(name, fallback);
        return shortcut.getExtra(name, fallback);
    }

    public String getExtra(String name) {
        return getExtra(name, "");
    }

    public void putExtra(String name, String value) {
        if (direct != null) direct.putExtra(name, value);
        else shortcut.putExtra(name, value);
    }

    public void save() {
        if (direct != null) direct.save();
        else shortcut.saveData();
    }

    public String getPath() {
        if (shortcut != null) return shortcut.path;
        return direct != null ? direct.getExecPath() : null;
    }

    public String getName() {
        if (shortcut != null) return shortcut.name;
        String path = getPath();
        return path != null ? new File(path).getName() : "";
    }
}
