package me.mioclient.module.client;

import java.util.ArrayList;
import java.util.List;
import me.mioclient.BaritoneHelper_3;
import me.mioclient.BooleanSetting;
import me.mioclient.KynexDraw;
import me.mioclient.KynexTheme;
import me.mioclient.PhaseESPHelper;
import me.mioclient.api.Category;
import me.mioclient.api.Setting;
import me.mioclient.module.Module;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.gui.DrawContext;

/** HUD extras from the reference video: status bar (fps / ping / name), keybind list and FPS graph. */
public class KynexOverlay extends Module {

    public Setting<Boolean> statusBar;
    public Setting<Boolean> keybinds;
    public Setting<Boolean> performance;

    private final int[] fps = new int[60];
    private int fpsPos = 0;
    private long lastSample = 0L;

    public KynexOverlay() {
        super("Overlay", "Status bar, keybind list and FPS graph", Category.HUD);

        statusBar   = add(new BooleanSetting("StatusBar", true));
        keybinds    = add(new BooleanSetting("Keybinds", true));
        performance = add(new BooleanSetting("Performance", true));

        PhaseESPHelper.do1351(this);
        HudRenderCallback.EVENT.register((context, tickCounter) -> render(context));
    }

    private void render(DrawContext c) {
        if (!isToggled() || minecraftClient.player == null || minecraftClient.options.hudHidden) return;
        KynexTheme.load();
        sampleFps();

        int x = 4;
        int y = 4;
        if (Boolean.TRUE.equals(statusBar.getValue())) y = drawStatus(c, x, y) + 4;
        if (Boolean.TRUE.equals(keybinds.getValue())) y = drawKeybinds(c, x, y) + 4;
        if (Boolean.TRUE.equals(performance.getValue())) drawPerformance(c, x, y);
    }

    private void sampleFps() {
        long now = System.currentTimeMillis();
        if (now - lastSample < 250) return;
        lastSample = now;
        fps[fpsPos] = minecraftClient.getCurrentFps();
        fpsPos = (fpsPos + 1) % fps.length;
    }

    private int ping() {
        try {
            var handler = minecraftClient.getNetworkHandler();
            if (handler == null || minecraftClient.player == null) return 0;
            var entry = handler.getPlayerListEntry(minecraftClient.player.getUuid());
            return entry == null ? 0 : entry.getLatency();
        } catch (Throwable t) {
            return 0;
        }
    }

    private int drawStatus(DrawContext c, int x, int y) {
        String f = minecraftClient.getCurrentFps() + " fps";
        String p = ping() + " ms";
        String n = minecraftClient.getSession().getUsername();
        int sep = 10;
        int w = 8 + KynexDraw.w("MIO") + sep + KynexDraw.w(f) + sep + KynexDraw.w(p) + sep + KynexDraw.w(n) + 8;
        KynexDraw.round(c, x, y, w, 16, 6, 0xB4101015);
        KynexDraw.ring(c, x, y, w, 16, 6, 0xFF2A2A34);
        int tx = x + 8;
        KynexDraw.text(c, "MIO", tx, y + 4, KynexTheme.a());
        tx += KynexDraw.w("MIO") + sep;
        KynexDraw.text(c, f, tx, y + 4, 0xFFEDEDF2);
        tx += KynexDraw.w(f) + sep;
        KynexDraw.text(c, p, tx, y + 4, 0xFFEDEDF2);
        tx += KynexDraw.w(p) + sep;
        KynexDraw.text(c, n, tx, y + 4, 0xFF9A9AA8);
        return y + 16;
    }

    private int drawKeybinds(DrawContext c, int x, int y) {
        List<Module> list = new ArrayList<>();
        for (Module m : BaritoneHelper_3.keyPearlSearchHelper4.getRegistry()) {
            if (m != this && !m.getKeybind().is1944()) list.add(m);
        }
        if (list.size() > 8) list = list.subList(0, 8);

        int w = 76;
        for (Module m : list) {
            w = Math.max(w, KynexDraw.w(m.getName()) + KynexDraw.w(m.getKeybind().getString773()) + 30);
        }
        int h = 16 + Math.max(1, list.size()) * 10;
        KynexDraw.round(c, x, y, w, h, 6, 0xB4101015);
        KynexDraw.ring(c, x, y, w, h, 6, 0xFF2A2A34);
        KynexDraw.text(c, "Keybinds", x + 8, y + 4, 0xFFEDEDF2);
        int ry = y + 16;
        if (list.isEmpty()) {
            KynexDraw.text(c, "none", x + 8, ry, 0xFF7A7A88);
        }
        for (Module m : list) {
            KynexDraw.circle(c, x + 11, ry + 4, 2, m.isToggled() ? KynexTheme.a() : 0xFF55555F);
            KynexDraw.text(c, m.getName(), x + 18, ry, m.isToggled() ? 0xFFEDEDF2 : 0xFF8D8D9A);
            KynexDraw.textR(c, m.getKeybind().getString773(), x + w - 7, ry, 0xFF8D8D9A);
            ry += 10;
        }
        return y + h;
    }

    private void drawPerformance(DrawContext c, int x, int y) {
        int w = 96;
        int h = 46;
        KynexDraw.round(c, x, y, w, h, 6, 0xB4101015);
        KynexDraw.ring(c, x, y, w, h, 6, 0xFF2A2A34);
        KynexDraw.text(c, "Performance", x + 8, y + 4, 0xFFEDEDF2);
        String cur = String.valueOf(minecraftClient.getCurrentFps());
        KynexDraw.textR(c, cur + " fps", x + w - 7, y + 4, KynexTheme.a());

        int max = 60;
        for (int v : fps) max = Math.max(max, v);
        int gx = x + 8;
        int gy = y + 16;
        int gh = h - 22;
        for (int i = 0; i < fps.length; i++) {
            int v = fps[(fpsPos + i) % fps.length];
            int bh = Math.max(1, v * gh / max);
            int col = KynexDraw.mix(KynexTheme.b(), KynexTheme.a(), i / (float) fps.length);
            c.fill(gx + i, gy + gh - bh, gx + i + 1, gy + gh, KynexDraw.alpha(col, 200));
        }
    }
                }
