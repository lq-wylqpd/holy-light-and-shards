package com.clothlife.focus.mixin;

import com.clothlife.focus.FocusMod;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mutes footstep sounds while floating with the spellcasting focus. */
@Mixin(Entity.class)
public abstract class EntityStepSoundMixin {
    @Inject(require = 0, method = "playStepSound", at = @At("HEAD"), cancellable = true)
    private void focus$muteStepSound(BlockPos pos, BlockState state, CallbackInfo ci) {
        if ((Object) this instanceof Player player && FocusMod.isFloatingFocus(player)) {
            ci.cancel();
        }
    }
}
