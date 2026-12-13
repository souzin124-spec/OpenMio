package me.mioclient.mixin;

import me.mioclient.BaritoneHelper_3;
import me.mioclient.SearchHelper_4;
import me.mioclient.event.ChunkDeltaUpdateEvent;
import me.mioclient.event.ExplosionVelocityEvent;
import me.mioclient.event.UpdateSelectedSlotEvent;
import me.mioclient.mixin.ducks.DuckExplosionS2CPacket;
import me.mioclient.module.combat.AutoBuyTotem;
import me.mioclient.module.movement.Velocity;
import me.mioclient.module.render.NoRender;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDeltaUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.screen.ScreenHandlerType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public class MixinClientPlayNetworkHandler {

    private static NoRender norender = (NoRender) BaritoneHelper_3.baritoneHelper_4.getModule117(NoRender.class);
    private static Velocity velocity = (Velocity) BaritoneHelper_3.baritoneHelper_4.getModule117(Velocity.class);

    @Unique
    private static AutoBuyTotem mio$getAutoBuyTotem() {
        try {
            return BaritoneHelper_3.baritoneHelper_4.getModule117(AutoBuyTotem.class);
        } catch (Throwable t) {
            return null;
        }
    }

    @Inject(
            method = "onExplosion",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/util/thread/ThreadExecutor;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void onExplosionVelocity(ExplosionS2CPacket explosionS2CPacket, CallbackInfo callbackInfo) {
        ExplosionVelocityEvent explosionVelocityEvent = new ExplosionVelocityEvent(explosionS2CPacket);
        SearchHelper_4.baritoneHelper.getObject1794(explosionVelocityEvent);
        if (explosionVelocityEvent.is2403()) {
            callbackInfo.cancel();
            return;
        }
        DuckExplosionS2CPacket duck = (DuckExplosionS2CPacket) explosionS2CPacket;
        duck.setX(explosionVelocityEvent.get767());
        duck.setY(explosionVelocityEvent.get769());
        duck.setZ(explosionVelocityEvent.get771());
    }

    /**
     * HideShop: nhận OpenScreen từ server, gắn ScreenHandler để clickSlot vẫn chạy,
     * nhưng không mở GUI (currentScreen = null).
     */
    @Inject(
            method = {"onOpenScreen", "method_17587"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/util/thread/ThreadExecutor;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true,
            require = 0
    )
    private void onOpenScreenHideShop(OpenScreenS2CPacket packet, CallbackInfo ci) {
        AutoBuyTotem mod = mio$getAutoBuyTotem();
        if (mod == null || !mod.shouldHideShop()) {
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) {
            return;
        }

        ScreenHandlerType<?> type = packet.getScreenHandlerType();
        if (type == null) {
            return;
        }

        client.player.currentScreenHandler = type.create(packet.getSyncId(), client.player.getInventory());
        ci.cancel();
    }

    @Inject(
            method = "onEntityVelocityUpdate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/util/thread/ThreadExecutor;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void onEntityVelocityUpdate(EntityVelocityUpdateS2CPacket packet, CallbackInfo ci) {
        if (velocity != null && velocity.is1893()
                && MinecraftClient.getInstance().player != null
                && packet.getEntityId() == MinecraftClient.getInstance().player.getId()) {
            ci.cancel();
        }
    }

    @Inject(method = "onEntitySpawn", at = @At("HEAD"), cancellable = true)
    private void onEntitySpawn(EntitySpawnS2CPacket packet, CallbackInfo ci) {
        if (norender != null && norender.isToggled() && packet != null && packet.getEntityType() != null
                && norender.is1993(packet.getEntityType())
                && norender.removal.getValue() == NoRender.NoRenderMode.FULL) {
            ci.cancel();
        }
    }

    @Inject(
            method = "onUpdateSelectedSlot",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/util/thread/ThreadExecutor;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void onUpdateSelectedSlot(UpdateSelectedSlotS2CPacket packet, CallbackInfo ci) {
        UpdateSelectedSlotEvent event = new UpdateSelectedSlotEvent(packet.getSlot());
        SearchHelper_4.baritoneHelper.getObject1794(event);
        if (event.is2403()) {
            ci.cancel();
        }
    }

    @Inject(method = "onBlockUpdate", at = @At("TAIL"))
    private void onBlockUpdateHook(BlockUpdateS2CPacket packet, CallbackInfo ci) {
        SearchHelper_4.baritoneHelper.getObject1794(new ChunkDeltaUpdateEvent());
    }

    @Inject(method = "onChunkDeltaUpdate", at = @At("TAIL"))
    private void onChunkDeltaUpdateHook(ChunkDeltaUpdateS2CPacket packet, CallbackInfo ci) {
        SearchHelper_4.baritoneHelper.getObject1794(new ChunkDeltaUpdateEvent());
    }
    }
