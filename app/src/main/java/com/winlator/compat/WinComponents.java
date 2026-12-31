package com.winlator.compat;

import android.content.Context;

import com.winlator.core.FileUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Runtime metadata for Windows components. Built-in entries live in the APK
 * asset; components installed from an offline package add entries to a file
 * next to the installed archive.
 */
public abstract class WinComponents {
    public static final String DEFAULT_DESTINATION = "windows";
    private static final String ASSET_JSON = "wincomponents/wincomponents.json";

    public static class Source {
        public final boolean asset;
        public final File file;
        public final String assetPath;

        Source(boolean asset, File file, String assetPath) {
            this.asset = asset;
            this.file = file;
            this.assetPath = assetPath;
        }
    }

    public static synchronized JSONObject readJson(Context context) {
        JSONObject result = new JSONObject();
        try {
            JSONObject asset = new JSONObject(FileUtils.readString(context, ASSET_JSON));
            java.util.Iterator<String> keys = asset.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                result.put(key, asset.optJSONObject(key));
            }
        }
        catch (Exception ignored) {}

        File extra = new File(getComponentDir(context), "wincomponents.json");
        if (extra.isFile()) {
            try {
                JSONObject data = new JSONObject(FileUtils.readString(extra));
                java.util.Iterator<String> keys = data.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject meta = data.optJSONObject(key);
                    if (meta != null) result.put(key, meta);
                }
            }
            catch (Exception ignored) {}
        }
        return result;
    }

    public static File getComponentDir(Context context) {
        File dir = new File(context.getFilesDir(), "installed_components/wincomponents");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    public static Source getSource(Context context, String identifier) {
        File file = new File(getComponentDir(context), identifier+".tzst");
        if (file.isFile()) return new Source(false, file, null);
        String assetPath = "wincomponents/"+identifier+".tzst";
        try {
            context.getAssets().open(assetPath).close();
            return new Source(true, null, assetPath);
        }
        catch (IOException e) {
            return null;
        }
    }

    public static JSONObject getMeta(Context context, String identifier) {
        JSONObject json = readJson(context);
        JSONObject meta = json.optJSONObject(identifier);
        if (meta == null) meta = new JSONObject();
        return meta;
    }

    public static String getDestination(JSONObject meta) {
        String destination = meta != null ? meta.optString("destination", DEFAULT_DESTINATION) : DEFAULT_DESTINATION;
        if (destination.equals("drive_c") || destination.equals("rootfs")) return destination;
        return DEFAULT_DESTINATION;
    }

    public static String sha256(Source source, Context context) {
        if (source == null) return "";
        InputStream input = null;
        try {
            input = source.asset ? context.getAssets().open(source.assetPath) : new FileInputStream(source.file);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) > 0) digest.update(buffer, 0, read);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        }
        catch (Exception e) {
            return "";
        }
        finally {
            if (input != null) try { input.close(); } catch (IOException ignored) {}
        }
    }

    public static String sha256(File file) {
        if (file == null || !file.isFile()) return "";
        try (InputStream input = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) > 0) digest.update(buffer, 0, read);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        }
        catch (Exception e) {
            return "";
        }
    }

    /** Maps a missing DLL reported by Wine to the component that supplies it. */
    public static String componentForDll(String dll) {
        if (dll == null) return "";
        String name = dll.trim().toLowerCase(Locale.ROOT);
        if (name.endsWith(".dll")) name = name.substring(0, name.length()-4);
        if (name.startsWith("msvcr80") || name.startsWith("msvcp80") || name.startsWith("msvcm80") ||
                name.equals("atl80") || name.equals("vcomp80") || name.startsWith("mfc80")) return "vcrun2005";
        if (name.startsWith("msvcr90") || name.startsWith("msvcp90") || name.startsWith("msvcm90") ||
                name.equals("atl90") || name.equals("vcomp90") || name.startsWith("mfc90")) return "vcrun2008";
        if (name.startsWith("msvcr100") || name.startsWith("msvcp100") || name.equals("atl100") ||
                name.startsWith("vcomp100") || name.startsWith("mfc100")) return "vcrun2010";
        if (name.startsWith("msvcr110") || name.startsWith("msvcp110") || name.startsWith("vcomp110") ||
                name.startsWith("mfc110")) return "vcrun2012";
        if (name.startsWith("msvcr120") || name.startsWith("msvcp120") || name.startsWith("vcomp120") ||
                name.startsWith("mfc120")) return "vcrun2013";
        if (name.startsWith("vcruntime140") || name.startsWith("msvcp140") || name.startsWith("concrt140") ||
                name.startsWith("vcomp140") || name.startsWith("vcamp140") || name.startsWith("vccorlib140") ||
                name.startsWith("mfc140")) return "vcrun2022";
        if (name.startsWith("d3dx9") || name.startsWith("d3dx10") || name.startsWith("d3dx11") ||
                name.startsWith("d3dcompiler") || name.startsWith("d3dcsx")) return "direct3d";
        if (name.startsWith("xaudio") || name.startsWith("x3daudio") || name.startsWith("xactengine") ||
                name.startsWith("xapofx")) return "xaudio";
        if (name.equals("dsound")) return "directsound";
        if (name.startsWith("dmusic") || name.startsWith("dmime") || name.startsWith("dmloader") ||
                name.startsWith("dmstyle") || name.startsWith("dmsynth") || name.startsWith("dmband") ||
                name.startsWith("dmcompos") || name.startsWith("dmcompo") || name.startsWith("dswave") ||
                name.startsWith("dmscript")) return "directmusic";
        if (name.equals("wmvcore") || name.equals("wmadmod") || name.equals("wmvdecod") ||
                name.equals("wmasf") || name.startsWith("mfplat") || name.startsWith("mfreadwrite") ||
                name.equals("msmpeg2vdec") || name.equals("mf.dll")) return "wmdecoder";
        if (name.equals("quartz") || name.equals("qasf") || name.equals("qcap") || name.equals("qdvd") ||
                name.equals("qedit") || name.equals("amstream")) return "directshow";
        if (name.startsWith("dplay") || name.startsWith("dpnet") || name.startsWith("dpmodemx") ||
                name.startsWith("dpnh") || name.startsWith("dpwsockx")) return "directplay";
        if (name.equals("mscoree") || name.startsWith("mscorlc") || name.startsWith("mscorlib") ||
                name.startsWith("mscorwks") || name.startsWith("clr")) return "dotnet";
        if (name.startsWith("openal32")) return "openal";
        return "";
    }
}
