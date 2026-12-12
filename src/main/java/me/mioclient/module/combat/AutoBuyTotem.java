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
        super("AutoBuyTotem", "Tu dong /shop -> chon muc -> chon totem -> click mua", Category.PLAYER);

        // add(...) = bắt buộc để hiện trên ClickGUI
        targetCount    = add(new NumberSetting<>("Target", 8, 1, 64));
        openCommand    = add(new StringSetting("OpenCommand", "shop"));
        categorySlot   = add(new NumberSetting<>("CategorySlot", 0, 0, 53));
        totemSlot      = add(new NumberSetting<>("TotemSlot", 0, 0, 53));
        buySlot        = add(new NumberSetting<>("BuySlot", 0, 0, 53));
        openDelay      = add(new NumberSetting<>("OpenDelay", 600, 200, 3000));
        stepDelay      = add(new NumberSetting<>("StepDelay", 500, 150, 2000));
        buyDelay       = add(new NumberSetting<>("BuyDelay", 700, 200, 2000));
        maxBuys        = add(new NumberSetting<>("MaxBuys", 30, 1, 64));
        disableOffhand = add(new BooleanSetting("DisableOffhand", true));
        closeAfter     = add(new BooleanSetting("CloseAfter", true));
        dropWhenFull   = add(new BooleanSetting("DropWhenFull", true));
        debug          = add(new BooleanSetting("Debug", true));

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
        if (is1469()) return;

        int current = countTotems();
        if (current >= targetCount.getValue().intValue()) {
            debugMsg("Du totem (" + current + "/" + targetCount.getValue
