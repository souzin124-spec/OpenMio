package me.mioclient.module.combat;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import me.mioclient.BaritoneHelper_3;
import me.mioclient.BooleanSetting;
import me.mioclient.NumberSetting;
import me.mioclient.PhaseESPHelper;
import me.mioclient.StringSetting;
import me.mioclient.api.Category;
import me.mioclient.api.Setting;
import me.mioclient.event.Listen;
import me.mioclient.event.TickEvent;
import me.mioclient.feature.Stopwatch;
import me.mioclient.module.Module;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;

public class AutoBuyTotem extends Module {

    public Setting<Integer> targetCount;
    public Setting<String> openCommand;
    public Setting<Integer> categorySlot;
    public Setting<Integer> totemSlot;
    public Setting<Integer> buySlot;
    public Setting<Integer> openDelay;
    public Setting<Integer> stepDelay;
    public Setting<Integer> buyDelay;
    public Setting<Integer> maxBuys;
    public Setting<Boolean> disableOffhand;
    public Setting<Boolean> closeAfter;
    public Setting<Boolean> dropWhenFull;
    public Setting<Integer> clicksPerTick;
    public Setting<Boolean> hideShop;
    public Setting<Boolean> notify;

    // Config (save / load / share)
    public Setting<String> configName;
    public Setting<Boolean> saveConfig;
    public Setting<Boolean> loadConfig;
    public Setting<Boolean> exportCode;
    public Setting<String> importCode;
    private List<Setting<?>> controls;

    private static final String CODE_PREFIX = "ABT1:";
    private static final int MAX_OPEN_ATTEMPTS = 4;
    private static final int MAX_STALL_RETRIES = 2;
    private static final long RUN_TIMEOUT_MS = 60_000L;

    private final Stopwatch timer = new Stopwatch();
    private boolean wasOffhandEnabled = false;
    private int buyCount = 0;
    private int lastTotemCount = 0;
    private long lastProgressTime = 0L;
    private long runStart = 0L;
    private int openAttempts = 0;
    private int stallRetries = 0;
    private Object startPlayer = null;

    private enum Stage {
        IDLE,
        OPEN_SHOP,
        WAIT_MAIN_MENU,
        CLICK_CATEGORY,
        WAIT_CATEGORY,
        CLICK_TOTEM,
        WAIT_TOTEM,
        BUYING,
        HANDLE_FULL,
        DONE
    }

    private Stage stage = Stage.IDLE;

    public AutoBuyTotem() {
        super("AutoBuyTotem", "Tu dong /shop -> chon muc -> chon totem -> click mua", Category.PLAYER);

        targetCount    = add(new NumberSetting<>("Target", 8, 1, 64));
        openCommand    = add(new StringSetting("OpenCommand", "shop"));
        categorySlot   = add(new NumberSetting<>("CategorySlot", 0, 0, 53));
        totemSlot      = add(new NumberSetting<>("TotemSlot", 0, 0, 53));
        buySlot        = add(new NumberSetting<>("BuySlot", 0, 0, 53));
        openDelay      = add(new NumberSetting<>("OpenDelay", 250, 0, 3000));
        stepDelay      = add(new NumberSetting<>("StepDelay", 150, 0, 2000));
        buyDelay       = add(new NumberSetting<>("BuyDelay", 100, 0, 2000));
        clicksPerTick  = add(new NumberSetting<>("ClicksPerTick", 1, 1, 5));
        maxBuys        = add(new NumberSetting<>("MaxBuys", 30, 1, 64));
        disableOffhand = add(new BooleanSetting("DisableOffhand", true));
        closeAfter     = add(new BooleanSetting("CloseAfter", true));
        dropWhenFull   = add(new BooleanSetting("DropWhenFull", true));
        hideShop       = add(new BooleanSetting("HideShop", true));
        notify         = add(new BooleanSetting("Notify", false));

        configName     = add(new StringSetting("ConfigName", "default"));
        saveConfig     = add(new BooleanSetting("SaveConfig", false));
        loadConfig     = add(new BooleanSetting("LoadConfig", false));
        exportCode     = add(new BooleanSetting("ExportCode", false));
        importCode     = add(new StringSetting("ImportCode", ""));
        controls = Arrays.<Setting<?>>asList(configName, saveConfig, loadConfig, exportCode, importCode);

        button(saveConfig, this::saveConfigFile);
        button(loadConfig, this::loadConfigFile);
        button(exportCode, this::exportShareCode);
        importCode.do2339(() -> {
            String code = importCode.getValue();
            if (code == null || code.isBlank()) return;
            try {
                importShareCode(code.trim());
            } catch (Throwable t) {
                info("§cMa config khong hop le");
            } finally {
                importCode.do2333("");
            }
        });

        PhaseESPHelper.do1351(this);
    }

    @Override
    public void onEnable() {
        stage = Stage.IDLE;
        buyCount = 0;
        openAttempts = 0;
        stallRetries = 0;
        runStart = System.currentTimeMillis();
        startPlayer = is1469() ? null : minecraftClient.player;
        lastProgressTime = System.currentTimeMillis();
        lastTotemCount = countTotems();
        wasOffhandEnabled = false;
        timer.reset();
        debugMsg("Da bat");
    }

    /** Mixin đọc method này: true = ẩn UI shop nhưng vẫn giữ ScreenHandler. */
    public boolean shouldHideShop() {
        return isToggled()
                && Boolean.TRUE.equals(hideShop.getValue())
                && stage != Stage.IDLE
                && stage != Stage.DONE;
    }

    @Override
    public void onDisable() {
        if (wasOffhandEnabled) {
            setOffhand(true);
        }
        closeGhostHandler();
        stage = Stage.IDLE;
        debugMsg("Da tat");
    }

    @Listen
    public void onTick(TickEvent event) {
        // Left the world / died / module was switched on outside a world -> never keep running.
        if (is1469() || minecraftClient.player != startPlayer) {
            if (isToggled()) disable();
            return;
        }

        // Hard stop so a stuck run can never keep going forever.
        if (stage != Stage.IDLE && stage != Stage.DONE
                && System.currentTimeMillis() - runStart > RUN_TIMEOUT_MS) {
            fail("Qua 60 giay van chua xong -> dung");
            return;
        }

        if (shouldHideShop() && isGuiOpen() && minecraftClient.currentScreen == null) {
            KeyBinding.unpressAll();
        }

        int current = countTotems();
        if (current >= targetCount.getValue().intValue()) {
            debugMsg("Du totem (" + current + "/" + targetCount.getValue() + ")");
            finish();
            return;
        }

        switch (stage) {
            case IDLE -> {
                if (Boolean.TRUE.equals(disableOffhand.getValue())) {
                    Module offhand = getOffhandModule();
                    if (offhand != null && offhand.isToggled()) {
                        wasOffhandEnabled = true;
                        offhand.disable();
                    }
                }
                stage = Stage.OPEN_SHOP;
                timer.reset();
            }
            case OPEN_SHOP -> {
                sendCommand(openCommand.getValue());
                stage = Stage.WAIT_MAIN_MENU;
                timer.reset();
            }
            case WAIT_MAIN_MENU -> {
                if (isGuiOpen()) {
                    if (timer.is419(openDelay.getValue().longValue())) {
                        stage = Stage.CLICK_CATEGORY;
                        timer.reset();
                    }
                } else if (timer.is419(3000L)) {
                    reopenShop("Shop khong mo (kiem tra OpenCommand)");
                }
            }
            case CLICK_CATEGORY -> {
                if (!isGuiOpen()) {
                    reopenShop("Shop bi dong");
                    return;
                }
                clickSlot(categorySlot.getValue().intValue());
                stage = Stage.WAIT_CATEGORY;
                timer.reset();
            }
            case WAIT_CATEGORY -> {
                if (!isGuiOpen()) {
                    reopenShop("Shop bi dong");
                    return;
                }
                if (timer.is419(stepDelay.getValue().longValue())) {
                    stage = Stage.CLICK_TOTEM;
                    timer.reset();
                }
            }
            case CLICK_TOTEM -> {
                if (!isGuiOpen()) {
                    reopenShop("Shop bi dong");
                    return;
                }
                clickSlot(totemSlot.getValue().intValue());
                stage = Stage.WAIT_TOTEM;
                timer.reset();
            }
            case WAIT_TOTEM -> {
                if (!isGuiOpen()) {
                    reopenShop("Shop bi dong");
                    return;
                }
                if (timer.is419(stepDelay.getValue().longValue())) {
                    stage = Stage.BUYING;
                    lastTotemCount = countTotems();
                    lastProgressTime = System.currentTimeMillis();
                    timer.reset();
                }
            }
            case BUYING -> {
                if (buyCount >= maxBuys.getValue().intValue()) {
                    finish();
                    return;
                }
                if (isInventoryFull() && !hasTotemSpace()) {
                    stage = Stage.HANDLE_FULL;
                    timer.reset();
                    return;
                }
                if (!isGuiOpen()) {
                    reopenShop("Shop bi dong");
                    return;
                }
                if (timer.is419(buyDelay.getValue().longValue())) {
                    long now = System.currentTimeMillis();
                    if (current > lastTotemCount) {
                        lastProgressTime = now;
                        openAttempts = 0;
                        stallRetries = 0;
                    } else if (buyCount > 0 && now - lastProgressTime > 3000L) {
                        // No new totem for 3s. This is NOT "inventory full" (that is checked above).
                        if (++stallRetries > MAX_STALL_RETRIES) {
                            fail("Khong mua them duoc (co the het tien / sai slot / server cham). Khong phai do day tui.");
                        } else {
                            reopenShop("3 giay khong co totem moi");
                        }
                        return;
                    }
                    lastTotemCount = current;

                    int clicks = Math.min(
                            clicksPerTick.getValue().intValue(),
                            maxBuys.getValue().intValue() - buyCount
                    );
                    for (int i = 0; i < clicks; i++) {
                        clickSlot(buySlot.getValue().intValue());
                        buyCount++;
                    }
                    timer.reset();
                }
            }
            case HANDLE_FULL -> {
                if (Boolean.TRUE.equals(dropWhenFull.getValue())) {
                    if (tryDropJunk()) {
                        lastProgressTime = System.currentTimeMillis();
                        stage = Stage.BUYING;
                        timer.reset();
                    } else {
                        fail("Tui day, khong con cho chua totem");
                    }
                } else {
                    fail("Tui day (bat DropWhenFull hoac don tui)");
                }
            }
            case DONE -> {}
        }
    }

    private boolean isInventoryFull() {
        for (int i = 0; i < 36; i++) {
            if (minecraftClient.player.getInventory().getStack(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean hasTotemSpace() {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = minecraftClient.player.getInventory().getStack(i);
            if (stack.isEmpty()) return true;
            if (stack.isOf(Items.TOTEM_OF_UNDYING) && stack.getCount() < stack.getMaxCount()) {
                return true;
            }
        }
        return false;
    }

    private int invIndexToScreenSlot(int invIndex) {
        int handlerSize = minecraftClient.player.currentScreenHandler.slots.size();
        if (handlerSize <= 36) {
            return invIndex < 9 ? invIndex + 36 : invIndex;
        }
        int containerSlots = handlerSize - 36;
        if (invIndex < 9) {
            return containerSlots + 27 + invIndex;
        }
        return containerSlots + (invIndex - 9);
    }

    private boolean tryDropJunk() {
        Item[] junk = {
                Items.COBBLESTONE, Items.DIRT, Items.STONE, Items.NETHERRACK,
                Items.GRAVEL, Items.SAND, Items.ANDESITE, Items.DIORITE,
                Items.GRANITE, Items.DEEPSLATE, Items.COBBLED_DEEPSLATE,
                Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.BONE, Items.STRING,
                Items.GUNPOWDER, Items.ARROW, Items.WHEAT_SEEDS, Items.OAK_SAPLING
        };

        for (int i = 0; i < 36; i++) {
            ItemStack stack = minecraftClient.player.getInventory().getStack(i);
            if (stack.isEmpty() || stack.isOf(Items.TOTEM_OF_UNDYING)) continue;

            for (Item item : junk) {
                if (stack.isOf(item)) {
                    if (minecraftClient.interactionManager != null) {
                        int syncId = minecraftClient.player.currentScreenHandler.syncId;
                        int slotId = invIndexToScreenSlot(i);
                        minecraftClient.interactionManager.clickSlot(
                                syncId, slotId, 1, SlotActionType.THROW, minecraftClient.player);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private void clickSlot(int slot) {
        if (slot < 0) return;
        if (!isGuiOpen()) return;
        if (minecraftClient.interactionManager != null) {
            int syncId = minecraftClient.player.currentScreenHandler.syncId;
            minecraftClient.interactionManager.clickSlot(
                    syncId, slot, 0, SlotActionType.PICKUP, minecraftClient.player);
        }
    }

    /** True khi container shop đang mở (kể cả khi UI bị ẩn). */
    private boolean isGuiOpen() {
        return minecraftClient.player != null
                && minecraftClient.player.currentScreenHandler != minecraftClient.player.playerScreenHandler;
    }

    /** A container is open on the client but no container screen is shown (the hidden shop). */
    private boolean isGhostHandler() {
        return isGuiOpen() && !(minecraftClient.currentScreen instanceof HandledScreen<?>);
    }

    /**
     * Closes the hidden shop without touching whatever screen is open (e.g. the ClickGUI):
     * tells the server and resets the client handler.
     */
    private void closeGhostHandler() {
        var player = minecraftClient.player;
        if (player == null || !isGhostHandler()) return;
        if (player.networkHandler != null) {
            player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(player.currentScreenHandler.syncId));
        }
        player.currentScreenHandler = player.playerScreenHandler;
    }

    private void reopenShop(String reason) {
        if (++openAttempts > MAX_OPEN_ATTEMPTS) {
            fail(reason + " -> da thu " + MAX_OPEN_ATTEMPTS + " lan, dung");
            return;
        }
        debugMsg(reason + " -> mo lai shop (" + openAttempts + "/" + MAX_OPEN_ATTEMPTS + ")");
        closeGhostHandler();
        stage = Stage.OPEN_SHOP;
        timer.reset();
    }

    /** Stops the module and always tells the player why (one line). */
    private void fail(String reason) {
        info("§c" + reason);
        finish();
    }

    private void finish() {
        if (isGhostHandler()) {
            closeGhostHandler();
        } else if (Boolean.TRUE.equals(closeAfter.getValue()) && isGuiOpen()) {
            minecraftClient.player.closeHandledScreen();
        }
        if (wasOffhandEnabled) {
            setOffhand(true);
        }
        stage = Stage.DONE;
        disable();
    }

    private int countTotems() {
        if (minecraftClient.player == null) return 0;
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = minecraftClient.player.getInventory().getStack(i);
            if (stack.isOf(Items.TOTEM_OF_UNDYING)) {
                count += stack.getCount();
            }
        }
        if (minecraftClient.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            count += minecraftClient.player.getOffHandStack().getCount();
        }
        return count;
    }

    private void sendCommand(String cmd) {
        if (cmd == null || cmd.isBlank()
                || minecraftClient.player == null
                || minecraftClient.player.networkHandler == null) return;
        String clean = cmd.trim();
        if (clean.startsWith("/")) clean = clean.substring(1);
        minecraftClient.player.networkHandler.sendChatCommand(clean);
    }

    private void sendChat(String msg) {
        if (Boolean.TRUE.equals(notify.getValue()) && minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal(msg), false);
        }
    }

    private void debugMsg(String msg) {
        sendChat("§7[AutoBuyTotem] §f" + msg);
    }

    /** Message that is always shown (results of config actions, why the module stopped). */
    private void info(String msg) {
        if (minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal("§b[AutoBuyTotem] §f" + msg), false);
        }
    }

    // ------------------------------------------------------------------ config

    /** Turns a boolean setting into a button: runs the action once, then switches itself back off. */
    private void button(Setting<Boolean> setting, Runnable action) {
        setting.do2339(() -> {
            if (!Boolean.TRUE.equals(setting.getValue())) return;
            try {
                action.run();
            } catch (Throwable t) {
                info("§cLoi config: " + t.getMessage());
            } finally {
                setting.do2333(false);
            }
        });
    }

    private boolean isControl(Setting<?> setting) {
        return controls.contains(setting);
    }

    private JsonObject collectSettings() {
        JsonObject out = new JsonObject();
        for (Setting<?> setting : getRegistry()) {
            if (isControl(setting)) continue;
            try {
                out.add(setting.getConfigName(), setting.toJson());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private int applySettings(JsonObject in) {
        int applied = 0;
        for (Setting<?> setting : getRegistry()) {
            if (isControl(setting)) continue;
            JsonElement value = in.get(setting.getConfigName());
            if (value == null || value.isJsonNull()) continue;
            try {
                setting.fromJson(value);
                applied++;
            } catch (Throwable ignored) {
            }
        }
        return applied;
    }

    private File configDir() {
        File dir = new File(minecraftClient.runDirectory, "mio" + File.separator + "autobuytotem");
        dir.mkdirs();
        return dir;
    }

    /** Valid name or null. Letters, digits, - and _ only (it becomes a file name). */
    private String cleanConfigName() {
        String name = configName.getValue() == null ? "" : configName.getValue().trim();
        return name.matches("[A-Za-z0-9_-]{1,32}") ? name : null;
    }

    private String availableConfigs() {
        File[] files = configDir().listFiles((dir, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) return "(chua co config nao)";
        StringBuilder sb = new StringBuilder();
        for (File f : files) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(f.getName(), 0, f.getName().length() - 5);
        }
        return sb.toString();
    }

    private void saveConfigFile() {
        String name = cleanConfigName();
        if (name == null) {
            info("§cTen config chi gom chu, so, - va _ (toi da 32 ky tu)");
            return;
        }
        try {
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(collectSettings());
            Files.writeString(new File(configDir(), name + ".json").toPath(), json, StandardCharsets.UTF_8);
            info("Da luu config §a" + name);
        } catch (Exception e) {
            info("§cKhong luu duoc: " + e.getMessage());
        }
    }

    private void loadConfigFile() {
        String name = cleanConfigName();
        if (name == null) {
            info("§cTen config khong hop le. Co san: " + availableConfigs());
            return;
        }
        File file = new File(configDir(), name + ".json");
        if (!file.isFile()) {
            info("§cKhong co config '" + name + "'. Co san: " + availableConfigs());
            return;
        }
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            int n = applySettings(root.getAsJsonObject());
            info("Da nap config §a" + name + "§f (" + n + " muc). Lenh mo shop: §e/" + openCommand.getValue());
        } catch (Exception e) {
            info("§cConfig loi: " + e.getMessage());
        }
    }

    private void exportShareCode() {
        String json = collectSettings().toString();
        String code = CODE_PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
        try {
            minecraftClient.keyboard.setClipboard(code);
        } catch (Throwable ignored) {
        }
        try {
            Files.writeString(new File(configDir(), "last_code.txt").toPath(), code, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        info("Ma chia se (da copy vao clipboard, cung luu o mio/autobuytotem/last_code.txt):");
        if (minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal("§e" + code).styled(
                    st -> st.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))), false);
        }
        info("§7(bam vao ma de copy)");
    }

    private void importShareCode(String code) {
        String json;
        if (code.startsWith(CODE_PREFIX)) {
            json = new String(Base64.getUrlDecoder().decode(code.substring(CODE_PREFIX.length()).trim()),
                    StandardCharsets.UTF_8);
        } else if (code.startsWith("{")) {
            json = code;
        } else {
            throw new IllegalArgumentException("sai dinh dang");
        }
        int n = applySettings(JsonParser.parseString(json).getAsJsonObject());
        info("Da nhap config (" + n + " muc).");
        info("§eKiem tra lenh mo shop truoc khi bat: §f/" + openCommand.getValue());
    }

    private Module getOffhandModule() {
        try {
            return BaritoneHelper_3.baritoneHelper_4.getModule117(Offhand.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void setOffhand(boolean enable) {
        Module offhand = getOffhandModule();
        if (offhand == null) return;
        if (enable && !offhand.isToggled()) {
            offhand.enable();
        } else if (!enable && offhand.isToggled()) {
            offhand.disable();
        }
        if (enable) wasOffhandEnabled = false;
    }
}
