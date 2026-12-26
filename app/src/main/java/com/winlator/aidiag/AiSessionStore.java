package com.winlator.aidiag;

import android.content.Context;

import com.winlator.core.FileUtils;

import org.json.JSONObject;

import java.io.File;

public abstract class AiSessionStore {
    private static File getFile(Context context) {
        File dir = new File(context.getFilesDir(), "ai-diagnostics");
        if (!dir.isDirectory()) dir.mkdirs();
        return new File(dir, "session.json");
    }

    public static AiSession load(Context context) {
        try {
            File file = getFile(context);
            if (!file.isFile()) return null;
            return AiSession.fromJson(new JSONObject(FileUtils.readString(file)));
        }
        catch (Exception e) {
            return null;
        }
    }

    public static boolean save(Context context, AiSession session) {
        try {
            return FileUtils.writeString(getFile(context), session.toJson().toString());
        }
        catch (Exception e) {
            return false;
        }
    }

    public static void clear(Context context) {
        getFile(context).delete();
    }
}
