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
import net.minecraft.client.option.KeyBinding;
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
    public Setting<Integer> clicksPerTick;
    public Setting<Boolean> hideShop;
    public Setting<Boolean> notify;

    private final Stopwatch timer = new Stopwatch();
    private boolean wasOffhandEnabled = false;
    private int buyCount = 0;
    private int lastTotemCount = 0;
    private long lastProgressTime = 0L;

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

        PhaseESPHelper.do1351(this);
    }

    @Override
    public void onEnable() {
        stage = Stage.IDLE;
        buyCount = 0;
        lastProgressTime = System.currentTimeMillis();
        lastTotemCount = countTotems();
        wasOffhandEnabled = false;
        timer.reset();
        debugMsg("Module bat - Target: " + targetCount.getValue());
    }

    /** Read by MixinClientPlayNetworkHandler: true while the shop screen should not be shown. */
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
        closeHiddenShop();
        stage = Stage.IDLE;
        debugMsg("Module tat");
    }

    @Listen
    public void onTick(TickEvent event) {
        if (is1469()) return;

        // A real GUI blocks movement; keep the player still while the shop is hidden.
        if (shouldHideShop() && isGuiOpen() && minecraftClient.currentScreen == null) {
            KeyBinding.unpressAll();
        }

        int current = countTotems();
        if (current >= targetCount.getValue().intValue()) {
            debugMsg("Du totem (" + current + "/" + targetCount.getValue() + ") -> xong");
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
                    lastProgressTime = System.currentTimeMillis();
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
                    // Judge progress by time, not click count: the server needs time to answer.
                    long now = System.currentTimeMillis();
                    if (current > lastTotemCount) {
                        lastProgressTime = now;
                    } else if (buyCount > 0 && now - lastProgressTime > 3000L) {
                        debugMsg("3 giay khong co totem moi -> co the full hoac sai slot");
                        stage = Stage.HANDLE_FULL;
                        timer.reset();
                        return;
                    }
                    lastTotemCount = current;

                    int clicks = Math.min(clicksPerTick.getValue().intValue(),
                            maxBuys.getValue().intValue() - buyCount);
                    for (int i = 0; i < clicks; i++) {
                        clickSlot(buySlot.getValue().intValue());
                        buyCount++;
                    }
                    debugMsg("Click BuySlot " + buySlot.getValue() + " (" + buyCount + ")");
                    timer.reset();
                }
            }
            case HANDLE_FULL -> {
                if (Boolean.TRUE.equals(dropWhenFull.getValue())) {
                    if (tryDropJunk()) {
                        debugMsg("Da drop item rac -> tiep tuc mua");
                        lastProgressTime = System.currentTimeMillis();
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
                    debugMsg("Drop junk slot " + i + " (" + stack.getName().getString() + ")");
                    return true;
                }
            }
        }
        return false;
    }

    private void clickSlot(int slot) {
        if (slot < 0) return;
        if (!isGuiOpen()) {
            debugMsg("Khong co GUI de click slot " + slot);
            return;
        }
        var handler = minecraftClient.player.currentScreenHandler;
        String what = slot < handler.slots.size()
                ? handler.slots.get(slot).getStack().getName().getString()
                : "OUT OF RANGE";
        debugMsg("Slot " + slot + " = " + what + " | syncId=" + handler.syncId + " size=" + handler.slots.size());
        if (minecraftClient.interactionManager != null) {
            int syncId = handler.syncId;
            minecraftClient.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, minecraftClient.player);
        }
    }

    /** True when a container (shop) is open, whether or not a screen is actually drawn. */
    private boolean isGuiOpen() {
        return minecraftClient.player != null
                && minecraftClient.player.currentScreenHandler != minecraftClient.player.playerScreenHandler;
    }

    private void closeHiddenShop() {
        if (minecraftClient.player != null && minecraftClient.currentScreen == null && isGuiOpen()) {
            minecraftClient.player.closeHandledScreen();
        }
    }

    private void finish() {
        // A hidden shop has no screen to dismiss, so it must always be closed explicitly.
        boolean hidden = minecraftClient.currentScreen == null;
        if ((Boolean.TRUE.equals(closeAfter.getValue()) || hidden) && isGuiOpen()) {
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
        if (Boolean.TRUE.equals(notify.getValue()) && minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal(msg), false);
        }
    }

    private void debugMsg(String msg) {
        sendChat("§7[AutoBuyTotem] §f" + msg);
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
