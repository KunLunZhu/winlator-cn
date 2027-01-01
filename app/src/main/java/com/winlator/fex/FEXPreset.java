package com.winlator.fex;

import androidx.annotation.NonNull;

/** Built-in FEX (x86/x86-64 emulator used by ARM64EC Wine) presets. */
public class FEXPreset {
    public static final String STABILITY = "STABILITY";
    public static final String COMPATIBILITY = "COMPATIBILITY";
    public static final String INTERMEDIATE = "INTERMEDIATE";
    public static final String PERFORMANCE = "PERFORMANCE";
    public static final String DEFAULT = COMPATIBILITY;

    public final String id;
    public final String name;

    public FEXPreset(String id, String name) {
        this.id = id;
        this.name = name;
    }

    @NonNull
    @Override
    public String toString() {
        return name;
    }
}
