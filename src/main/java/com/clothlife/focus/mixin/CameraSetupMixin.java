package com.clothlife.focus.mixin;

import com.clothlife.focus.FocusFirstPersonCamera;
import com.clothlife.focus.FocusShowcaseCamera;
import net.minecraft.client.Camera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adjusts camera pose for showcase mode or first-person focus height compatibility. */
@Mixin(Camera.class)
public abstract class CameraSetupMixin {
    @Shadow
    public abstract Vec3 getPosition();

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Inject(require = 0, method = "setup", at = @At("TAIL"))
    private void focus$adjustFirstPersonCameraHeight(
            BlockGetter level,
            Entity entity,
            boolean detached,
            boolean thirdPersonReverse,
            float partialTick,
            CallbackInfo ci) {
        if (FocusShowcaseCamera.isActive() && entity instanceof LocalPlayer player) {
            FocusShowcaseCamera.Pose pose = FocusShowcaseCamera.computeCameraPose(player, partialTick);
            this.setRotation(pose.yaw(), pose.pitch());
            this.setPosition(pose.x(), pose.y(), pose.z());
            return;
        }
        if (!detached && entity instanceof LocalPlayer player
                && FocusFirstPersonCamera.isFirstPersonModEnabled()) {
            double dy = FocusFirstPersonCamera.updateAndGetCameraOffsetY(player);
            if (Math.abs(dy) > 1.0E-5) {
                Vec3 pos = this.getPosition();
                this.setPosition(pos.x, pos.y + dy, pos.z);
            }
        }
    }
}
