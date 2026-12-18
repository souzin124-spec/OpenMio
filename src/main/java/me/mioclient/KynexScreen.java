package me.mioclient;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.mioclient.api.Category;
import me.mioclient.api.Keybind;
import me.mioclient.api.Setting;
import me.mioclient.module.Module;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * The new GUI: floating window, category sidebar (or icon rail / top dock), module cards with
 * inline settings, search, pinned modules, friends, configs and a theme popup.
 * Layout and behaviour follow the reference video.
 */
public final class KynexScreen extends Screen implements SearchHelper_4 {

    private enum View { CATEGORY, FRIENDS, CONFIGS }

    private enum Filter { ALL, ENABLED, PINNED }

    private interface Act {
        void run(int mx, int my, int btn);
    }

    private interface Drag {
        void run(int mx, int my);
    }

    private static final class Zone {
        final int x, y, w, h;
        final Act click;
        final Drag drag;

        Zone(int x, int y, int w, int h, Act click, Drag drag) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.click = click;
            this.drag = drag;
        }

        boolean has(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private static final class Nav {
        final String label;
        final String[] icon;
        final View view;
        final Category cat;

        Nav(String label, String[] icon, View view, Category cat) {
            this.label = label;
            this.icon = icon;
            this.view = view;
            this.cat = cat;
        }
    }

    private static final int R_BIND = 0, R_BOOL = 1, R_NUM = 2, R_ENUM = 3, R_STR = 4, R_COLOR = 5,
            R_INFO = 6, R_CH = 7, R_CS = 8, R_CB = 9;

    private static final class Row {
        final int kind;
        final Setting<?> s;

        Row(int kind, Setting<?> s) {
            this.kind = kind;
            this.s = s;
        }

        int height() {
            return kind >= R_CH ? 14 : 18;
        }
    }

    private static final int HEAD = 40;
    private static final Category[] CATS = {
            Category.COMBAT, Category.MOVEMENT, Category.RENDER, Category.PLAYER,
            Category.EXPLOIT, Category.MISC, Category.CLIENT, Category.HUD};

    // ---- state
    private View view = View.CATEGORY;
    private Category category = Category.COMBAT;
    private Filter filter = Filter.ALL;
    private final List<Nav> navs = new ArrayList<>();
    private final StringBuilder search = new StringBuilder();
    private final Set<Module> expanded = new HashSet<>();
    private final Set<Setting<?>> colorOpen = new HashSet<>();
    private final Map<Module, Float> anim = new HashMap<>();
    private Module bindingModule;
    private boolean themeOpen;

    // text input
    private StringBuilder focusBuf;
    private java.lang.Runnable focusCommit;

    // pages
    private final StringBuilder cfgName = new StringBuilder();
    private final StringBuilder friendName = new StringBuilder();
    private String status = "";

    // scrolling
    private float scroll;
    private float scrollTarget;
    private int contentHeight;

    // geometry
    private int wx, wy, ww, wh, navW, cx0, cw0, vpX, vpY, vpW, vpH;
    private int cntAll, cntOn, cntPin;

    // input bookkeeping
    private final List<Zone> zones = new ArrayList<>();
    private int[] clip;
    private Zone dragZone;
    private Zone pressed;
    private int pressBtn, pressX, pressY;
    private boolean pressInViewport;
    private boolean scrollDragging;
    private int dragOffX, dragOffY;
    private boolean windowDirty;
    private long lastNanos = System.nanoTime();

    public KynexScreen() {
        super(Text.literal("Mio"));
        KynexTheme.load();
        for (Category c : CATS) {
            navs.add(new Nav(c.getName(), iconFor(c), View.CATEGORY, c));
        }
        navs.add(new Nav("Friends", KynexDraw.PEOPLE, View.FRIENDS, null));
        navs.add(new Nav("Configs", KynexDraw.FOLDER, View.CONFIGS, null));
    }

    private static String[] iconFor(Category c) {
        switch (c) {
            case COMBAT: return KynexDraw.CROSSHAIR;
            case MOVEMENT: return KynexDraw.MOVEMENT;
            case RENDER: return KynexDraw.EYE;
            case PLAYER: return KynexDraw.PERSON;
            case EXPLOIT: return KynexDraw.BOLT;
            case MISC: return KynexDraw.GRID;
            case CLIENT: return KynexDraw.GEAR;
            default: return KynexDraw.MONITOR;
        }
    }

    // ------------------------------------------------------------------ colours (short names)

    private static int cText() { return KynexTheme.text(); }
    private static int cSub() { return KynexTheme.sub(); }
    private static int cCard() { return KynexTheme.card(); }
    private static int cField() { return KynexTheme.field(); }
    private static int cBorder() { return KynexTheme.border(); }
    private static int cA() { return KynexTheme.a(); }
    private static int cB() { return KynexTheme.b(); }
    private static int cMid() { return KynexDraw.mix(KynexTheme.a(), KynexTheme.b(), 0.5f); }

    // ------------------------------------------------------------------ helpers: zones

    private void zone(int x, int y, int w, int h, Act click) {
        zoneDrag(x, y, w, h, click, null);
    }

    private void zoneDrag(int x, int y, int w, int h, Act click, Drag drag) {
        if (clip != null) {
            int x1 = Math.max(x, clip[0]);
            int y1 = Math.max(y, clip[1]);
            int x2 = Math.min(x + w, clip[2]);
            int y2 = Math.min(y + h, clip[3]);
            if (x2 <= x1 || y2 <= y1) return;
            x = x1;
            y = y1;
            w = x2 - x1;
            h = y2 - y1;
        }
        zones.add(new Zone(x, y, w, h, click, drag));
    }

    private boolean hover(int x, int y, int w, int h) {
        return curMx >= x && curMx < x + w && curMy >= y && curMy < y + h
                && (clip == null || (curMx >= clip[0] && curMx < clip[2] && curMy >= clip[1] && curMy < clip[3]));
    }

    private int curMx, curMy;

    // ------------------------------------------------------------------ module access

    private List<Module> allModules() {
        List<Module> out = new ArrayList<>();
        for (Module m : BaritoneHelper_3.keyPearlSearchHelper4.getRegistry()) {
            out.add(m);
        }
        return out;
    }

    private static boolean isPinned(Module m) {
        return KynexTheme.pinned.contains(m.getName());
    }

    private int countCategory(Category c) {
        int n = 0;
        for (Module m : allModules()) if (m.getCategory() == c) n++;
        return n;
    }

    private int navCount(Nav n) {
        if (n.cat != null) return countCategory(n.cat);
        if (n.view == View.FRIENDS) return BaritoneHelper_3.searchHelper4_14.getRegistry().size();
        try {
            return presets().getRegistry().size();
        } catch (Throwable t) {
            return 0;
        }
    }

    private PresetHelperSearchHelper4_2 presets() {
        return BaritoneHelper_3.presetHelper.getPresetHelperSearchHelper4_273(PresetHelperMode.MODULES);
    }

    private void toggleModule(Module m) {
        if (m.isToggled()) m.disable();
        else m.enable();
    }

    private void togglePin(Module m) {
        if (!KynexTheme.pinned.remove(m.getName())) KynexTheme.pinned.add(m.getName());
        KynexTheme.save();
    }

    // ------------------------------------------------------------------ layout

    private void layoutWindow() {
        int maxW = Math.max(240, width - 8);
        int maxH = Math.max(180, height - 8);
        ww = Math.max(240, Math.min(KynexTheme.winW, maxW));
        wh = Math.max(180, Math.min(KynexTheme.winH, maxH));
        int dock = KynexTheme.layout == 2 ? 32 : 0;
        if (KynexTheme.winX < 0 || KynexTheme.winY < 0) {
            KynexTheme.winX = (width - ww) / 2;
            KynexTheme.winY = Math.max(dock + 4, (height - wh) / 2);
        }
        wx = Math.max(0, Math.min(KynexTheme.winX, Math.max(0, width - ww)));
        wy = Math.max(dock + 2, Math.min(KynexTheme.winY, Math.max(dock + 2, height - wh)));
        navW = KynexTheme.layout == 0 ? 112 : KynexTheme.layout == 1 ? 30 : 0;
        cx0 = wx + navW;
        cw0 = ww - navW;
        vpX = cx0 + 8;
        vpY = wy + 50;
        vpW = cw0 - 16;
        vpH = wh - 50 - 14;
    }

    // ------------------------------------------------------------------ render

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.1f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;
        curMx = mx;
        curMy = my;
        zones.clear();
        clip = null;

        c.fill(0, 0, width, height, 0x70000000);
        layoutWindow();

        // smooth scrolling
        scroll += (scrollTarget - scroll) * Math.min(1f, dt * 16f);
        if (Math.abs(scrollTarget - scroll) < 0.3f) scroll = scrollTarget;

        // lowest priority zone: dragging the window by its header
        zoneDrag(wx, wy, ww, 36, (x, y, b) -> {
            dragOffX = x - wx;
            dragOffY = y - wy;
        }, (x, y) -> {
            KynexTheme.winX = x - dragOffX;
            KynexTheme.winY = y - dragOffY;
            windowDirty = true;
        });

        List<Module> base = baseList();
        cntAll = base.size();
        cntOn = 0;
        cntPin = 0;
        for (Module m : base) {
            if (m.isToggled()) cntOn++;
            if (isPinned(m)) cntPin++;
        }

        drawWindowBody(c);
        drawNav(c);
        drawHeader(c);

        if (view == View.CATEGORY) drawModules(c, base, dt);
        else if (view == View.FRIENDS) drawFriends(c);
        else drawConfigs(c);

        drawFooter(c);
        if (themeOpen) drawThemePopup(c);
    }

    private void drawWindowBody(DrawContext c) {
        KynexDraw.round(c, wx - 2, wy - 1, ww + 4, wh + 4, 11, 0x30000000);
        KynexDraw.round(c, wx, wy, ww, wh, 9, KynexTheme.window());
        if (navW > 0) {
            KynexDraw.round(c, wx, wy, navW, wh, 9, KynexTheme.sidebar());
            c.fill(wx + navW - 9, wy, wx + navW, wy + wh, KynexTheme.sidebar());
            c.fill(wx + navW, wy + 8, wx + navW + 1, wy + wh - 8, cBorder());
        }
        KynexDraw.ring(c, wx, wy, ww, wh, 9, cBorder());
        // little drag handle like in the reference
        KynexDraw.round(c, cx0 + cw0 / 2 - 14, wy + 2, 28, 2, 1, KynexTheme.off());
    }

    // ------------------------------------------------------------------ navigation

    private void select(Nav n) {
        clearFocus();
        view = n.view;
        if (n.cat != null) category = n.cat;
        scroll = 0;
        scrollTarget = 0;
        search.setLength(0);
        status = "";
        if (view == View.CONFIGS) {
            try {
                presets().do34();
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean isSelected(Nav n) {
        return view == n.view && (n.cat == null || n.cat == category) && search.length() == 0;
    }

    private String playerName() {
        try {
            return minecraftClient.getSession().getUsername();
        } catch (Throwable t) {
            return "Player";
        }
    }

    private void drawAvatar(DrawContext c, int x, int y, int size) {
        KynexDraw.round(c, x, y, size, size, size / 3, cMid());
        String n = playerName();
        String ch = n.isEmpty() ? "?" : n.substring(0, 1).toUpperCase(Locale.ROOT);
        KynexDraw.textC(c, ch, x + size / 2, y + (size - 8) / 2, 0xFFFFFFFF);
    }

    private void drawNav(DrawContext c) {
        int layout = KynexTheme.layout;
        if (layout == 0) {
            drawAvatar(c, wx + 10, wy + 10, 20);
            KynexDraw.text(c, KynexDraw.fit(playerName(), navW - 46), wx + 36, wy + 16, cText());
            int y = wy + 40;
            KynexDraw.text(c, "Modules", wx + 10, y, cSub());
            y += 12;
            boolean clientHeader = false;
            for (Nav n : navs) {
                if (n.cat == null && !clientHeader) {
                    clientHeader = true;
                    y += 4;
                    KynexDraw.text(c, "Client", wx + 10, y, cSub());
                    y += 12;
                }
                navRow(c, n, wx + 6, y, navW - 12, 17);
                y += 18;
            }
            y += 4;
            KynexDraw.text(c, "Pinned", wx + 10, y, cSub());
            y += 12;
            for (Module m : allModules()) {
                if (!isPinned(m)) continue;
                if (y > wy + wh - 22) break;
                KynexDraw.text(c, KynexDraw.fit(m.getName(), navW - 50), wx + 10, y + 2, cText());
                drawSwitchMini(c, wx + navW - 30, y, m.isToggled());
                final Module mm = m;
                zone(wx + 6, y - 2, navW - 12, 14, (x, yy, b) -> toggleModule(mm));
                y += 15;
            }
        } else if (layout == 1) {
            drawAvatar(c, wx + 5, wy + 8, 20);
            int y = wy + 36;
            for (Nav n : navs) {
                railIcon(c, n, wx + 3, y, 24, 20);
                y += 23;
            }
        } else {
            // top dock
            int count = navs.size() + 1;
            int dw = count * 24 + 10;
            int dx = wx + ww / 2 - dw / 2;
            int dy = wy - 29;
            KynexDraw.round(c, dx, dy, dw, 24, 12, KynexTheme.window());
            KynexDraw.ring(c, dx, dy, dw, 24, 12, cBorder());
            int ix = dx + 5;
            for (Nav n : navs) {
                railIcon(c, n, ix, dy + 2, 22, 20);
                ix += 24;
            }
            drawAvatar(c, ix + 1, dy + 3, 18);
        }
    }

    private void navRow(DrawContext c, Nav n, int x, int y, int w, int h) {
        boolean sel = isSelected(n);
        boolean hov = hover(x, y, w, h);
        if (sel) KynexDraw.round(c, x, y, w, h, 5, cField());
        else if (hov) KynexDraw.round(c, x, y, w, h, 5, KynexDraw.alpha(cField(), 120));
        int col = sel ? cText() : cSub();
        KynexDraw.icon(c, n.icon, x + 5, y + (h - KynexDraw.iconH(n.icon)) / 2, sel ? cA() : col);
        KynexDraw.text(c, n.label, x + 20, y + (h - 8) / 2, col);
        KynexDraw.textR(c, String.valueOf(navCount(n)), x + w - 5, y + (h - 8) / 2, cSub());
        zone(x, y, w, h, (mx, my, b) -> select(n));
    }

    private void railIcon(DrawContext c, Nav n, int x, int y, int w, int h) {
        boolean sel = isSelected(n);
        boolean hov = hover(x, y, w, h);
        if (sel) KynexDraw.round(c, x, y, w, h, 6, KynexDraw.mix(cA(), cB(), 0.5f));
        else if (hov) KynexDraw.round(c, x, y, w, h, 6, cField());
        int col = sel ? 0xFFFFFFFF : cSub();
        KynexDraw.icon(c, n.icon, x + (w - KynexDraw.iconW(n.icon)) / 2, y + (h - KynexDraw.iconH(n.icon)) / 2, col);
        zone(x, y, w, h, (mx, my, b) -> select(n));
    }

    // ------------------------------------------------------------------ header

    private void drawHeader(DrawContext c) {
        int hx = cx0 + 10;
        int hy = wy + 9;
        int hh = 20;

        // logo
        KynexDraw.round(c, hx, hy + 3, 12, 12, 4, cMid());
        KynexDraw.textC(c, "M", hx + 6, hy + 5, 0xFFFFFFFF);
        KynexDraw.text(c, "MIO", hx + 17, hy + 6, cText());
        hx += 17 + KynexDraw.w("MIO") + 10;

        // tabs
        String[] names = {"All", "Enabled", "Pinned"};
        int[] counts = {cntAll, cntOn, cntPin};
        Filter[] fs = {Filter.ALL, Filter.ENABLED, Filter.PINNED};
        int total = 0;
        int[] tw = new int[3];
        for (int i = 0; i < 3; i++) {
            tw[i] = KynexDraw.w(names[i]) + KynexDraw.w(String.valueOf(counts[i])) + 20;
            total += tw[i];
        }
        KynexDraw.round(c, hx, hy, total + 4, hh, 10, cField());
        int tx = hx + 2;
        for (int i = 0; i < 3; i++) {
            boolean sel = filter == fs[i];
            if (sel) KynexDraw.round(c, tx, hy + 2, tw[i], hh - 4, 8, cBorder());
            KynexDraw.text(c, names[i], tx + 7, hy + 6, sel ? cText() : cSub());
            KynexDraw.text(c, String.valueOf(counts[i]), tx + 11 + KynexDraw.w(names[i]), hy + 6, cSub());
            final Filter f = fs[i];
            zone(tx, hy + 2, tw[i], hh - 4, (mx, my, b) -> {
                filter = f;
                scroll = 0;
                scrollTarget = 0;
            });
            tx += tw[i];
        }
        int afterTabs = hx + total + 4 + 8;

        // buttons on the right
        int rx = wx + ww - 10 - hh;
        iconButton(c, rx, hy, hh, KynexDraw.SUN, false, () -> {
            themeOpen = !themeOpen;
            if (!themeOpen) KynexTheme.save();
        });
        rx -= hh + 4;
        iconButton(c, rx, hy, hh, KynexTheme.dark ? KynexDraw.MOON : KynexDraw.SUN, false, () -> {
            KynexTheme.dark = !KynexTheme.dark;
            KynexTheme.save();
        });

        // search box
        int sx = afterTabs;
        int sw = Math.max(60, rx - 6 - sx);
        boolean f = focusBuf == search;
        KynexDraw.round(c, sx, hy, sw, hh, 10, cField());
        if (f) KynexDraw.ring(c, sx, hy, sw, hh, 10, cA());
        KynexDraw.icon(c, KynexDraw.SEARCH, sx + 7, hy + 6, cSub());
        String shown = search.toString();
        if (shown.isEmpty() && !f) {
            KynexDraw.text(c, "Search modules", sx + 20, hy + 6, cSub());
            KynexDraw.textR(c, "Ctrl K", sx + sw - 8, hy + 6, cSub());
        } else {
            String s2 = KynexDraw.fit(shown, sw - 34);
            KynexDraw.text(c, s2 + (f && caret() ? "_" : ""), sx + 20, hy + 6, cText());
        }
        zone(sx, hy, sw, hh, (mx, my, b) -> focus(search, null));
    }

    private boolean caret() {
        return (System.currentTimeMillis() / 500) % 2 == 0;
    }

    private void iconButton(DrawContext c, int x, int y, int s, String[] icon, boolean on, java.lang.Runnable r) {
        boolean hov = hover(x, y, s, s);
        KynexDraw.round(c, x, y, s, s, s / 2, on ? cMid() : (hov ? cBorder() : cField()));
        KynexDraw.icon(c, icon, x + (s - KynexDraw.iconW(icon)) / 2, y + (s - KynexDraw.iconH(icon)) / 2,
                on ? 0xFFFFFFFF : cSub());
        zone(x, y, s, s, (mx, my, b) -> r.run());
    }

    private void drawFooter(DrawContext c) {
        KynexDraw.textR(c, "Mio Client", wx + ww - 18, wy + wh - 11, KynexDraw.alpha(cSub(), 150));
        // resize grip
        int gx = wx + ww - 10;
        int gy = wy + wh - 10;
        for (int i = 0; i < 3; i++) {
            c.fill(gx + 6 - i * 3, gy + 6, gx + 8 - i * 3, gy + 8, KynexDraw.alpha(cSub(), 160));
            if (i > 0) c.fill(gx + 6, gy + 6 - i * 3, gx + 8, gy + 8 - i * 3, KynexDraw.alpha(cSub(), 160));
        }
        zoneDrag(wx + ww - 14, wy + wh - 14, 14, 14, (x, y, b) -> {
            dragOffX = KynexTheme.winW - x;
            dragOffY = KynexTheme.winH - y;
        }, (x, y) -> {
            KynexTheme.winW = Math.max(300, Math.min(x + dragOffX, width - wx));
            KynexTheme.winH = Math.max(200, Math.min(y + dragOffY, height - wy));
            windowDirty = true;
        });
    }

    // ------------------------------------------------------------------ small widgets

    private void button(DrawContext c, int x, int y, int w, int h, String label, boolean accent, java.lang.Runnable r) {
        boolean hov = hover(x, y, w, h);
        int bg = accent ? KynexDraw.mix(cA(), cB(), hov ? 0.7f : 0.4f) : (hov ? cBorder() : cField());
        KynexDraw.round(c, x, y, w, h, 6, bg);
        KynexDraw.textC(c, label, x + w / 2, y + (h - 8) / 2, accent ? 0xFFFFFFFF : cText());
        zone(x, y, w, h, (mx, my, b) -> r.run());
    }

    private void field(DrawContext c, int x, int y, int w, int h, StringBuilder buf, String placeholder) {
        boolean f = focusBuf == buf;
        KynexDraw.round(c, x, y, w, h, 6, cField());
        if (f) KynexDraw.ring(c, x, y, w, h, 6, cA());
        String s = buf.toString();
        if (s.isEmpty() && !f) {
            KynexDraw.text(c, placeholder, x + 7, y + (h - 8) / 2, cSub());
        } else {
            KynexDraw.text(c, KynexDraw.fit(s, w - 16) + (f && caret() ? "_" : ""), x + 7, y + (h - 8) / 2, cText());
        }
        zone(x, y, w, h, (mx, my, b) -> focus(buf, null));
    }

    private void drawSwitch(DrawContext c, int x, int y, float a) {
        KynexDraw.round(c, x, y, 26, 14, 7, KynexDraw.mix(KynexTheme.off(), cMid(), a));
        KynexDraw.circle(c, x + 7 + (int) (12 * a), y + 7, 5, 0xFFFFFFFF);
    }

    private void drawSwitchMini(DrawContext c, int x, int y, boolean on) {
        KynexDraw.round(c, x, y, 20, 10, 5, on ? cMid() : KynexTheme.off());
        KynexDraw.circle(c, x + (on ? 15 : 5), y + 5, 4, 0xFFFFFFFF);
    }

    private void slider(DrawContext c, int sx, int cy, int sw, float frac) {
        frac = Math.max(0f, Math.min(1f, frac));
        KynexDraw.round(c, sx, cy - 1, sw, 3, 1, KynexTheme.off());
        int fw = (int) (sw * frac);
        if (fw > 1) KynexDraw.hGrad(c, sx, cy - 1, fw, 3, cA(), cB());
        KynexDraw.circle(c, sx + fw, cy, 4, 0xFFFFFFFF);
    }

    private List<String> wrap(String s, int maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (KynexDraw.w(t) <= maxW) {
                line.setLength(0);
                line.append(t);
            } else {
                if (line.length() > 0) out.add(line.toString());
                line.setLength(0);
                line.append(word);
                if (out.size() >= maxLines) break;
            }
        }
        if (out.size() < maxLines && line.length() > 0) out.add(line.toString());
        for (int i = 0; i < out.size(); i++) out.set(i, KynexDraw.fit(out.get(i), maxW));
        return out;
    }

    private void clampScroll() {
        float max = Math.max(0, contentHeight - vpH);
        scrollTarget = Math.max(0, Math.min(max, scrollTarget));
        scroll = Math.max(0, Math.min(max, scroll));
    }

    private void drawScrollbar(DrawContext c) {
        if (contentHeight <= vpH) return;
        int th = Math.max(16, vpH * vpH / contentHeight);
        float max = contentHeight - vpH;
        int ty = vpY + (int) ((vpH - th) * (scroll / max));
        KynexDraw.round(c, vpX + vpW + 3, ty, 2, th, 1, KynexDraw.alpha(cSub(), 120));
    }

    // ------------------------------------------------------------------ modules view

    private List<Module> baseList() {
        List<Module> out = new ArrayList<>();
        if (view != View.CATEGORY) return out;
        String q = search.toString().trim().toLowerCase(Locale.ROOT);
        for (Module m : allModules()) {
            if (q.isEmpty()) {
                if (m.getCategory() != category) continue;
            } else if (!m.getName().toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            out.add(m);
        }
        return out;
    }

    private void drawModules(DrawContext c, List<Module> base, float dt) {
        boolean searching = search.length() > 0;
        String title = searching ? "Search" : category.getName();
        KynexDraw.text(c, title, vpX, wy + 38, cText());
        int tw = KynexDraw.w(title);
        KynexDraw.circle(c, vpX + tw + 11, wy + 42, 3, cMid());
        KynexDraw.text(c, cntOn + "/" + cntAll + " on", vpX + tw + 19, wy + 38, cSub());

        List<Module> shown = new ArrayList<>();
        for (Module m : base) {
            if (filter == Filter.ENABLED && !m.isToggled()) continue;
            if (filter == Filter.PINNED && !isPinned(m)) continue;
            shown.add(m);
        }

        int gap = 6;
        int cols = vpW >= 330 ? 2 : 1;
        int colW = cols == 2 ? (vpW - gap) / 2 : vpW;
        int[] colY = new int[cols];

        c.enableScissor(vpX - 2, vpY, vpX + vpW + 2, vpY + vpH);
        clip = new int[]{vpX - 2, vpY, vpX + vpW + 2, vpY + vpH};
        for (Module m : shown) {
            int col = 0;
            for (int i = 1; i < cols; i++) if (colY[i] < colY[col]) col = i;
            int h = cardHeight(m);
            int x = vpX + col * (colW + gap);
            int y = vpY + colY[col] - (int) scroll;
            if (y + h > vpY - 4 && y < vpY + vpH + 4) drawCard(c, m, x, y, colW, h, dt);
            colY[col] += h + gap;
        }
        c.disableScissor();
        clip = null;
        contentHeight = 0;
        for (int v : colY) contentHeight = Math.max(contentHeight, v);
        clampScroll();
        if (shown.isEmpty()) KynexDraw.text(c, "Nothing here", vpX, vpY + 6, cSub());
        drawScrollbar(c);
    }

    private int cardHeight(Module m) {
        if (!expanded.contains(m)) return HEAD;
        int h = HEAD + 8;
        for (Row r : rows(m)) h += r.height();
        return h + 4;
    }

    private void toggleExpand(Module m) {
        if (!expanded.remove(m)) expanded.add(m);
    }

    private void drawCard(DrawContext c, Module m, int x, int y, int w, int h, float dt) {
        boolean on = m.isToggled();
        float a = anim.getOrDefault(m, on ? 1f : 0f);
        a += ((on ? 1f : 0f) - a) * Math.min(1f, dt * 14f);
        anim.put(m, a);

        boolean hov = hover(x, y, w, HEAD);
        KynexDraw.round(c, x, y, w, h, 7, hov ? KynexTheme.cardHi() : cCard());
        KynexDraw.ring(c, x, y, w, h, 7, cBorder());
        if (a > 0.03f) {
            KynexDraw.ring(c, x - 1, y - 1, w + 2, h + 2, 8, KynexDraw.alpha(cA(), (int) (70 * a)));
            KynexDraw.ring(c, x, y, w, h, 7, KynexDraw.alpha(cMid(), (int) (255 * a)));
            KynexDraw.hGrad(c, x + 7, y, w - 14, 1,
                    KynexDraw.alpha(cA(), (int) (255 * a)), KynexDraw.alpha(cB(), (int) (255 * a)));
        }

        final Module mm = m;
        // header (lowest priority inside the card): tap = expand, right click = toggle
        zone(x, y, w, HEAD, (mx, my, b) -> {
            if (b == 1) toggleModule(mm);
            else toggleExpand(mm);
        });

        boolean open = expanded.contains(m);
        KynexDraw.icon(c, open ? KynexDraw.CHEV_D : KynexDraw.CHEV_R, x + 8, y + (open ? 12 : 10), cSub());

        // controls from the right
        int swX = x + w - 8 - 26;
        drawSwitch(c, swX, y + 7, a);
        zone(swX - 2, y + 5, 30, 18, (mx, my, b) -> toggleModule(mm));

        int gearX = swX - 14;
        KynexDraw.icon(c, KynexDraw.GEAR, gearX, y + 10, open ? cA() : cSub());
        zone(gearX - 3, y + 6, 14, 16, (mx, my, b) -> toggleExpand(mm));

        int starX = gearX - 14;
        KynexDraw.icon(c, KynexDraw.STAR, starX, y + 10, isPinned(m) ? 0xFFFFC53D : KynexTheme.off());
        zone(starX - 3, y + 6, 14, 16, (mx, my, b) -> togglePin(mm));

        String chip = bindingModule == m ? "..." : (m.getKeybind().is1944() ? "None" : m.getKeybind().getString773());
        chip = KynexDraw.fit(chip, 44);
        int cw = Math.max(26, KynexDraw.w(chip) + 10);
        int chipX = starX - 8 - cw;
        KynexDraw.round(c, chipX, y + 7, cw, 14, 5, cField());
        if (bindingModule == m) KynexDraw.ring(c, chipX, y + 7, cw, 14, 5, cA());
        KynexDraw.textC(c, chip, chipX + cw / 2, y + 10, cText());
        zone(chipX, y + 7, cw, 14, (mx, my, b) -> {
            if (b == 1) {
                cycleBindMode(mm);
            } else {
                bindingModule = mm;
            }
        });

        KynexDraw.text(c, KynexDraw.fit(m.getName(), Math.max(20, chipX - (x + 20) - 4)), x + 20, y + 10, cText());
        List<String> lines = wrap(m.isDescriptionPresent() ? m.getDescription() : "", w - 20, 2);
        for (int i = 0; i < lines.size(); i++) {
            KynexDraw.text(c, lines.get(i), x + 10, y + 23 + i * 10, cSub());
        }

        if (open) {
            c.fill(x + 8, y + HEAD - 1, x + w - 8, y + HEAD, cBorder());
            int ry = y + HEAD + 6;
            for (Row r : rows(m)) {
                drawRow(c, m, r, x, ry, w);
                ry += r.height();
            }
        }
    }

    private void cycleBindMode(Module m) {
        Keybind.KeybindMode cur = m.getKeybind().getKeybindMode1946();
        Keybind.KeybindMode next = cur == Keybind.KeybindMode.TOGGLE ? Keybind.KeybindMode.HOLD
                : cur == Keybind.KeybindMode.HOLD ? Keybind.KeybindMode.HOLD_REVERSE : Keybind.KeybindMode.TOGGLE;
        m.modifyKeybind(k -> k.getKeybind1942(next));
    }

    // ------------------------------------------------------------------ settings rows

    private boolean hasRange(Setting<?> s) {
        Object mn = s.getObject2325();
        Object mx = s.getObject2326();
        return mn instanceof Number && mx instanceof Number;
    }

    private List<Row> rows(Module m) {
        List<Row> out = new ArrayList<>();
        out.add(new Row(R_BIND, null));
        for (Setting<?> s : m.getRegistry()) {
            if (!s.is2349()) continue;
            Object v = s.getValue();
            if (v == null) continue;
            if (v instanceof Boolean) {
                out.add(new Row(R_BOOL, s));
            } else if (v instanceof Number) {
                out.add(new Row(hasRange(s) ? R_NUM : R_INFO, s));
            } else if (v instanceof Enum<?>) {
                out.add(new Row(R_ENUM, s));
            } else if (v instanceof String) {
                out.add(new Row(R_STR, s));
            } else if (v instanceof Color) {
                out.add(new Row(R_COLOR, s));
                if (colorOpen.contains(s)) {
                    out.add(new Row(R_CH, s));
                    out.add(new Row(R_CS, s));
                    out.add(new Row(R_CB, s));
                }
            } else {
                out.add(new Row(R_INFO, s));
            }
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void set(Setting<?> s, Object v) {
        ((Setting) s).do2333(v);
    }

    private static String fmt(Object v) {
        if (v instanceof Integer || v instanceof Long) return String.valueOf(v);
        String s = String.format(Locale.ROOT, "%.2f", ((Number) v).doubleValue());
        if (s.indexOf('.') >= 0) {
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') end--;
            if (end > 0 && s.charAt(end - 1) == '.') end--;
            s = s.substring(0, end);
        }
        return s;
    }

    private void setNumber(Setting<?> s, int mx, int sx, int sw) {
        double mn = ((Number) s.getObject2325()).doubleValue();
        double mxv = ((Number) s.getObject2326()).doubleValue();
        double t = Math.max(0, Math.min(1, (mx - sx) / (double) Math.max(1, sw)));
        double v = mn + t * (mxv - mn);
        Object cur = s.getValue();
        if (cur instanceof Integer) set(s, (int) Math.round(v));
        else if (cur instanceof Long) set(s, Math.round(v));
        else if (cur instanceof Float) set(s, (float) (Math.round(v * 100.0) / 100.0));
        else if (cur instanceof Double) set(s, Math.round(v * 100.0) / 100.0);
    }

    private void cycleEnum(Setting<?> s, int dir) {
        Object v = s.getValue();
        if (!(v instanceof Enum<?> e)) return;
        Object[] cs = e.getDeclaringClass().getEnumConstants();
        for (int k = 1; k <= cs.length; k++) {
            Object next = cs[Math.floorMod(e.ordinal() + dir * k, cs.length)];
            if (next instanceof Enum<?> ne && EnumSettingConverterHelper.is1630(ne)) continue;
            set(s, next);
            return;
        }
    }

    private void setHsb(Setting<?> s, int which, float t) {
        Color col = (Color) s.getValue();
        float[] hsb = Color.RGBtoHSB(col.getRed(), col.getGreen(), col.getBlue(), null);
        hsb[which] = Math.max(0f, Math.min(1f, t));
        int rgb = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF;
        set(s, new Color((col.getAlpha() << 24) | rgb, true));
    }

    private void drawRow(DrawContext c, Module m, Row r, int x, int y, int w) {
        int h = r.height();
        int ty = y + (h - 8) / 2;
        Setting<?> s = r.s;
        int right = x + w - 10;
        int ctlX = x + (int) (w * 0.42f);

        switch (r.kind) {
            case R_BIND -> {
                KynexDraw.text(c, "Bind mode", x + 10, ty, cText());
                Keybind.KeybindMode mode = m.getKeybind().getKeybindMode1946();
                int bx = right - 48;
                modeButton(c, bx, y + 2, KynexDraw.TOGGLE, mode == Keybind.KeybindMode.TOGGLE,
                        () -> m.modifyKeybind(k -> k.getKeybind1942(Keybind.KeybindMode.TOGGLE)));
                modeButton(c, bx + 26, y + 2, KynexDraw.HOLD, mode == Keybind.KeybindMode.HOLD,
                        () -> m.modifyKeybind(k -> k.getKeybind1942(Keybind.KeybindMode.HOLD)));
            }
            case R_BOOL -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), w - 60), x + 10, ty, cText());
                boolean v = (Boolean) s.getValue();
                drawSwitch(c, right - 26, y + 2, v ? 1f : 0f);
                zone(x + 4, y, w - 8, h, (mx, my, b) -> set(s, !(Boolean) s.getValue()));
            }
            case R_NUM -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), ctlX - x - 14), x + 10, ty, cText());
                Object v = s.getValue();
                double mn = ((Number) s.getObject2325()).doubleValue();
                double mxv = ((Number) s.getObject2326()).doubleValue();
                float frac = mxv > mn ? (float) ((((Number) v).doubleValue() - mn) / (mxv - mn)) : 0f;
                int sx = ctlX;
                int sw = Math.max(24, right - 34 - sx);
                slider(c, sx, y + h / 2, sw, frac);
                KynexDraw.textR(c, fmt(v), right, ty, cSub());
                zoneDrag(sx - 4, y, sw + 8, h, (mx, my, b) -> setNumber(s, mx, sx, sw),
                        (mx, my) -> setNumber(s, mx, sx, sw));
            }
            case R_ENUM -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), ctlX - x - 14), x + 10, ty, cText());
                int bw = right - ctlX;
                KynexDraw.round(c, ctlX, y + 2, bw, h - 4, 5, cField());
                String label = EnumSettingConverter.getString913((Enum<?>) s.getValue());
                KynexDraw.text(c, KynexDraw.fit(label, bw - 18), ctlX + 6, ty, cText());
                KynexDraw.icon(c, KynexDraw.CHEV_D, ctlX + bw - 10, y + h / 2 - 1, cSub());
                zone(ctlX, y + 2, bw, h - 4, (mx, my, b) -> cycleEnum(s, b == 1 ? -1 : 1));
            }
            case R_STR -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), ctlX - x - 14), x + 10, ty, cText());
                int bw = right - ctlX;
                boolean editing = editSetting == s && focusBuf == editBuf;
                KynexDraw.round(c, ctlX, y + 2, bw, h - 4, 5, cField());
                if (editing) KynexDraw.ring(c, ctlX, y + 2, bw, h - 4, 5, cA());
                String shown = editing ? editBuf + (caret() ? "_" : "") : String.valueOf(s.getValue());
                KynexDraw.text(c, KynexDraw.fit(shown, bw - 10), ctlX + 5, ty, cText());
                zone(ctlX, y + 2, bw, h - 4, (mx, my, b) -> {
                    editBuf.setLength(0);
                    editBuf.append(String.valueOf(s.getValue()));
                    editSetting = s;
                    focus(editBuf, () -> {
                        set(s, editBuf.toString());
                        editSetting = null;
                    });
                });
            }
            case R_COLOR -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), ctlX - x - 14), x + 10, ty, cText());
                Color col = (Color) s.getValue();
                int argb = (255 << 24) | (col.getRGB() & 0xFFFFFF);
                KynexDraw.round(c, right - 30, y + 3, 30, h - 6, 4, argb);
                KynexDraw.ring(c, right - 30, y + 3, 30, h - 6, 4, cBorder());
                KynexDraw.text(c, String.format("#%06X", col.getRGB() & 0xFFFFFF), ctlX, ty, cSub());
                zone(x + 4, y, w - 8, h, (mx, my, b) -> {
                    if (!colorOpen.remove(s)) colorOpen.add(s);
                });
            }
            case R_CH, R_CS, R_CB -> {
                int which = r.kind == R_CH ? 0 : r.kind == R_CS ? 1 : 2;
                Color col = (Color) s.getValue();
                float[] hsb = Color.RGBtoHSB(col.getRed(), col.getGreen(), col.getBlue(), null);
                String lab = which == 0 ? "Hue" : which == 1 ? "Sat" : "Bri";
                KynexDraw.text(c, lab, x + 18, ty, cSub());
                int sx = x + 46;
                int sw = Math.max(24, right - sx);
                int cy = y + h / 2;
                if (which == 0) {
                    for (int i = 0; i < sw; i += 3) {
                        c.fill(sx + i, cy - 1, sx + Math.min(sw, i + 3), cy + 2,
                                Color.HSBtoRGB(i / (float) sw, 1f, 1f) | 0xFF000000);
                    }
                    KynexDraw.circle(c, sx + (int) (sw * hsb[0]), cy, 4, 0xFFFFFFFF);
                } else {
                    slider(c, sx, cy, sw, hsb[which]);
                }
                final int fw = which;
                zoneDrag(sx - 4, y, sw + 8, h,
                        (mx, my, b) -> setHsb(s, fw, (mx - sx) / (float) sw),
                        (mx, my) -> setHsb(s, fw, (mx - sx) / (float) sw));
            }
            default -> {
                KynexDraw.text(c, KynexDraw.fit(s.getName(), ctlX - x - 14), x + 10, ty, cText());
                KynexDraw.text(c, KynexDraw.fit(String.valueOf(s.getValue()), right - ctlX), ctlX, ty, cSub());
            }
        }
    }

    private void modeButton(DrawContext c, int x, int y, String[] icon, boolean on, java.lang.Runnable r) {
        KynexDraw.round(c, x, y, 22, 14, 5, on ? cMid() : cField());
        KynexDraw.icon(c, icon, x + (22 - KynexDraw.iconW(icon)) / 2, y + (14 - KynexDraw.iconH(icon)) / 2,
                on ? 0xFFFFFFFF : cSub());
        zone(x, y, 22, 14, (mx, my, b) -> r.run());
    }

    private Setting<?> editSetting;
    private final StringBuilder editBuf = new StringBuilder();

    // ------------------------------------------------------------------ friends page

    private void drawFriends(DrawContext c) {
        KynexDraw.text(c, "Friends", vpX, wy + 38, cText());
        KynexDraw.text(c, status, vpX + KynexDraw.w("Friends") + 12, wy + 38, cSub());

        int fy = vpY - 2;
        int bw = 48;
        int fw = Math.max(60, vpW - bw * 2 - 8);
        field(c, vpX, fy, fw, 18, friendName, "Player name");
        button(c, vpX + fw + 4, fy, bw, 18, "Friend", true, () -> addPlayer(false));
        button(c, vpX + fw + 8 + bw, fy, bw, 18, "Enemy", false, () -> addPlayer(true));

        int listY = fy + 24;
        int vh = vpY + vpH - listY;
        List<Object[]> entries = new ArrayList<>();
        for (var e : new ArrayList<>(BaritoneHelper_3.searchHelper4_14.getRegistry())) {
            entries.add(new Object[]{e.getName(), e.getNameTagsHelperMode631()});
        }

        c.enableScissor(vpX - 2, listY, vpX + vpW + 2, listY + vh);
        clip = new int[]{vpX - 2, listY, vpX + vpW + 2, listY + vh};
        int y = listY - (int) scroll;
        for (Object[] e : entries) {
            String name = (String) e[0];
            boolean enemy = e[1] == NameTagsHelperMode.ENEMY;
            KynexDraw.round(c, vpX, y, vpW, 22, 6, cCard());
            KynexDraw.ring(c, vpX, y, vpW, 22, 6, cBorder());
            KynexDraw.text(c, KynexDraw.fit(name, vpW - 110), vpX + 8, y + 7, cText());
            int tagCol = enemy ? 0xFFEF4444 : 0xFF22C55E;
            String tag = enemy ? "Enemy" : "Friend";
            int tgw = KynexDraw.w(tag) + 10;
            KynexDraw.round(c, vpX + vpW - 30 - tgw, y + 4, tgw, 14, 5, KynexDraw.alpha(tagCol, 60));
            KynexDraw.textC(c, tag, vpX + vpW - 30 - tgw / 2, y + 7, tagCol);
            boolean hov = hover(vpX + vpW - 22, y + 3, 16, 16);
            KynexDraw.round(c, vpX + vpW - 22, y + 3, 16, 16, 8, hov ? cBorder() : cField());
            KynexDraw.icon(c, KynexDraw.CLOSE, vpX + vpW - 17, y + 8, cSub());
            zone(vpX + vpW - 22, y + 3, 16, 16, (mx, my, b) -> {
                BaritoneHelper_3.searchHelper4_14.is527(name);
                status = "Removed " + name;
            });
            y += 26;
        }
        c.disableScissor();
        clip = null;
        contentHeight = entries.size() * 26 + (listY - vpY);
        clampScroll();
        if (entries.isEmpty()) KynexDraw.text(c, "No friends or enemies yet", vpX, listY + 4, cSub());
        drawScrollbar(c);
    }

    private void addPlayer(boolean enemy) {
        String n = friendName.toString().trim();
        if (n.isEmpty()) return;
        if (enemy) BaritoneHelper_3.searchHelper4_14.do524(n);
        else BaritoneHelper_3.searchHelper4_14.do523(n);
        status = "Added " + n;
        friendName.setLength(0);
        clearFocus();
    }

    // ------------------------------------------------------------------ configs page

    private void drawConfigs(DrawContext c) {
        KynexDraw.text(c, "Configs", vpX, wy + 38, cText());
        KynexDraw.text(c, KynexDraw.fit(status, vpW - 60), vpX + KynexDraw.w("Configs") + 12, wy + 38, cSub());

        int fy = vpY - 2;
        int bw = 52;
        int fw = Math.max(60, vpW - bw - 4);
        field(c, vpX, fy, fw, 18, cfgName, "Config name");
        button(c, vpX + fw + 4, fy, bw, 18, "Save", true, () -> {
            String n = cfgName.toString().trim();
            if (n.isEmpty()) return;
            try {
                presets().do39(n);
                status = "Saved " + n;
                cfgName.setLength(0);
                clearFocus();
            } catch (Throwable t) {
                status = "Could not save";
            }
        });

        int listY = fy + 24;
        int vh = vpY + vpH - listY;
        List<String> names = new ArrayList<>();
        try {
            for (var p : presets().getRegistry()) names.add(p.getName());
        } catch (Throwable ignored) {
        }

        c.enableScissor(vpX - 2, listY, vpX + vpW + 2, listY + vh);
        clip = new int[]{vpX - 2, listY, vpX + vpW + 2, listY + vh};
        int y = listY - (int) scroll;
        for (String name : names) {
            KynexDraw.round(c, vpX, y, vpW, 22, 6, cCard());
            KynexDraw.ring(c, vpX, y, vpW, 22, 6, cBorder());
            KynexDraw.icon(c, KynexDraw.FOLDER, vpX + 8, y + 8, cSub());
            KynexDraw.text(c, KynexDraw.fit(name, vpW - 140), vpX + 22, y + 7, cText());
            button(c, vpX + vpW - 108, y + 3, 50, 16, "Load", true, () -> {
                boolean ok = presets().is35(name);
                status = ok ? "Loaded " + name : "Could not load " + name;
            });
            button(c, vpX + vpW - 54, y + 3, 48, 16, "Delete", false, () -> {
                presets().is36(name);
                status = "Deleted " + name;
            });
            y += 26;
        }
        c.disableScissor();
        clip = null;
        contentHeight = names.size() * 26 + (listY - vpY);
        clampScroll();
        if (names.isEmpty()) KynexDraw.text(c, "No saved configs yet - type a name and press Save", vpX, listY + 4, cSub());
        drawScrollbar(c);
    }

    // ------------------------------------------------------------------ theme popup

    private int popX, popY, popW, popH;

    private void applySize(int pct) {
        KynexTheme.size = pct;
        int fullW = Math.min(width - 16, 560);
        int fullH = Math.min(height - 16, 360);
        KynexTheme.winW = Math.max(300, fullW * pct / 100);
        KynexTheme.winH = Math.max(200, fullH * pct / 100);
        windowDirty = true;
    }

    private void segmented(DrawContext c, int x, int y, int w, int h, String[] opts, int sel,
                           java.util.function.IntConsumer onSel) {
        KynexDraw.round(c, x, y, w, h, h / 2, cField());
        int sw = w / opts.length;
        for (int i = 0; i < opts.length; i++) {
            if (i == sel) KynexDraw.round(c, x + i * sw + 1, y + 1, sw - 2, h - 2, (h - 2) / 2, cBorder());
            KynexDraw.textC(c, opts[i], x + i * sw + sw / 2, y + (h - 8) / 2, i == sel ? cText() : cSub());
            final int idx = i;
            zone(x + i * sw, y, sw, h, (mx, my, b) -> onSel.accept(idx));
        }
    }

    private void hueBar(DrawContext c, int x, int y, int w, int h, float hue, java.util.function.Consumer<Float> set) {
        for (int i = 0; i < w; i += 3) {
            c.fill(x + i, y, x + Math.min(w, i + 3), y + h, Color.HSBtoRGB(i / (float) w, 0.85f, 1f) | 0xFF000000);
        }
        int kx = x + (int) (w * hue);
        KynexDraw.circle(c, kx, y + h / 2, 5, 0xFFFFFFFF);
        KynexDraw.circle(c, kx, y + h / 2, 3, Color.HSBtoRGB(hue, 0.85f, 1f) | 0xFF000000);
        zoneDrag(x - 4, y - 3, w + 8, h + 6,
                (mx, my, b) -> set.accept(Math.max(0f, Math.min(1f, (mx - x) / (float) w))),
                (mx, my) -> set.accept(Math.max(0f, Math.min(1f, (mx - x) / (float) w))));
    }

    private void drawThemePopup(DrawContext c) {
        popW = 196;
        popH = Math.min(284, height - 8);
        popX = Math.max(4, Math.min(wx + ww - popW - 8, width - popW - 4));
        popY = Math.max(4, Math.min(wy + 8, height - popH - 4));
        int px = popX, py = popY, pw = popW;

        zone(px, py, pw, popH, (mx, my, b) -> { });   // swallow clicks inside the popup
        KynexDraw.round(c, px - 1, py - 1, pw + 2, popH + 2, 9, 0x50000000);
        KynexDraw.round(c, px, py, pw, popH, 8, (KynexTheme.window() & 0xFFFFFF) | 0xFF000000);
        KynexDraw.ring(c, px, py, pw, popH, 8, cBorder());

        int x = px + 10;
        int iw = pw - 20;
        c.enableScissor(px, py, px + pw, py + popH);

        KynexDraw.text(c, "Theme", x, py + 11, cText());
        iconButton(c, px + pw - 26, py + 6, 16, KynexDraw.CLOSE, false, () -> {
            themeOpen = false;
            KynexTheme.save();
        });

        KynexDraw.text(c, "APPEARANCE", x, py + 30, cSub());
        KynexDraw.text(c, "Theme", x, py + 46, cText());
        segmented(c, x + iw - 104, py + 42, 104, 14, new String[]{"Dark", "Light"}, KynexTheme.dark ? 0 : 1,
                i -> KynexTheme.dark = i == 0);

        KynexDraw.text(c, "GUI size", x, py + 66, cText());
        int ssx = x + 50;
        int ssw = iw - 50 - 36;
        slider(c, ssx, py + 70, ssw, (KynexTheme.size - 60) / 40f);
        KynexDraw.textR(c, KynexTheme.size + " %", x + iw, py + 66, cSub());
        zoneDrag(ssx - 4, py + 62, ssw + 8, 16,
                (mx, my, b) -> applySize(60 + Math.round(40f * Math.max(0, Math.min(1, (mx - ssx) / (float) ssw)))),
                (mx, my) -> applySize(60 + Math.round(40f * Math.max(0, Math.min(1, (mx - ssx) / (float) ssw)))));

        KynexDraw.text(c, "Layout", x, py + 86, cText());
        segmented(c, x + iw - 120, py + 82, 120, 14, new String[]{"Side", "Rail", "Dock"}, KynexTheme.layout,
                i -> KynexTheme.layout = i);

        KynexDraw.text(c, "ACCENT", x, py + 106, cSub());
        int cell = iw / 4;
        for (int i = 0; i < KynexTheme.ACCENT_NAMES.length; i++) {
            int gx = x + (i % 4) * cell;
            int gy = py + 118 + (i / 4) * 30;
            int ccx = gx + cell / 2;
            KynexDraw.circle(c, ccx, gy + 8, 8, KynexTheme.ACCENT_A[i]);
            KynexDraw.circle(c, ccx + 2, gy + 10, 5, KynexTheme.ACCENT_B[i]);
            if (KynexTheme.accent == i) KynexDraw.ring(c, ccx - 10, gy - 2, 20, 20, 10, cText());
            KynexDraw.textC(c, KynexTheme.ACCENT_NAMES[i], ccx, gy + 20, cSub());
            final int idx = i;
            zone(gx, gy - 2, cell, 30, (mx, my, b) -> KynexTheme.accent = idx);
        }

        KynexDraw.text(c, "CUSTOM COLOUR", x, py + 180, cSub());
        int bw = iw - 52;
        hueBar(c, x, py + 194, bw, 8, KynexTheme.hueA, v -> {
            KynexTheme.accent = -1;
            KynexTheme.hueA = v;
        });
        hueBar(c, x, py + 210, bw, 8, KynexTheme.hueB, v -> {
            KynexTheme.accent = -1;
            KynexTheme.hueB = v;
        });
        button(c, x + iw - 44, py + 194, 44, 24, "Swap", false, () -> {
            float t = KynexTheme.hueA;
            KynexTheme.hueA = KynexTheme.hueB;
            KynexTheme.hueB = t;
            KynexTheme.accent = -1;
        });

        KynexDraw.text(c, "One colour (no gradient)", x, py + 230, cText());
        drawSwitch(c, x + iw - 26, py + 227, KynexTheme.oneColour ? 1f : 0f);
        zone(x, py + 224, iw, 20, (mx, my, b) -> KynexTheme.oneColour = !KynexTheme.oneColour);

        int by = py + 252;
        button(c, x, by, iw / 2 + 8, 20, "Reset to Mio", false, () -> {
            KynexTheme.reset();
            applySize(100);
        });
        button(c, x + iw / 2 + 14, by, iw - iw / 2 - 14, 20, "Done", true, () -> {
            themeOpen = false;
            KynexTheme.save();
        });
        c.disableScissor();
    }

    // ------------------------------------------------------------------ text focus

    private void focus(StringBuilder buf, java.lang.Runnable commit) {
        if (focusBuf != null && focusBuf != buf) clearFocus();
        focusBuf = buf;
        focusCommit = commit;
    }

    private void clearFocus() {
        StringBuilder b = focusBuf;
        java.lang.Runnable r = focusCommit;
        focusBuf = null;
        focusCommit = null;
        if (b != null && r != null) r.run();
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double dmx, double dmy, int btn) {
        int mx = (int) dmx;
        int my = (int) dmy;

        if (bindingModule != null) {
            if (btn >= 2) {
                final Module m = bindingModule;
                final int b = btn;
                m.modifyKeybind(k -> k.getKeybind1941(b).getKeybind1943(true));
            }
            bindingModule = null;
            return true;
        }

        clearFocus();

        Zone hit = null;
        for (int i = zones.size() - 1; i >= 0; i--) {
            if (zones.get(i).has(mx, my)) {
                hit = zones.get(i);
                break;
            }
        }

        pressInViewport = mx >= vpX && mx < vpX + vpW && my >= vpY && my < vpY + vpH;
        scrollDragging = false;
        pressed = null;
        dragZone = null;

        if (hit == null) {
            if (themeOpen && !(mx >= popX && mx < popX + popW && my >= popY && my < popY + popH)) {
                themeOpen = false;
                KynexTheme.save();
            }
            return true;
        }
        if (hit.drag != null) {
            dragZone = hit;
            hit.click.run(mx, my, btn);
            return true;
        }
        pressed = hit;
        pressBtn = btn;
        pressX = mx;
        pressY = my;
        return true;
    }

    @Override
    public boolean mouseDragged(double dmx, double dmy, int btn, double ddx, double ddy) {
        int mx = (int) dmx;
        int my = (int) dmy;
        if (dragZone != null) {
            dragZone.drag.run(mx, my);
            return true;
        }
        if (pressed != null) {
            if (Math.abs(mx - pressX) + Math.abs(my - pressY) <= 5) return true;
            if (!pressInViewport) return true;
            pressed = null;          // it turned into a scroll gesture
            scrollDragging = true;
        }
        if (scrollDragging || pressInViewport) {
            scrollTarget -= (float) ddy;
            scroll = scrollTarget;
            clampScroll();
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double dmx, double dmy, int btn) {
        int mx = (int) dmx;
        int my = (int) dmy;
        if (pressed != null) {
            Zone z = pressed;
            pressed = null;
            if (z.has(mx, my)) z.click.run(mx, my, pressBtn);
        }
        dragZone = null;
        scrollDragging = false;
        if (windowDirty) {
            windowDirty = false;
            KynexTheme.save();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double dmx, double dmy, double horizontal, double vertical) {
        if (dmx >= vpX && dmx < vpX + vpW && dmy >= vpY && dmy < vpY + vpH) {
            scrollTarget -= (float) vertical * 28f;
            clampScroll();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        if (bindingModule != null) {
            final Module m = bindingModule;
            final int k0 = key;
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
                m.modifyKeybind(k -> k.getKeybind1941(-1).getKeybind1943(false));
            } else {
                m.modifyKeybind(k -> k.getKeybind1941(k0).getKeybind1943(false));
            }
            bindingModule = null;
            return true;
        }

        boolean ctrl = (mods & GLFW.GLFW_MOD_CONTROL) != 0;

        if (focusBuf != null) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (focusBuf.length() > 0) focusBuf.setLength(focusBuf.length() - 1);
            } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
                clearFocus();
            } else if (ctrl && key == GLFW.GLFW_KEY_V) {
                try {
                    String clip = minecraftClient.keyboard.getClipboard();
                    if (clip != null) focusBuf.append(clip.replace((char) 13, ' ').replace((char) 10, ' '));
                    if (focusBuf.length() > 64) focusBuf.setLength(64);
                } catch (Throwable ignored) {
                }
            }
            if (view == View.CATEGORY) {
                scroll = 0;
                scrollTarget = 0;
            }
            return true;
        }

        if (ctrl && (key == GLFW.GLFW_KEY_K || key == GLFW.GLFW_KEY_F)) {
            view = View.CATEGORY;
            focus(search, null);
            return true;
        }

        if (key == GLFW.GLFW_KEY_ESCAPE && themeOpen) {
            themeOpen = false;
            KynexTheme.save();
            return true;
        }
        return super.keyPressed(key, scancode, mods);
    }

    @Override
    public boolean charTyped(char chr, int mods) {
        if (focusBuf != null) {
            if (chr >= 32 && chr != 127 && focusBuf.length() < 64) {
                focusBuf.append(chr);
                if (focusBuf == search) {
                    scroll = 0;
                    scrollTarget = 0;
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        clearFocus();
        KynexTheme.save();
        super.removed();
    }
}
