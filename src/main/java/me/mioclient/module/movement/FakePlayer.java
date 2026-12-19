package me.mioclient.module.combat;

import me.mioclient.BooleanSetting;
import me.mioclient.Feature_14;
import me.mioclient.NumberSetting;
import me.mioclient.PhaseESPHelper;
import me.mioclient.StringSetting;
import me.mioclient.api.Category;
import me.mioclient.api.Setting;
import me.mioclient.event.Listen;
import me.mioclient.event.TickEvent;
import me.mioclient.module.Module;
import net.minecraft.entity.MovementType;
import net.minecraft.util.math.Vec3d;

/**
 * Client-side test dummy for AutoCrystal, AnchorAura, Aura, AimAssist and friends.
 * It reuses the client's built-in fake player (crystal explosion damage, melee hits, totem pops)
 * and adds: infinite health, running around you, and a knockback switch.
 */
public class FakePlayer extends Module {

    public Setting<String> name;
    public Setting<Boolean> infiniteHealth;
    public Setting<Boolean> knockback;
    public Setting<Boolean> run;
    public Setting<Boolean> reverse;
    public Setting<Float> speed;
    public Setting<Float> radius;

    private final Feature_14 fake = new Feature_14();
    private double angle = 0.0;

    public FakePlayer() {
        super("FakePlayer", "Test dummy for crystal / anchor / aura / aim modules (only you can see it)", Category.COMBAT);

        name           = add(new StringSetting("Name", "Herobrine"));
        infiniteHealth = add(new BooleanSetting("InfiniteHealth", true));
        knockback      = add(new BooleanSetting("Knockback", true));
        run            = add(new BooleanSetting("Run", false));
        reverse        = add(new BooleanSetting("Reverse", false));
        speed          = add(new NumberSetting<>("RunSpeed", 0.28f, 0.05f, 1.0f));
        radius         = add(new NumberSetting<>("RunRadius", 4.0f, 2.0f, 12.0f));

        PhaseESPHelper.do1351(this);
    }

    @Override
    public void onDisable() {
        if (fake.otherClientPlayerEntity == null) {
            return;
        }
        if (minecraftClient.world != null) {
            fake.do1580(name.getValue());   // second call removes it
        } else {
            fake.otherClientPlayerEntity = null;
        }
    }

    @Listen
    public void onTick(TickEvent event) {
        if (is1469()) {
            return;
        }
        var fp = fake.otherClientPlayerEntity;
        if (fp == null) {
            spawn();
            fp = fake.otherClientPlayerEntity;
            if (fp == null) {
                return;
            }
        }

        if (Boolean.TRUE.equals(infiniteHealth.getValue())) {
            fp.setHealth(fp.getMaxHealth());
        }

        if (Boolean.TRUE.equals(run.getValue())) {
            runStep(fp);
        } else if (Boolean.TRUE.equals(knockback.getValue())) {
            knockbackStep(fp);
        } else {
            fp.setVelocity(Vec3d.ZERO);
        }
    }

    private void spawn() {
        fake.do1580(name.getValue());       // no fake yet -> this spawns one
        var fp = fake.otherClientPlayerEntity;
        if (fp == null) {
            return;
        }
        var p = minecraftClient.player;
        double yawRad = Math.toRadians(p.getYaw());
        double x = p.getX() - Math.sin(yawRad) * 3.0;
        double z = p.getZ() + Math.cos(yawRad) * 3.0;
        fp.refreshPositionAndAngles(x, p.getY(), z, p.getYaw() + 180f, 0f);
        angle = Math.atan2(z - p.getZ(), x - p.getX());
    }

    /** Runs in a circle around you. */
    private void runStep(Feature_14.OtherClientPlayerEntity fp) {
        var p = minecraftClient.player;
        double r = radius.getValue();
        double dir = Boolean.TRUE.equals(reverse.getValue()) ? -1.0 : 1.0;
        angle += dir * speed.getValue() / Math.max(1.5, r);

        double tx = p.getX() + Math.cos(angle) * r;
        double tz = p.getZ() + Math.sin(angle) * r;
        double dx = tx - fp.getX();
        double dz = tz - fp.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;

        fp.setVelocity(dx, 0.0, dz);
        fp.updateTrackedPositionAndAngles(tx, p.getY(), tz, yaw, 0f, 2);
        fp.setYaw(yaw);
        fp.setHeadYaw(yaw);
        fp.setSprinting(true);
        fp.setOnGround(true);
    }

    /** Lets knockback from hits and explosions actually move the dummy, with friction and gravity. */
    private void knockbackStep(Feature_14.OtherClientPlayerEntity fp) {
        Vec3d v = fp.getVelocity();
        boolean sliding = v.x * v.x + v.z * v.z > 1.0E-4;
        boolean falling = !fp.isOnGround() || Math.abs(v.y) > 1.0E-3;
        if (!sliding && !falling) {
            return;
        }
        fp.move(MovementType.SELF, v);
        double vy = (v.y - 0.08) * 0.98;
        fp.setVelocity(v.x * 0.6, fp.isOnGround() && vy < 0 ? 0.0 : vy, v.z * 0.6);
    }
}
