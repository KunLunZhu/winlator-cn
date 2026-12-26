package com.winlator.aidiag;

import android.content.Context;

import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.core.FileUtils;
import com.winlator.core.WineUtils;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Container configuration snapshots used before automatic changes and for manual undo. */
public abstract class AiSnapshotStore {
    public static class Snapshot {
        public String id;
        public int containerId;
        public String containerName;
        public String createdAt;
        public String reason;
        public String containerConfig;
        public int winVersionIndex = -1;
        public String winVersionDescription = "";
    }

    public static File getBaseDir(Context context) {
        File dir = new File(context.getFilesDir(), "ai-diagnostics/snapshots");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    private static File latestFile(Context context) {
        return new File(getBaseDir(context), "latest.json");
    }

    public static Snapshot save(Context context, Container container, String reason) throws Exception {
        container.saveData();
        Snapshot snapshot = new Snapshot();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        snapshot.id = stamp+"-c"+container.id+"-"+Long.toHexString(System.nanoTime());
        snapshot.containerId = container.id;
        snapshot.containerName = container.getName();
        snapshot.createdAt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());
        snapshot.reason = reason == null ? "" : reason;
        snapshot.containerConfig = FileUtils.readString(container.getConfigFile());
        AiChange.WinVersionInfo info = AiChange.readWinVersion(container);
        snapshot.winVersionIndex = info.index;
        snapshot.winVersionDescription = info.description;

        JSONObject json = toJson(snapshot);
        File file = new File(getBaseDir(context), snapshot.id+".json");
        if (!FileUtils.writeString(file, json.toString())) {
            throw new IllegalStateException("cannot write snapshot");
        }

        JSONObject latest = new JSONObject();
        latest.put("id", snapshot.id);
        latest.put("containerId", snapshot.containerId);
        latest.put("containerName", snapshot.containerName);
        latest.put("createdAt", snapshot.createdAt);
        latest.put("winVersionDescription", snapshot.winVersionDescription);
        FileUtils.writeString(latestFile(context), latest.toString());
        return snapshot;
    }

    public static Snapshot loadLatest(Context context) {
        try {
            File file = latestFile(context);
            if (!file.isFile()) return null;
            JSONObject latest = new JSONObject(FileUtils.readString(file));
            String id = latest.optString("id", "");
            if (id.isEmpty()) return null;
            return load(context, id);
        }
        catch (Exception e) {
            return null;
        }
    }

    public static Snapshot load(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        try {
            File file = new File(getBaseDir(context), id+".json");
            if (!file.isFile()) return null;
            return fromJson(new JSONObject(FileUtils.readString(file)));
        }
        catch (Exception e) {
            return null;
        }
    }

    public static void clearLatest(Context context) {
        latestFile(context).delete();
    }

    public static void restore(Context context, Snapshot snapshot) throws Exception {
        if (snapshot == null) throw new IllegalArgumentException("no snapshot");
        ContainerManager manager = new ContainerManager(context);
        Container container = manager.getContainerById(snapshot.containerId);
        if (container == null) throw new IllegalStateException("container not found");
        JSONObject config = new JSONObject(snapshot.containerConfig);
        container.loadData(config);
        if (snapshot.winVersionIndex >= 0) {
            WineUtils.setWinVersion(container, snapshot.winVersionIndex);
        }
        container.saveData();
    }

    public static String describe(Context context, Snapshot snapshot) {
        if (snapshot == null) return "";
        String version = snapshot.winVersionDescription.isEmpty() ? "" : " · "+snapshot.winVersionDescription;
        return snapshot.containerName+" · "+snapshot.createdAt+version;
    }

    public static JSONObject toJson(Snapshot snapshot) throws Exception {
        JSONObject json = new JSONObject();
        json.put("id", snapshot.id);
        json.put("containerId", snapshot.containerId);
        json.put("containerName", snapshot.containerName);
        json.put("createdAt", snapshot.createdAt);
        json.put("reason", snapshot.reason);
        json.put("containerConfig", snapshot.containerConfig);
        json.put("winVersionIndex", snapshot.winVersionIndex);
        json.put("winVersionDescription", snapshot.winVersionDescription);
        return json;
    }

    public static Snapshot fromJson(JSONObject json) throws Exception {
        Snapshot snapshot = new Snapshot();
        snapshot.id = json.getString("id");
        snapshot.containerId = json.optInt("containerId", 0);
        snapshot.containerName = json.optString("containerName", "");
        snapshot.createdAt = json.optString("createdAt", "");
        snapshot.reason = json.optString("reason", "");
        snapshot.containerConfig = json.getString("containerConfig");
        snapshot.winVersionIndex = json.optInt("winVersionIndex", -1);
        snapshot.winVersionDescription = json.optString("winVersionDescription", "");
        return snapshot;
    }
}
