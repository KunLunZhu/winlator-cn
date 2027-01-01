package com.winlator.fex;

import android.content.Context;

import com.winlator.R;
import com.winlator.core.EnvVars;

import java.util.ArrayList;

/** Environment variables for FEXCore. Values follow FEX's documented FEX_* switches. */
public abstract class FEXPresetManager {
    public static EnvVars getEnvVars(Context context, String id) {
        EnvVars envVars = new EnvVars();
        envVars.put("FEX_TSOENABLED", "1");
        envVars.put("FEX_VECTORTSOENABLED", "0");
        envVars.put("FEX_HALFBARRIERTSOENABLED", "1");
        envVars.put("FEX_MEMCPYSETTSOENABLED", "0");
        envVars.put("FEX_X87REDUCEDPRECISION", "0");
        envVars.put("FEX_MULTIBLOCK", "1");
        envVars.put("FEX_MAXINST", "5000");
        envVars.put("FEX_HOSTFEATURES", "off");
        envVars.put("FEX_SMALLTSCSCALE", "1");
        envVars.put("FEX_SMC_CHECKS", "mtrack");
        envVars.put("FEX_VOLATILEMETADATA", "1");
        envVars.put("FEX_MONOHACKS", "1");
        envVars.put("FEX_HIDEHYPERVISORBIT", "0");
        envVars.put("FEX_DISABLEL2CACHE", "0");
        envVars.put("FEX_DYNAMICL1CACHE", "0");

        if (FEXPreset.STABILITY.equals(id)) {
            envVars.put("FEX_TSOENABLED", "1");
            envVars.put("FEX_SMC_CHECKS", "mtrack");
            envVars.put("FEX_MULTIBLOCK", "0");
            envVars.put("FEX_HALFBARRIERTSOENABLED", "1");
        }
        else if (FEXPreset.COMPATIBILITY.equals(id)) {
            envVars.put("FEX_TSOENABLED", "1");
            envVars.put("FEX_SMC_CHECKS", "mtrack");
            envVars.put("FEX_MULTIBLOCK", "1");
        }
        else if (FEXPreset.INTERMEDIATE.equals(id)) {
            envVars.put("FEX_TSOENABLED", "1");
            envVars.put("FEX_SMC_CHECKS", "mtrack");
            envVars.put("FEX_MULTIBLOCK", "1");
            envVars.put("FEX_MONOHACKS", "0");
        }
        else if (FEXPreset.PERFORMANCE.equals(id)) {
            envVars.put("FEX_TSOENABLED", "0");
            envVars.put("FEX_SMC_CHECKS", "none");
            envVars.put("FEX_MULTIBLOCK", "1");
            envVars.put("FEX_HALFBARRIERTSOENABLED", "0");
            envVars.put("FEX_VOLATILEMETADATA", "0");
        }
        return envVars;
    }

    public static ArrayList<FEXPreset> getPresets(Context context) {
        ArrayList<FEXPreset> presets = new ArrayList<>();
        presets.add(new FEXPreset(FEXPreset.STABILITY, context.getString(R.string.stability)));
        presets.add(new FEXPreset(FEXPreset.COMPATIBILITY, context.getString(R.string.compatibility)));
        presets.add(new FEXPreset(FEXPreset.INTERMEDIATE, context.getString(R.string.intermediate)));
        presets.add(new FEXPreset(FEXPreset.PERFORMANCE, context.getString(R.string.performance)));
        return presets;
    }

    public static FEXPreset getPreset(Context context, String id) {
        if (id == null || id.isEmpty()) id = FEXPreset.DEFAULT;
        for (FEXPreset preset : getPresets(context)) if (preset.id.equals(id)) return preset;
        return getPreset(context, FEXPreset.DEFAULT);
    }
}
