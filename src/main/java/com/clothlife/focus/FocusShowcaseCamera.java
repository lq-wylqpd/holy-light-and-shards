package com.clothlife.focus;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Optional showcase camera mode (default OFF, toggled via {@code /focus cam iso|close|far|off})
 * locked to the exact midpoint of front, right-side, and top views.
 */
public final class FocusShowcaseCamera {

    public record Pose(double x, double y, double z, float yaw, float pitch) {}

    private static volatile boolean active = false;
    private static volatile float camDistance = 3.8f;
    private static volatile float anchorYaw = 0.0f;
    private static CameraType previousCameraType = null;

    private FocusShowcaseCamera() {}

    public static boolean isActive() {
        return active;
    }

    public static void setMode(boolean enable, float distance) {
        Minecraft mc = Minecraft.getInstance();
        if (enable) {
            if (!active) {
                previousCameraType = mc.options.getCameraType();
            }
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (mc.player != null) {
                anchorYaw = mc.player.getYRot();
            }
            camDistance = distance > 0.1f ? distance : 3.8f;
            active = true;
        } else {
            active = false;
            if (previousCameraType != null) {
                mc.options.setCameraType(previousCameraType);
                previousCameraType = null;
            }
        }
    }

    public static Pose computeCameraPose(LocalPlayer player, float partialTick) {
        double px = Mth.lerp(partialTick, player.xo, player.getX());
        double py = Mth.lerp(partialTick, player.yo, player.getY());
        double pz = Mth.lerp(partialTick, player.zo, player.getZ());
        Vec3 target = new Vec3(px, py + 1.15, pz);

        double rad = Math.toRadians(anchorYaw);
        Vec3 front = new Vec3(-Math.sin(rad), 0.0, Math.cos(rad));
        Vec3 charRight = new Vec3(-Math.cos(rad), 0.0, -Math.sin(rad));
        Vec3 dir = front.add(charRight).add(0.0, 1.0, 0.0).normalize();

        Vec3 camPos = target.add(dir.scale(camDistance));
        Vec3 look = target.subtract(camPos).normalize();
        float camYaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        float camPitch = (float) Math.toDegrees(Math.asin(Mth.clamp(-look.y, -1.0, 1.0)));
        return new Pose(camPos.x, camPos.y, camPos.z, camYaw, camPitch);
    }
}
