package me.mioclient;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

/** Small drawing toolkit (rounded rectangles, gradients, pixel icons, text) shared by the GUI and the overlay. */
public final class KynexDraw {

    private KynexDraw() {
    }

    // ------------------------------------------------------------------ pixel icons (x = lit pixel)

    public static final String[] CROSSHAIR = {"..xxx..", ".x.x.x.", "x..x..x", "xxx.xxx", "x..x..x", ".x.x.x.", "..xxx.."};
    public static final String[] MOVEMENT = {"...x...", "....x..", "xxxxxx.", "....x..", "...x..."};
    public static final String[] EYE = {".xxxxx.", "x..x..x", "x.xxx.x", "x..x..x", ".xxxxx."};
    public static final String[] MONITOR = {"xxxxxxx", "x.....x", "x.....x", "xxxxxxx", "..xxx.."};
    public static final String[] PERSON = {"..xxx..", "..xxx..", ".......", ".xxxxx.", "xxxxxxx"};
    public static final String[] BOLT = {"...xx..", "..xx...", ".xxxxx.", "...xx..", "..xx..."};
    public static final String[] GRID = {"xxx.xxx", "x.x.x.x", "xxx.xxx", ".......", "xxx.xxx", "x.x.x.x", "xxx.xxx"};
    public static final String[] GEAR = {"x.xxx.x", ".xx.xx.", "xx...xx", "x.....x", "xx...xx", ".xx.xx.", "x.xxx.x"};
    public static final String[] PEOPLE = {".xx..xx", ".xx..xx", ".......", "xxxxxxx", "xxxxxxx"};
    public static final String[] FOLDER = {"xxx....", "x.xxxxx", "x.....x", "x.....x", "xxxxxxx"};
    public static final String[] STAR = {"...x...", "...x...", "xxxxxxx", ".xxxxx.", "..xxx..", ".xx.xx.", ".x...x."};
    public static final String[] CHEV_R = {"x..", ".x.", "..x", ".x.", "x.."};
    public static final String[] CHEV_D = {"x...x", ".x.x.", "..x.."};
    public static final String[] MOON = {"..xxx..", ".xx....", "xx.....", "xx.....", ".xx...x", "..xxxx."};
    public static final String[] SUN = {"x..x..x", ".x.x.x.", "..xxx..", "xxxxxxx", "..xxx..", ".x.x.x.", "x..x..x"};
    public static final String[] SEARCH = {".xxx...", "x...x..", "x...x..", "x...x..", ".xxx...", ".....x.", "......x"};
    public static final String[] CLOSE = {"x...x", ".x.x.", "..x..", ".x.x.", "x...x"};
    public static final String[] HOLD = {"x.x.x", "x.x.x", "xxxxx", ".xxx.", ".xxx."};
    public static final String[] TOGGLE = {"xxxxxxx", "x.....x", "x..xx.x", "x..xx.x", "x.....x", "xxxxxxx"};

    public static void icon(DrawContext c, String[] p, int x, int y, int color) {
        for (int row = 0; row < p.length; row++) {
            String line = p[row];
            for (int col = 0; col < line.length(); col++) {
                if (line.charAt(col) == 'x') c.fill(x + col, y + row, x + col + 1, y + row + 1, color);
            }
        }
    }

    public static int iconW(String[] p) {
        return p[0].length();
    }

    public static int iconH(String[] p) {
        return p.length;
    }

    // ------------------------------------------------------------------ colours

    public static int mix(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a = (int) (((c1 >>> 24) & 255) * (1 - t) + ((c2 >>> 24) & 255) * t);
        int r = (int) (((c1 >> 16) & 255) * (1 - t) + ((c2 >> 16) & 255) * t);
        int g = (int) (((c1 >> 8) & 255) * (1 - t) + ((c2 >> 8) & 255) * t);
        int b = (int) ((c1 & 255) * (1 - t) + (c2 & 255) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static int alpha(int color, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (color & 0xFFFFFF);
    }

    // ------------------------------------------------------------------ shapes

    private static int inset(int r, int i) {
        double dy = r - i - 0.5;
        return r - (int) Math.round(Math.sqrt(Math.max(0, r * r - dy * dy)));
    }

    /** Filled rounded rectangle. */
    public static void round(DrawContext c, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0) return;
        r = Math.min(r, Math.min(w, h) / 2);
        if (r <= 0) {
            c.fill(x, y, x + w, y + h, color);
            return;
        }
        c.fill(x, y + r, x + w, y + h - r, color);
        for (int i = 0; i < r; i++) {
            int in = inset(r, i);
            c.fill(x + in, y + i, x + w - in, y + i + 1, color);
            c.fill(x + in, y + h - i - 1, x + w - in, y + h - i, color);
        }
    }

    /** 1px rounded outline. */
    public static void ring(DrawContext c, int x, int y, int w, int h, int r, int color) {
        if (w <= 2 || h <= 2) return;
        r = Math.min(r, Math.min(w, h) / 2);
        if (r <= 0) {
            c.fill(x, y, x + w, y + 1, color);
            c.fill(x, y + h - 1, x + w, y + h, color);
            c.fill(x, y + 1, x + 1, y + h - 1, color);
            c.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
            return;
        }
        c.fill(x + r, y, x + w - r, y + 1, color);
        c.fill(x + r, y + h - 1, x + w - r, y + h, color);
        c.fill(x, y + r, x + 1, y + h - r, color);
        c.fill(x + w - 1, y + r, x + w, y + h - r, color);
        for (int i = 0; i < r; i++) {
            int in = inset(r, i);
            int prev = i == 0 ? r : inset(r, i - 1);
            int to = Math.max(in + 1, prev);
            c.fill(x + in, y + i, x + to, y + i + 1, color);
            c.fill(x + w - to, y + i, x + w - in, y + i + 1, color);
            c.fill(x + in, y + h - i - 1, x + to, y + h - i, color);
            c.fill(x + w - to, y + h - i - 1, x + w - in, y + h - i, color);
        }
    }

    public static void circle(DrawContext c, int cx, int cy, int r, int color) {
        round(c, cx - r, cy - r, r * 2, r * 2, r, color);
    }

    /** Horizontal gradient made of short strips. */
    public static void hGrad(DrawContext c, int x, int y, int w, int h, int c1, int c2) {
        if (w <= 0) return;
        int step = 3;
        for (int i = 0; i < w; i += step) {
            int sw = Math.min(step, w - i);
            c.fill(x + i, y, x + i + sw, y + h, mix(c1, c2, (i + sw / 2f) / w));
        }
    }

    // ------------------------------------------------------------------ text

    public static TextRenderer font() {
        return MinecraftClient.getInstance().textRenderer;
    }

    public static int w(String s) {
        return font().getWidth(s);
    }

    public static void text(DrawContext c, String s, int x, int y, int color) {
        c.drawText(font(), s, x, y, color, false);
    }

    public static void textR(DrawContext c, String s, int right, int y, int color) {
        c.drawText(font(), s, right - w(s), y, color, false);
    }

    public static void textC(DrawContext c, String s, int cx, int y, int color) {
        c.drawText(font(), s, cx - w(s) / 2, y, color, false);
    }

    public static String fit(String s, int maxW) {
        if (w(s) <= maxW) return s;
        String dots = "..";
        int n = s.length();
        while (n > 0 && w(s.substring(0, n)) + w(dots) > maxW) n--;
        return s.substring(0, n) + dots;
    }
                   }
