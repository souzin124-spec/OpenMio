package me.mioclient;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

/** Colours and saved state (window, theme, pinned modules) of the new GUI. Saved to mio-fabric/kynex-gui.json */
public final class KynexTheme {

    private KynexTheme() {
    }

    public static final String[] ACCENT_NAMES = {"Mio", "Graphite", "Aurora", "Sakura", "Ember", "Mint", "Ocean", "Gold"};
    public static final int[] ACCENT_A = {
            0xFFE040FB, 0xFF9CA3AF, 0xFF38BDF8, 0xFFF472B6, 0xFFEF4444, 0xFF2DD4BF, 0xFF3B82F6, 0xFFFBBF24};
    public static final int[] ACCENT_B = {
            0xFF8B5CF6, 0xFFD1D5DB, 0xFF34D399, 0xFFFDA4AF, 0xFFF97316, 0xFF14B8A6, 0xFF6366F1, 0xFFFDE68A};

    public static boolean dark = true;
    public static int accent = 0;          // preset index, -1 = custom colour
    public static float hueA = 0.83f;
    public static float hueB = 0.73f;
    public static boolean oneColour = false;
    public static int layout = 0;          // 0 = sidebar, 1 = icon rail, 2 = top dock
    public static int size = 100;          // percent of the biggest window that fits
    public static int winX = -1;
    public static int winY = -1;
    public static int winW = 470;
    public static int winH = 300;
    public static final Set<String> pinned = new LinkedHashSet<>();

    private static boolean loaded = false;

    // ------------------------------------------------------------------ colours

    public static int a() {
        if (accent >= 0 && accent < ACCENT_A.length) return ACCENT_A[accent];
        return Color.HSBtoRGB(hueA, 0.85f, 1f) | 0xFF000000;
    }

    public static int b() {
        if (oneColour) return a();
        if (accent >= 0 && accent < ACCENT_B.length) return ACCENT_B[accent];
        return Color.HSBtoRGB(hueB, 0.85f, 1f) | 0xFF000000;
    }

    public static int window()  { return dark ? 0xF20F0F14 : 0xF4F5F5F9; }
    public static int sidebar() { return dark ? 0xF40A0A0E : 0xF4EBEBF1; }
    public static int card()    { return dark ? 0xFF15151B : 0xFFFFFFFF; }
    public static int cardHi()  { return dark ? 0xFF1C1C24 : 0xFFF0F0F6; }
    public static int field()   { return dark ? 0xFF1F1F28 : 0xFFE6E6EE; }
    public static int border()  { return dark ? 0xFF2A2A34 : 0xFFD5D5E0; }
    public static int text()    { return dark ? 0xFFF2F2F6 : 0xFF17171D; }
    public static int sub()     { return dark ? 0xFF8D8D9A : 0xFF6B6B79; }
    public static int off()     { return dark ? 0xFF3A3A46 : 0xFFC5C5D0; }

    // ------------------------------------------------------------------ save / load

    private static Path file() {
        return PresetHelper.path.resolve("kynex-gui.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path p = file();
            if (!Files.isRegularFile(p)) return;
            JsonObject o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
            dark = bool(o, "dark", dark);
            accent = num(o, "accent", accent);
            hueA = (float) num(o, "hueA", (int) (hueA * 1000)) / 1000f;
            hueB = (float) num(o, "hueB", (int) (hueB * 1000)) / 1000f;
            oneColour = bool(o, "oneColour", oneColour);
            layout = Math.max(0, Math.min(2, num(o, "layout", layout)));
            size = Math.max(60, Math.min(100, num(o, "size", size)));
            winX = num(o, "winX", winX);
            winY = num(o, "winY", winY);
            winW = num(o, "winW", winW);
            winH = num(o, "winH", winH);
            if (o.has("pinned") && o.get("pinned").isJsonArray()) {
                pinned.clear();
                for (JsonElement e : o.getAsJsonArray("pinned")) pinned.add(e.getAsString());
            }
        } catch (Throwable ignored) {
        }
    }

    public static void save() {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("dark", dark);
            o.addProperty("accent", accent);
            o.addProperty("hueA", (int) (hueA * 1000));
            o.addProperty("hueB", (int) (hueB * 1000));
            o.addProperty("oneColour", oneColour);
            o.addProperty("layout", layout);
            o.addProperty("size", size);
            o.addProperty("winX", winX);
            o.addProperty("winY", winY);
            o.addProperty("winW", winW);
            o.addProperty("winH", winH);
            JsonArray arr = new JsonArray();
            for (String s : pinned) arr.add(s);
            o.add("pinned", arr);
            Files.createDirectories(file().getParent());
            Files.writeString(file(), new GsonBuilder().setPrettyPrinting().create().toJson(o), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }

    public static void reset() {
        accent = 0;
        hueA = 0.83f;
        hueB = 0.73f;
        oneColour = false;
        dark = true;
        layout = 0;
        size = 100;
    }

    private static boolean bool(JsonObject o, String k, boolean d) {
        return o.has(k) ? o.get(k).getAsBoolean() : d;
    }

    private static int num(JsonObject o, String k, int d) {
        return o.has(k) ? o.get(k).getAsInt() : d;
    }
      }
