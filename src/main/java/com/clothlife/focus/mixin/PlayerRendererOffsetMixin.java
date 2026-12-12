package com.clothlife.focus.mixin;

import com.clothlife.focus.FocusMod;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cancels vanilla crouch vertical render offset while floating with the focus. */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererOffsetMixin {
    @Inject(require = 0, method = "getRenderOffset(Lnet/minecraft/client/player/AbstractClientPlayer;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("HEAD"), cancellable = true)
    private void focus$cancelCrouchOffset(AbstractClientPlayer player, float partialTicks,
                                          CallbackInfoReturnable<Vec3> cir) {
        if (FocusMod.isFloatingFocus(player) && player.isCrouching()) {
            cir.setReturnValue(Vec3.ZERO);
        }
    }
}
