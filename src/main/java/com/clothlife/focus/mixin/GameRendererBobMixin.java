package com.clothlife.focus.mixin;

import com.clothlife.focus.FocusMod;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppresses view bobbing while floating with the spellcasting focus. */
@Mixin(GameRenderer.class)
public abstract class GameRendererBobMixin {
    @Inject(require = 0, method = "bobView", at = @At("HEAD"), cancellable = true)
    private void focus$skipBobView(PoseStack poseStack, float partialTick, CallbackInfo ci) {
        if (Minecraft.getInstance().getCameraEntity() instanceof Player player
                && FocusMod.isFloatingFocus(player)) {
            ci.cancel();
        }
    }
}
