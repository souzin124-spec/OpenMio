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
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.screen.slot.SlotActionType;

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
 *  3. on a totem pop while a container is open: fixes the offhand on the client and closes the
 *     container so the next totem can be equipped;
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
            if (!p.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)
                    && p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                p.getOffHandStack().decrement(1);
            }
            closeContainer();
        });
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
