package me.mioclient.module.combat;

import me.mioclient.BaritoneHelper_3;
import me.mioclient.NumberSetting;
import me.mioclient.StringSetting;
import me.mioclient.BooleanSetting;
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
        super("AutoBuyTotem", "Tự động /shop → chọn mục → chọn totem → click mua", Category.COMBAT);

        targetCount    = add(new NumberSetting("Target", 8, 1, 64, 1));
        openCommand    = add(new StringSetting("OpenCommand", "shop"));
        categorySlot   = add(new NumberSetting("CategorySlot", 0, 0, 53, 1));
        totemSlot      = add(new NumberSetting("TotemSlot", 0, 0, 53, 1));
        buySlot        = add(new NumberSetting("BuySlot", 0, 0, 53, 1));
        openDelay      = add(new NumberSetting("OpenDelay", 600, 200, 3000, 50));
        stepDelay      = add(new NumberSetting("StepDelay", 500, 150, 2000, 50));
        buyDelay       = add(new NumberSetting("BuyDelay", 700, 200, 2000, 50));
        maxBuys        = add(new NumberSetting("MaxBuys", 30, 1, 64, 1));
        disableOffhand = add(new BooleanSetting("DisableOffhand", true));
        closeAfter     = add(new BooleanSetting("CloseAfter", true));
        dropWhenFull   = add(new BooleanSetting("DropWhenFull", true));
        debug          = add(new BooleanSetting("Debug", true));
    }

    @Override
    public void onEnable() {
        stage = Stage.IDLE;
        buyCount = 0;
        stuckCounter = 0;
        lastTotemCount = countTotems();
        wasOffhandEnabled = false;
        timer.reset();
        debugMsg("Module bật - Target: " + targetCount.getValue());
    }

    @Override
    public void onDisable() {
        if (wasOffhandEnabled) {
            setOffhand(true);
        }
        stage = Stage.IDLE;
        debugMsg("Module tắt");
    }

    @Listen
    public void onTick(TickEvent event) {
        if (mc.player == null || mc.world == null) return;

        int current = countTotems();
        if (current >= targetCount.getValue()) {
            debugMsg("Đủ totem (" + current + "/" + targetCount.getValue() + ") → xong");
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
                        debugMsg("Đã tắt Offhand");
                    }
                }
                stage = Stage.OPEN_SHOP;
                timer.reset();
            }
            case OPEN_SHOP -> {
                sendCommand(openCommand.getValue());
                debugMsg("Gửi lệnh /" + openCommand.getValue());
                stage = Stage.WAIT_MAIN_MENU;
                timer.reset();
            }
            case WAIT_MAIN_MENU -> {
                if (isGuiOpen()) {
                    if (timer.passed(openDelay.getValue())) {
                        stage = Stage.CLICK_CATEGORY;
                        timer.reset();
                    }
                } else if (timer.passed(3000)) {
                    debugMsg("Timeout mở shop → thử lại");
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
                clickSlot(categorySlot.getValue());
                debugMsg("Click CategorySlot: " + categorySlot.getValue());
                stage = Stage.WAIT_CATEGORY;
                timer.reset();
            }
            case WAIT_CATEGORY -> {
                if (timer.passed(stepDelay.getValue())) {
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
                clickSlot(totemSlot.getValue());
                debugMsg("Click TotemSlot: " + totemSlot.getValue());
                stage = Stage.WAIT_TOTEM;
                timer.reset();
            }
            case WAIT_TOTEM -> {
                if (timer.passed(stepDelay.getValue())) {
                    stage = Stage.BUYING;
                    lastTotemCount = countTotems();
                    stuckCounter = 0;
                    timer.reset();
                }
            }
            case BUYING -> {
                if (buyCount >= maxBuys.getValue()) {
                    debugMsg("Đạt MaxBuys → dừng");
                    finish();
                    return;
                }
                if (isInventoryFull() && !hasTotemSpace()) {
                    debugMsg("Túi đầy / không còn chỗ chứa totem");
                    stage = Stage.HANDLE_FULL;
                    timer.reset();
                    return;
                }
                if (!isGuiOpen()) {
                    debugMsg("GUI bị đóng → mở lại từ đầu");
                    stage = Stage.OPEN_SHOP;
                    timer.reset();
                    return;
                }
                if (timer.passed(buyDelay.getValue())) {
                    clickSlot(buySlot.getValue());
                    buyCount++;
                    debugMsg("Click BuySlot " + buySlot.getValue() + " (" + buyCount + ")");

                    int now = countTotems();
                    if (now <= lastTotemCount) {
                        stuckCounter++;
                        if (stuckCounter >= 4) {
                            debugMsg("Mua 4 lần mà totem không tăng → có thể full hoặc sai slot");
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
                        debugMsg("Đã drop item rác → tiếp tục mua");
                        stuckCounter = 0;
                        stage = Stage.BUYING;
                        timer.reset();
                    } else {
                        debugMsg("Không còn gì để drop / vẫn full → dừng");
                        sendChat("§c[AutoBuyTotem] Túi đầy, không mua thêm được!");
                        finish();
                    }
                } else {
                    sendChat("§c[AutoBuyTotem] Túi đầy! Bật DropWhenFull hoặc dọn túi.");
                    finish();
                }
            }
            case DONE -> {}
        }
    }

    private boolean isInventoryFull() {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean hasTotemSpace() {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isEmpty()) return true;
            if (stack.isOf(Items.TOTEM_OF_UNDYING) && stack.getCount() < stack.getMaxCount()) {
                return true;
            }
        }
        return false;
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
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isEmpty() || stack.isOf(Items.TOTEM_OF_UNDYING)) continue;

            for (Item item : junk) {
                if (stack.isOf(item)) {
                    if (mc.interactionManager != null) {
                        mc.interactionManager.clickSlot(
                                mc.player.playerScreenHandler.syncId,
                                i < 9 ? i + 36 : i,
                                1,
                                SlotActionType.THROW,
                                mc.player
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
        if (!(mc.currentScreen instanceof HandledScreen<?>)) {
            debugMsg("Không có GUI để click slot " + slot);
            return;
        }
        if (mc.interactionManager != null) {
            int syncId = mc.player.currentScreenHandler.syncId;
            mc.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, mc.player);
        }
    }

    private boolean isGuiOpen() {
        return mc.currentScreen instanceof HandledScreen<?>
                || mc.currentScreen instanceof GenericContainerScreen;
    }

    private void finish() {
        if (closeAfter.getValue() && mc.currentScreen != null) {
            mc.player.closeHandledScreen();
        }
        if (wasOffhandEnabled) {
            setOffhand(true);
            debugMsg("Đã bật lại Offhand");
        }
        stage = Stage.DONE;
        disable();
    }

    private int countTotems() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.TOTEM_OF_UNDYING)) {
                count += stack.getCount();
            }
        }
        if (mc.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            count += mc.player.getOffHandStack().getCount();
        }
        return count;
    }

    private void sendCommand(String cmd) {
        if (cmd == null || cmd.isBlank() || mc.player == null || mc.player.networkHandler == null) return;
        String clean = cmd.trim();
        if (clean.startsWith("/")) clean = clean.substring(1);
        mc.player.networkHandler.sendChatCommand(clean);
    }

    private void sendChat(String msg) {
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal(msg), false);
        }
    }

    private void debugMsg(String msg) {
        if (debug.getValue()) {
            sendChat("§7[AutoBuyTotem] §f" + msg);
        }
    }

    private Module getOffhandModule() {
        try {
            return BaritoneHelper_3.baritoneHelper_4.getModule117(Module.class);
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
rentScreen instanceof HandledScreen<?>)) {
            debugMsg("Không có GUI để click slot " + slot);
            return;
        }
        int syncId = mc.player.currentScreenHandler.syncId;
        mc.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, mc.player);
    }

    private boolean isGuiOpen() {
        return mc.currentScreen instanceof HandledScreen<?>
                || mc.currentScreen instanceof GenericContainerScreen;
    }

    private void finish() {
        if (closeAfter.getValue() && mc.currentScreen != null) {
            mc.player.closeHandledScreen();
        }
        if (wasOffhandEnabled) {
            setOffhand(true);
            debugMsg("Đã bật lại Offhand");
        }
        stage = Stage.DONE;
        disable();
    }

    private int countTotems() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.TOTEM_OF_UNDYING)) {
                count += stack.getCount();
            }
        }
        if (mc.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            count += mc.player.getOffHandStack().getCount();
        }
        return count;
    }

    private void sendCommand(String cmd) {
        if (cmd == null || cmd.isBlank()) return;
        cmd = cmd.trim();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        mc.player.networkHandler.sendChatCommand(cmd);
    }

    private void sendChat(String msg) {
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal(msg), false);
        }
    }

    private void debugMsg(String msg) {
        if (debug.getValue()) {
            sendChat("§7[AutoBuyTotem] §f" + msg);
        }
    }

    private Offhand getOffhand() {
        try {
            return (Offhand) BaritoneHelper_3.baritoneHelper_4.getModule117(Offhand.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void setOffhand(boolean enable) {
        Offhand offhand = getOffhand();
        if (offhand == null) return;
        if (enable && !offhand.isToggled()) {
            offhand.enable();
        } else if (!enable && offhand.isToggled()) {
            offhand.disable();
        }
        if (enable) wasOffhandEnabled = false;
    }
}
