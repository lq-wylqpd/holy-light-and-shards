package com.clothlife.focus.mixin;

import com.clothlife.focus.FocusMod;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Zeroes player walk bob fields while floating with the spellcasting focus. */
@Mixin(Player.class)
public abstract class PlayerBobMixin {
    @Inject(require = 0, method = "aiStep", at = @At("TAIL"))
    private void focus$zeroBob(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        if (FocusMod.isFloatingFocus(self)) {
            self.bob = 0.0F;
            self.oBob = 0.0F;
        }
    }
}
