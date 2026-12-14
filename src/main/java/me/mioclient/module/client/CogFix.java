package me.mioclient.module.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.mioclient.BaritoneHelper_3;
import me.mioclient.BooleanSetting;
import me.mioclient.MixinMessageIndicatorHelper;
import me.mioclient.PhaseESPHelper;
import me.mioclient.StringSetting;
import me.mioclient.api.Category;
import me.mioclient.api.Setting;
import me.mioclient.module.Module;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;

/**
 * CogFix: remembers the settings of the modules you choose (AutoCrystal, AnchorAura, AutoExp, ...)
 * and re-applies them later. Everything is driven by the ;cogfix command
 * (the ";" is the client command prefix, see Client > UI > Prefix):
 *
 *   ;cogfix              re-apply the "default" config (saves it first if it does not exist)
 *   ;cogfix save [name]  save the current settings
 *   ;cogfix load [name]  re-apply a saved config
 *   ;cogfix list         list saved configs
 *   ;cogfix delete name  delete a saved config
 *   ;cogfix export       share code of the current settings (copied to the clipboard)
 *   ;cogfix import [name] apply a share code from the clipboard (and save it as name)
 *
 * Turning the module on in the ClickGUI does the same as ";cogfix" and switches itself off again.
 */
public class CogFix extends Module {

    public Setting<String> modules;
    public Setting<Boolean> saveState;

    private static final String DEFAULT_NAME = "default";
    private static final String CODE_PREFIX = "CGF1:";

    public CogFix() {
        super("CogFix", "Save and re-apply the settings of chosen modules with the ;cogfix command", Category.CLIENT);

        // Comma separated module names, or * for every module.
        modules   = add(new StringSetting("Modules", "AutoCrystal,AnchorAura,AutoExp,BedAura"));
        // Also remember (and restore) whether each module is switched on.
        saveState = add(new BooleanSetting("SaveState", false));

        PhaseESPHelper.do1351(this);
    }

    @Override
    public void onEnable() {
        quick();
        disable();
    }

    // ------------------------------------------------------------------ commands

    /** ;cogfix : apply "default" if it exists, otherwise save it. */
    public void quick() {
        File file = fileFor(DEFAULT_NAME);
        if (file.isFile()) {
            load(DEFAULT_NAME);
        } else {
            save(DEFAULT_NAME);
        }
    }

    public void save(String name) {
        String clean = cleanName(name);
        if (clean == null) {
            say("§cTen config chi gom chu, so, - va _ (toi da 32 ky tu)");
            return;
        }
        JsonObject data = collect();
        int count = data.getAsJsonObject("modules").size();
        if (count == 0) {
            say("§cKhong tim thay module nao trong danh sach Modules: §f" + modules.getValue());
            return;
        }
        try {
            Files.writeString(fileFor(clean).toPath(), gson.toJson(data), StandardCharsets.UTF_8);
            say("Da luu §a" + clean + "§f (" + count + " module). Dung §e;cogfix load " + clean + "§f de ap dung lai.");
        } catch (Exception e) {
            say("§cKhong luu duoc: " + e.getMessage());
        }
    }

    public void load(String name) {
        String clean = cleanName(name);
        if (clean == null) {
            say("§cTen config khong hop le. Co san: " + names());
            return;
        }
        File file = fileFor(clean);
        if (!file.isFile()) {
            say("§cKhong co config '" + clean + "'. Co san: " + names());
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            say(apply(root, true, clean));
        } catch (Exception e) {
            say("§cConfig loi: " + e.getMessage());
        }
    }

    public void delete(String name) {
        String clean = cleanName(name);
        if (clean == null || !fileFor(clean).isFile()) {
            say("§cKhong co config '" + name + "'. Co san: " + names());
            return;
        }
        say(fileFor(clean).delete() ? "Da xoa §a" + clean : "§cKhong xoa duoc " + clean);
    }

    public void list() {
        say("Config da luu: §a" + names());
    }

    public void export() {
        JsonObject data = collect();
        if (data.getAsJsonObject("modules").size() == 0) {
            say("§cKhong tim thay module nao trong danh sach Modules");
            return;
        }
        String code = CODE_PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(data.toString().getBytes(StandardCharsets.UTF_8));
        try {
            minecraftClient.keyboard.setClipboard(code);
        } catch (Throwable ignored) {
        }
        try {
            Files.writeString(new File(dir(), "last_code.txt").toPath(), code, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        say("Ma chia se (da copy vao clipboard, cung luu o mio/cogfix/last_code.txt). Bam vao ma de copy:");
        if (minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal("§e" + code).styled(
                    st -> st.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))), false);
        }
    }

    public void importFromClipboard(String name) {
        String clip = null;
        try {
            clip = minecraftClient.keyboard.getClipboard();
        } catch (Throwable ignored) {
        }
        if (clip == null || !clip.trim().startsWith(CODE_PREFIX)) {
            say("§cClipboard khong co ma CGF1:... Hay copy ma truoc.");
            return;
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(clip.trim().substring(CODE_PREFIX.length())),
                    StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            // A code from somebody else may only touch the modules listed in your "Modules" setting.
            say(apply(root, false, "ma chia se"));
            String saveAs = cleanName(name == null ? "imported" : name);
            if (saveAs != null) {
                Files.writeString(fileFor(saveAs).toPath(), gson.toJson(collect()), StandardCharsets.UTF_8);
                say("Da luu thanh §a" + saveAs);
            }
        } catch (Exception e) {
            say("§cMa khong hop le: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ core

    private List<Module> targets() {
        String spec = modules.getValue() == null ? "" : modules.getValue().trim();
        boolean all = spec.equals("*");
        Set<String> wanted = new HashSet<>();
        for (String s : spec.split("[,;\\s]+")) {
            if (!s.isBlank()) wanted.add(s.toLowerCase());
        }
        List<Module> out = new ArrayList<>();
        for (Module m : BaritoneHelper_3.keyPearlSearchHelper4.getRegistry()) {
            if (m == this) continue;
            if (all || wanted.contains(m.getName().toLowerCase())) out.add(m);
        }
        return out;
    }

    private Module findModule(String name) {
        for (Module m : BaritoneHelper_3.keyPearlSearchHelper4.getRegistry()) {
            if (m != this && m.getName().equalsIgnoreCase(name)) return m;
        }
        return null;
    }

    private JsonObject collect() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonObject mods = new JsonObject();
        for (Module m : targets()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("enabled", m.isToggled());
            JsonObject settings = new JsonObject();
            for (Setting<?> s : m.getRegistry()) {
                if (s.is2352() || s.is2354()) continue;
                try {
                    settings.add(s.getConfigName(), s.toJson());
                } catch (Throwable ignored) {
                }
            }
            entry.add("settings", settings);
            mods.add(m.getName(), entry);
        }
        root.add("modules", mods);
        return root;
    }

    /** @param trusted true for your own files; false = only modules listed in "Modules" are touched */
    private String apply(JsonObject root, boolean trusted, String label) {
        if (!root.has("modules") || !root.get("modules").isJsonObject()) {
            throw new IllegalArgumentException("khong co du lieu module");
        }
        Set<Module> allowed = new HashSet<>(targets());
        int modulesDone = 0;
        int settingsDone = 0;
        List<String> skipped = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("modules").entrySet()) {
            Module m = findModule(e.getKey());
            if (m == null || (!trusted && !allowed.contains(m))) {
                skipped.add(e.getKey());
                continue;
            }
            JsonObject entry = e.getValue().getAsJsonObject();
            if (entry.has("settings") && entry.get("settings").isJsonObject()) {
                JsonObject st = entry.getAsJsonObject("settings");
                for (Setting<?> s : m.getRegistry()) {
                    if (s.is2354() || !st.has(s.getConfigName())) continue;
                    try {
                        s.fromJson(st.get(s.getConfigName()));
                        settingsDone++;
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (Boolean.TRUE.equals(saveState.getValue()) && entry.has("enabled")) {
                if (entry.get("enabled").getAsBoolean()) m.enable();
                else m.disable();
            }
            modulesDone++;
        }
        String msg = "Da ap dung §a" + label + "§f: " + modulesDone + " module, " + settingsDone + " muc.";
        if (!skipped.isEmpty()) {
            msg += " §7(bo qua: " + String.join(", ", skipped) + ")";
        }
        return msg;
    }

    // ------------------------------------------------------------------ files

    private File dir() {
        File d = new File(minecraftClient.runDirectory, "mio" + File.separator + "cogfix");
        d.mkdirs();
        return d;
    }

    private File fileFor(String name) {
        return new File(dir(), name + ".json");
    }

    /** Valid name or null. Letters, digits, - and _ only (it becomes a file name). */
    private static String cleanName(String name) {
        String n = name == null ? DEFAULT_NAME : name.trim();
        return n.matches("[A-Za-z0-9_-]{1,32}") ? n : null;
    }

    public List<String> names() {
        List<String> out = new ArrayList<>();
        File[] files = dir().listFiles((d, n) -> n.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                out.add(f.getName().substring(0, f.getName().length() - 5));
            }
        }
        return out;
    }

    private void say(String message) {
        MixinMessageIndicatorHelper.do344(Text.literal(message), MixinMessageIndicatorHelper.getMessageSignatureData337(-1));
    }
                                               }
