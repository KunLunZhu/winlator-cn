package com.winlator.compat;

import android.content.Context;

import com.winlator.R;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;

/**
 * Human-friendly catalog for the Windows component manager. Entries use the
 * existing wincomponents mechanism so they can be enabled per game or per
 * container without changing the shortcut format.
 */
public abstract class ComponentCatalog {
    public static class Item {
        public final String id;
        public final String category;
        public final int titleRes;
        public final int descRes;
        public final String titleOverride;
        public final String descOverride;

        Item(String id, String category, int titleRes, int descRes, String titleOverride, String descOverride) {
            this.id = id;
            this.category = category;
            this.titleRes = titleRes;
            this.descRes = descRes;
            this.titleOverride = titleOverride;
            this.descOverride = descOverride;
        }

        public String getTitle(Context context) {
            if (titleOverride != null && !titleOverride.isEmpty()) return titleOverride;
            return titleRes != 0 ? context.getString(titleRes) : id;
        }

        public String getDescription(Context context) {
            if (descOverride != null && !descOverride.isEmpty()) return descOverride;
            return descRes != 0 ? context.getString(descRes) : "";
        }
    }

    public static ArrayList<Item> getItems(Context context) {
        ArrayList<Item> items = new ArrayList<>();
        HashSet<String> known = new HashSet<>();

        add(items, known, "vcrun2005", "runtime", R.string.vcrun2005, R.string.component_desc_vcrun2005);
        add(items, known, "vcrun2008", "runtime", R.string.vcrun2008, R.string.component_desc_vcrun);
        add(items, known, "vcrun2010", "runtime", R.string.component_title_vcrun2010, R.string.component_desc_vcrun);
        add(items, known, "vcrun2012", "runtime", R.string.vcrun2012, R.string.component_desc_vcrun);
        add(items, known, "vcrun2013", "runtime", R.string.vcrun2013, R.string.component_desc_vcrun);
        add(items, known, "vcrun2022", "runtime", R.string.vcrun2022, R.string.component_desc_vcrun2022);
        add(items, known, "dotnet", "runtime", R.string.dotnet, R.string.component_desc_dotnet);

        add(items, known, "direct3d", "directx", R.string.component_title_direct3d, R.string.component_desc_direct3d);
        add(items, known, "directshow", "directx", R.string.component_title_directshow, R.string.component_desc_directshow);
        add(items, known, "xaudio", "directx", R.string.component_title_xaudio, R.string.component_desc_xaudio);
        add(items, known, "directsound", "directx", R.string.component_title_directsound, R.string.component_desc_directsound);
        add(items, known, "directmusic", "directx", R.string.component_title_directmusic, R.string.component_desc_directmusic);
        add(items, known, "directplay", "directx", R.string.component_title_directplay, R.string.component_desc_directplay);

        add(items, known, "wmdecoder", "media", R.string.component_title_wmdecoder, R.string.component_desc_wmdecoder);
        add(items, known, "gstcodecs", "media", R.string.gstcodecs, R.string.component_desc_gstcodecs);

        add(items, known, "fonts", "fonts", R.string.fonts, R.string.component_desc_fonts);
        add(items, known, "nls", "fonts", R.string.nls, R.string.component_desc_nls);

        JSONObject extra = WinComponents.readJson(context);
        Iterator<String> keys = extra.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            if (known.contains(id)) continue;
            JSONObject meta = extra.optJSONObject(id);
            if (meta == null) continue;
            String title = meta.optString("title", meta.optString("name", id));
            String version = meta.optString("version", "");
            if (!version.isEmpty()) title += " "+version;
            items.add(new Item(id, "offline", 0, 0, title, meta.optString("description", "")));
        }
        return items;
    }

    private static void add(ArrayList<Item> items, HashSet<String> known, String id, String category,
                            int titleRes, int descRes) {
        items.add(new Item(id, category, titleRes, descRes, null, null));
        known.add(id);
    }

    public static String categoryTitle(Context context, String category) {
        switch (category) {
            case "runtime": return context.getString(R.string.component_category_runtime);
            case "directx": return context.getString(R.string.component_category_directx);
            case "media": return context.getString(R.string.component_category_media);
            case "fonts": return context.getString(R.string.component_category_fonts);
            default: return context.getString(R.string.component_category_offline);
        }
    }

    public static String recommendationForDll(Context context, String dll) {
        String component = WinComponents.componentForDll(dll);
        if (component.isEmpty()) return "";
        for (Item item : getItems(context)) {
            if (item.id.equals(component)) return item.getTitle(context);
        }
        return component;
    }
}
