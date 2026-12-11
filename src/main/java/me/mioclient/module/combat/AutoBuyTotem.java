package me.mioclient.module.combat;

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
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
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
    public Setting<Boolean> debug;

    private final Stopwatch timer = new Stopwatch();
    private boolean wasOffhandEnabled = false;
    private int buyCount = 0;
    private int lastTotemCount = 0;
    private int stuckCounter = 0;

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
        super("AutoBuyTotem", "Tu dong /shop -> chon muc -> chon totem -> click mua", Category.COMBAT);

        // NumberSetting: (name, default, min, max) — KHÔNG có step
        targetCount    = new NumberSetting<>("Target", 8, 1, 64);
        openCommand    = new StringSetting("OpenCommand", "shop");
        categorySlot   = new NumberSetting<>("CategorySlot", 0, 0, 53);
        totemSlot      = new NumberSetting<>("TotemSlot", 0, 0, 53);
        buySlot        = new NumberSetting<>("BuySlot", 0, 0, 53);
        openDelay      = new NumberSetting<>("OpenDelay", 600, 200, 3000);
        stepDelay      = new NumberSetting<>("StepDelay", 500, 150, 2000);
        buyDelay       = new NumberSetting<>("BuyDelay", 700, 200, 2000);
        maxBuys        = new NumberSetting<>("MaxBuys", 30, 1, 64);
        disableOffhand = new BooleanSetting("DisableOffhand", true);
        closeAfter     = new BooleanSetting("CloseAfter", true);
        dropWhenFull   = new BooleanSetting("DropWhenFull", true);
        debug          = new BooleanSetting("Debug", true);

        // Đăng ký settings với loader (bắt buộc để hiện trong GUI)
        PhaseESPHelper.do1351(this);
    }

    @Override
    public void onEnable() {
        stage = Stage.IDLE;
        buyCount = 0;
        stuckCounter = 0;
        lastTotemCount = countTotems();
        wasOffhandEnabled = false;
        timer.reset();
        debugMsg("Module bat - Target: " + targetCount.getValue());
    }

    @Override
    public void onDisable() {
        if (wasOffhandEnabled) {
            setOffhand(true);
        }
        stage = Stage.IDLE;
        debugMsg("Module tat");
    }

    @Listen
    public void onTick(TickEvent event) {
        if (is1469()) return; // player/world null

        int current = countTotems();
        if (current >= targetCount.getValue().intValue()) {
            debugMsg("Du totem (" + current + "/" + targetCount.getValue() + ") -> xong");
            finish();
            return;
        }

        switch (stage) {
            case IDLE -> {
                if (disableOffhand.getValue()) {
                    Module offhand = getOffhandModule();
                    if (offhand != null && offhand.isToggled()) {
                        wasOffhandEnabled = true;
                        offhand.disable();
                        debugMsg("Da tat Offhand");
                    }
                }
                stage = Stage.OPEN_SHOP;
                timer.reset();
            }
            case OPEN_SHOP -> {
                sendCommand(openCommand.getValue());
                debugMsg("Gui lenh /" + openCommand.getValue());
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
                    debugMsg("Timeout mo shop -> thu lai");
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                }
            }
            case CLICK_CATEGORY -> {
                if (!isGuiOpen()) {
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                clickSlot(categorySlot.getValue().intValue());
                debugMsg("Click CategorySlot: " + categorySlot.getValue());
                stage = Stage.WAIT_CATEGORY;
                timer.reset();
            }
            case WAIT_CATEGORY -> {
                if (!isGuiOpen()) {
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                if (timer.is419(stepDelay.getValue().longValue())) {
                    stage = Stage.CLICK_TOTEM;
                    timer.reset();
                }
            }
            case CLICK_TOTEM -> {
                if (!isGuiOpen()) {
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                clickSlot(totemSlot.getValue().intValue());
                debugMsg("Click TotemSlot: " + totemSlot.getValue());
                stage = Stage.WAIT_TOTEM;
                timer.reset();
            }
            case WAIT_TOTEM -> {
                if (!isGuiOpen()) {
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                if (timer.is419(stepDelay.getValue().longValue())) {
                    stage = Stage.BUYING;
                    lastTotemCount = countTotems();
                    stuckCounter = 0;
                    timer.reset();
                }
            }
            case BUYING -> {
                if (buyCount >= maxBuys.getValue().intValue()) {
                    debugMsg("Dat MaxBuys -> dung");
                    finish();
                    return;
                }
                if (isInventoryFull() && !hasTotemSpace()) {
                    debugMsg("Tui day / khong con cho chua totem");
                    stage = Stage.HANDLE_FULL;
                    timer.reset();
                    return;
                }
                if (!isGuiOpen()) {
                    debugMsg("GUI bi dong -> mo lai tu dau");
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                if (timer.is419(buyDelay.getValue().longValue())) {
                    clickSlot(buySlot.getValue().intValue());
                    buyCount++;
                    debugMsg("Click BuySlot " + buySlot.getValue() + " (" + buyCount + ")");

                    int now = countTotems();
                    if (now <= lastTotemCount) {
                        stuckCounter++;
                        if (stuckCounter >= 4) {
                            debugMsg("Mua 4 lan ma totem khong tang -> co the full hoac sai slot");
                            stage = Stage.HANDLE_FULL;
                            timer.reset();
                            return;
                        }
                    } else {
                        stuckCounter = 0;
                        lastTotemCount = now;
                    }
                    timer.reset();
                }
            }
            case HANDLE_FULL -> {
                if (dropWhenFull.getValue()) {
                    if (tryDropJunk()) {
                        debugMsg("Da drop item rac -> tiep tuc mua");
                        stuckCounter = 0;
                        stage = Stage.BUYING;
                        timer.reset();
                    } else {
                        debugMsg("Khong con gi de drop / van full -> dung");
                        sendChat("§c[AutoBuyTotem] Tui day, khong mua them duoc!");
                        finish();
                    }
                } else {
                    sendChat("§c[AutoBuyTotem] Tui day! Bat DropWhenFull hoac don tui.");
                    finish();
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

    /** Map inventory index (0-35) -> slot index trong currentScreenHandler khi GUI container đang mở. */
    private int invIndexToScreenSlot(int invIndex) {
        // Player inventory trong container GUI thường nằm sau các slot container.
        // Với chest/shop 54-slot (6 hàng): player inv bắt đầu từ 54.
        // Generic: dùng size - 36 + index (chuẩn cho hầu hết container GUI).
        int handlerSize = minecraftClient.player.currentScreenHandler.slots.size();
        if (handlerSize <= 36) {
            // Chỉ player inventory (InventoryScreen)
            return invIndex < 9 ? invIndex + 36 : invIndex;
        }
        int containerSlots = handlerSize - 36;
        if (invIndex < 9) {
            return containerSlots + 27 + invIndex; // hotbar
        }
        return containerSlots + (invIndex - 9); // main inv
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
                                syncId,
                                slotId,
                                1, // button 1 = drop 1 (THROW)
                                SlotActionType.THROW,
                                minecraftClient.player
                        );
                    }
                    debugMsg("Drop junk slot " + i + " (" + stack.getName().getString() + ")");
                    return true;
                }
            }
        }
        return false;
    }

    private void clickSlot(int slot) {
        if (slot < 0) return;
        if (!(minecraftClient.currentScreen instanceof HandledScreen<?>)) {
            debugMsg("Khong co GUI de click slot " + slot);
            return;
        }
        if (minecraftClient.interactionManager != null) {
            int syncId = minecraftClient.player.currentScreenHandler.syncId;
            // PICKUP = left click
            minecraftClient.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, minecraftClient.player);
        }
    }

    private boolean isGuiOpen() {
        return minecraftClient.currentScreen instanceof HandledScreen<?>
                || minecraftClient.currentScreen instanceof GenericContainerScreen;
    }

    private void finish() {
        if (closeAfter.getValue() && minecraftClient.currentScreen != null) {
            minecraftClient.player.closeHandledScreen();
        }
        if (wasOffhandEnabled) {
            setOffhand(true);
            debugMsg("Da bat lai Offhand");
        }
        stage = Stage.DONE;
        disable();
    }

    private int countTotems() {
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
        if (minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal(msg), false);
        }
    }

    private void debugMsg(String msg) {
        if (Boolean.TRUE.equals(debug.getValue())) {
            sendChat("§7[AutoBuyTotem] §f" + msg);
        }
    }

    private Module getOffhandModule() {
        try {
            // Phải lấy đúng class Offhand, không phải Module.class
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
