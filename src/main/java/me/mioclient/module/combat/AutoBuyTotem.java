package me.mioclient.module.combat;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.mioclient.BooleanSetting;
import me.mioclient.ContainerSync;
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
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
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

    public Setting<Boolean> predict;

    private static final long MENU_TIMEOUT_MS = 2500L;
    private static final int MAX_OPEN_ATTEMPTS = 4;
    private static final int MAX_STALL_RETRIES = 2;
    private static final long RUN_TIMEOUT_MS = 60_000L;

    private final Stopwatch timer = new Stopwatch();
    private int buyCount = 0;
    private int lastTotemCount = 0;
    private long lastProgressTime = 0L;
    private long runStart = 0L;
    private int openAttempts = 0;
    private int stallRetries = 0;
    private Object startPlayer = null;
    private long waitSig = 0L;
    private long lostSince = 0L;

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
        categorySlot   = add(new NumberSetting<>("CategorySlot", -1, -1, 53)); // -1 = bo qua buoc chon muc
        totemSlot      = add(new NumberSetting<>("TotemSlot", 13, -1, 53));
        buySlot        = add(new NumberSetting<>("BuySlot", 24, 0, 53));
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

        predict        = add(new BooleanSetting("Predict", false));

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
        ContainerSync.shopPause = false;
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
        ContainerSync.shopPause = false; // Offhand works again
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

        // Popped a totem during the run: you are in danger, stop and let Offhand protect you.
        if (stage != Stage.IDLE && stage != Stage.DONE && ContainerSync.lastSelfPopMs > runStart) {
            fail("Vua bi no totem -> dung mua de tu bao ve");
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

        // Stages that need an open shop: tolerate the short gap while the server swaps menus.
        boolean needsGui = stage == Stage.CLICK_CATEGORY || stage == Stage.WAIT_CATEGORY
                || stage == Stage.CLICK_TOTEM || stage == Stage.WAIT_TOTEM || stage == Stage.BUYING;
        if (needsGui) {
            if (!isGuiOpen()) {
                long t = System.currentTimeMillis();
                if (lostSince == 0L) {
                    lostSince = t;
                } else if (t - lostSince > 700L) {
                    lostSince = 0L;
                    reopenShop("Shop bi dong");
                }
                return;
            }
            lostSince = 0L;
        }

        switch (stage) {
            case IDLE -> {
                // Offhand is only paused (never switched off), so it can never stay disabled.
                ContainerSync.shopPause = Boolean.TRUE.equals(disableOffhand.getValue());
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
                    // Wait until the server has actually filled the menu with items.
                    if (containerLoaded() && timer.is419(openDelay.getValue().longValue())) {
                        stage = Stage.CLICK_CATEGORY;
                        timer.reset();
                    } else if (timer.is419(4000L)) {
                        reopenShop("Shop mo nhung khong co noi dung");
                    }
                } else if (timer.is419(3000L)) {
                    reopenShop("Shop khong mo (kiem tra OpenCommand)");
                }
            }
            case CLICK_CATEGORY -> {
                waitSig = signature();
                clickSlot(categorySlot.getValue().intValue());
                stage = Stage.WAIT_CATEGORY;
                timer.reset();
            }
            case WAIT_CATEGORY -> {
                // Wait for the NEXT menu to really show up (or the same menu to change), not a fixed time.
                boolean skipped = categorySlot.getValue().intValue() < 0;
                boolean changed = skipped || (signature() != waitSig && containerLoaded());
                if (changed && timer.is419(stepDelay.getValue().longValue())) {
                    stage = Stage.CLICK_TOTEM;
                    timer.reset();
                } else if (timer.is419(MENU_TIMEOUT_MS)) {
                    debugMsg("Menu khong doi sau khi click muc -> thu tiep");
                    stage = Stage.CLICK_TOTEM;
                    timer.reset();
                }
            }
            case CLICK_TOTEM -> {
                waitSig = signature();
                clickSlot(totemSlot.getValue().intValue());
                stage = Stage.WAIT_TOTEM;
                timer.reset();
            }
            case WAIT_TOTEM -> {
                boolean skipped = totemSlot.getValue().intValue() < 0;
                boolean changed = skipped || (signature() != waitSig && containerLoaded());
                boolean ready = (changed && timer.is419(stepDelay.getValue().longValue()))
                        || timer.is419(MENU_TIMEOUT_MS);
                if (ready) {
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
                    sendClick(invIndexToScreenSlot(i), 1, SlotActionType.THROW);
                    return true;
                }
            }
        }
        return false;
    }

    private void clickSlot(int slot) {
        if (slot < 0) return;
        if (!isGuiOpen()) return;
        var handler = minecraftClient.player.currentScreenHandler;
        String what = slot < handler.slots.size()
                ? handler.slots.get(slot).getStack().getName().getString()
                : "OUT OF RANGE";
        debugMsg("Click slot " + slot + " = " + what);
        sendClick(slot, 0, SlotActionType.PICKUP);
    }

    /**
     * Sends the click WITHOUT predicting the result on the client. The inventory then only ever
     * changes when the server says so, so no "ghost" items can appear that vanish on the next resync.
     */
    private void sendClick(int slot, int button, SlotActionType action) {
        var player = minecraftClient.player;
        if (player == null || player.networkHandler == null) return;
        var handler = player.currentScreenHandler;
        if (Boolean.TRUE.equals(predict.getValue()) && minecraftClient.interactionManager != null) {
            minecraftClient.interactionManager.clickSlot(handler.syncId, slot, button, action, player);
            return;
        }
        player.networkHandler.sendPacket(new ClickSlotC2SPacket(
                handler.syncId, handler.getRevision(), slot, button, action,
                ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
    }

    /** True once the open container has at least one item in its own (non-player) slots. */
    private boolean containerLoaded() {
        var player = minecraftClient.player;
        if (player == null) return false;
        var handler = player.currentScreenHandler;
        int n = handler.slots.size() - 36;
        for (int i = 0; i < n; i++) {
            if (!handler.slots.get(i).getStack().isEmpty()) return true;
        }
        return false;
    }

    /** Cheap fingerprint of the open menu (window id + container contents). */
    private long signature() {
        var player = minecraftClient.player;
        if (player == null) return 0L;
        var handler = player.currentScreenHandler;
        int n = Math.max(0, handler.slots.size() - 36);
        long h = handler.syncId * 31L + n;
        for (int i = 0; i < n; i++) {
            ItemStack st = handler.slots.get(i).getStack();
            h = h * 31L + (st.isEmpty() ? 0 : st.getItem().hashCode() * 7L + st.getCount());
        }
        return h;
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

    /** Message that is always shown (why the module stopped). */
    private void info(String msg) {
        if (minecraftClient.player != null) {
            minecraftClient.player.sendMessage(Text.literal("§b[AutoBuyTotem] §f" + msg), false);
        }
    }
        }
