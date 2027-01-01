package com.winlator.aidiag;

import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Build;
import android.text.TextUtils;

import com.winlator.core.GPUHelper;

import org.json.JSONObject;

/** Device, GPU and thermal facts added to exported diagnostics. */
public abstract class DeviceInfo {
    public static JSONObject collect(Context context) {
        JSONObject json = new JSONObject();
        try {
            json.put("manufacturer", nullToEmpty(Build.MANUFACTURER));
            json.put("model", nullToEmpty(Build.MODEL));
            json.put("device", nullToEmpty(Build.DEVICE));
            json.put("hardware", nullToEmpty(Build.HARDWARE));
            if (Build.VERSION.SDK_INT >= 31) {
                json.put("socManufacturer", nullToEmpty(Build.SOC_MANUFACTURER));
                json.put("socModel", nullToEmpty(Build.SOC_MODEL));
            }
            json.put("android", nullToEmpty(Build.VERSION.RELEASE));
            json.put("sdk", Build.VERSION.SDK_INT);
            json.put("abi", TextUtils.join(",", Build.SUPPORTED_ABIS));
            json.put("kernel", nullToEmpty(System.getProperty("os.version", "")));
            try {
                json.put("gpuRenderer", GPUHelper.glGetRenderer(context));
                json.put("gpuVendor", GPUHelper.glGetVendor(context));
                json.put("gpuVersion", GPUHelper.glGetVersion(context));
            }
            catch (Throwable ignored) {}
            try {
                Intent battery = context.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (battery != null) {
                    int rawTemp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                    if (rawTemp != Integer.MIN_VALUE) json.put("batteryTemperatureC", rawTemp / 10.0f);
                    int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    if (level >= 0 && scale > 0) json.put("batteryPercent", Math.round(level * 100f / scale));
                }
            }
            catch (Throwable ignored) {}
        }
        catch (Exception ignored) {}
        return json;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
