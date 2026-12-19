package me.mioclient;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.mioclient.event.ChannelRead0Event;
import me.mioclient.event.Listen;
import me.mioclient.event.TickEvent;
import me.mioclient.module.combat.AutoBuyTotem;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/**
 * Fixes "ghost totems".
 *
 * While a container (e.g. /shop) is open, the client throws away offhand/armor updates that
 * belong to the player inventory, and the server believes the client is already in sync when
 * the container closes. A totem that popped (or any swap) during that time stays visible in the
 * offhand on the client although the server no longer has it, so Offhand never replaces it and
 * the player dies "holding" a totem.
 *
 * This class (always active, independent of the Offhand module):
 *  1. forces a full inventory resync whenever a container closes;
 *  2. closes a container that stays open without any screen (stale handler);
 *  3. on a totem pop while a container is open (e.g. /shop): the container stays OPEN. The next
 *     totem is moved to the offhand with the hand-swap packet, which works with a container open
 *     (the totem has to be in the hotbar for this);
 *  4. exposes {@link #shopPause} (Offhand pauses while AutoBuyTotem runs) and
 *     {@link #lastSelfPopMs} (AutoBuyTotem stops when you pop).
 */
public final class ContainerSync implements SearchHelper_4 {

    /** Set by AutoBuyTotem while it runs: Offhand must not click around. */
    public static volatile boolean shopPause = false;
    /** Time of the last totem pop of the local player. */
    public static volatile long lastSelfPopMs = 0L;

    private boolean wasForeign = false;
    private long staleSince = 0L;
    private long lastResync = 0L;
    private AutoBuyTotem autoBuy;

    public ContainerSync() {
        baritoneHelper.do1796(this);
    }

    @Listen
    public void onTick(TickEvent event) {
        if (is1469()) {
            wasForeign = false;
            staleSince = 0L;
            return;
        }
        var player = minecraftClient.player;
        boolean foreign = player.currentScreenHandler != player.playerScreenHandler;
        long now = System.currentTimeMillis();

        // A container that is "open" but has no screen and is not AutoBuyTotem's hidden shop.
        if (foreign && !(minecraftClient.currentScreen instanceof HandledScreen<?>) && !hiddenByShop()) {
            if (staleSince == 0L) {
                staleSince = now;
            } else if (now - staleSince > 1000L) {
                closeContainer();
                foreign = false;
                staleSince = 0L;
            }
        } else {
            staleSince = 0L;
        }

        // The container just closed: make the server send the whole inventory again.
        if (wasForeign && !foreign) {
            requestResync();
        }
        wasForeign = foreign;
    }

    @Listen
    public void onPacket(ChannelRead0Event event) {
        if (!(event.getPacket904() instanceof EntityStatusS2CPacket packet) || packet.getStatus() != 35) {
            return;
        }
        var world = minecraftClient.world;
        var player = minecraftClient.player;
        if (world == null || player == null || packet.getEntity(world) != player) {
            return;
        }
        lastSelfPopMs = System.currentTimeMillis();
        minecraftClient.execute(() -> {
            var p = minecraftClient.player;
            if (p == null || p.currentScreenHandler == p.playerScreenHandler) {
                return; // no container: the Offhand module handles the pop as usual
            }
            // The popped totem is gone on the server; make the client see that too.
            if (!p.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)
                    && p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                p.getOffHandStack().decrement(1);
            }
            swapTotemFromHotbar();
        });
    }

    /**
     * Puts the next hotbar totem into the offhand without touching the open container:
     * select its slot, swap hands, select the old slot again.
     */
    public static boolean swapTotemFromHotbar() {
        var p = minecraftClient.player;
        if (p == null || p.networkHandler == null) {
            return false;
        }
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            return false;
        }
        int previous = inv.selectedSlot;
        var handler = p.networkHandler;
        if (slot != previous) {
            handler.sendPacket(new UpdateSelectedSlotC2SPacket(slot));
        }
        handler.sendPacket(new PlayerActionC2SPacket(
                PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ORIGIN, Direction.DOWN));
        if (slot != previous) {
            handler.sendPacket(new UpdateSelectedSlotC2SPacket(previous));
        }
        return true;
    }

    private boolean hiddenByShop() {
        try {
            if (autoBuy == null) {
                autoBuy = (AutoBuyTotem) BaritoneHelper_3.baritoneHelper_4.getModule117(AutoBuyTotem.class);
            }
            return autoBuy != null && autoBuy.shouldHideShop();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Closes whatever container is open (screen or not) and resets the client handler. */
    public static void closeContainer() {
        var p = minecraftClient.player;
        if (p == null || p.currentScreenHandler == p.playerScreenHandler) {
            return;
        }
        if (minecraftClient.currentScreen instanceof HandledScreen<?>) {
            p.closeHandledScreen();
            return;
        }
        if (p.networkHandler != null) {
            p.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(p.currentScreenHandler.syncId));
        }
        p.currentScreenHandler = p.playerScreenHandler;
    }

    /**
     * A harmless click (empty drag start outside the window) with a wrong state id:
     * the server answers with the full inventory.
     */
    private void requestResync() {
        long now = System.currentTimeMillis();
        if (now - lastResync < 300L) {
            return;
        }
        lastResync = now;
        var p = minecraftClient.player;
        if (p == null || p.networkHandler == null) {
            return;
        }
        var h = p.playerScreenHandler;
        int wrongRevision = (h.getRevision() + 7) & 32767;
        p.networkHandler.sendPacket(new ClickSlotC2SPacket(
                h.syncId, wrongRevision, -999, 0, SlotActionType.QUICK_CRAFT,
                ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
    }
          }
