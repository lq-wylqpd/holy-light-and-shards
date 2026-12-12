package com.clothlife.focus;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Standalone spellcasting Focus item (loaded when Electroblob's Wizardry Redux is absent).
 * <ul>
 *   <li>Holy Light: hold right-click to charge and smoothly aim grounded magic circle; release to cast!</li>
 *   <li>Arcaea Glass Shards: hold right-click to continuously summon unobstructed halo shards that track
 *       the player's live crosshair at ultra-low mana cost; release right-click to stop immediately!</li>
 * </ul>
 */
public class FocusItem extends Item {

    public FocusItem(Properties properties) {
        super(properties);
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 72000;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.NONE;
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        if (!FocusConfig.isFocusItemEnabled()) return false;
        if (FMLEnvironment.dist != Dist.CLIENT) return false;
        return FocusHud.getManaRatio() < 0.999f;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        if (FMLEnvironment.dist != Dist.CLIENT) return 13;
        return Math.round(13.0f * FocusHud.getManaRatio());
    }

    @Override
    public int getBarColor(ItemStack stack) {
        float ratio = FMLEnvironment.dist == Dist.CLIENT ? FocusHud.getManaRatio() : 1.0f;
        int r = Mth.clamp((int) Mth.lerp(ratio, 0x38, 0x7A), 0, 255);
        int g = Mth.clamp((int) Mth.lerp(ratio, 0x8E, 0xD8), 0, 255);
        int b = Mth.clamp((int) Mth.lerp(ratio, 0xE8, 0xFF), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!FocusConfig.isFocusItemEnabled()) {
            return InteractionResultHolder.pass(stack);
        }
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide) {
                FocusSpells.cycleMode(stack, player, 1);
            } else {
                FocusHud.playSwitchAnimation(true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        int mode = FocusSpells.getMode(stack);
        if (mode == FocusSpells.MODE_HOLY_LIGHT && player.getCooldowns().isOnCooldown(this)) {
            return InteractionResultHolder.fail(stack);
        }
        // Both spells use continuous hold: Holy Light = hold-to-aim & release-to-cast; Glass Shard = hold-to-channel & release-to-stop
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        if (!(entity instanceof Player player)) return;
        int elapsed = getUseDuration(stack) - remainingUseDuration;
        int mode = FocusSpells.getMode(stack);

        if (mode == FocusSpells.MODE_HOLY_LIGHT) {
            if (level.isClientSide && elapsed == FocusSpells.HOLY_LIGHT_CHARGE_TICKS) {
                player.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.65f, 1.65f);
            }
            return;
        }

        // Arcaea Glass Shards: hold-to-channel (1 shard every 5 ticks, ultra-low 1 MP cost, stops on release)
        if (mode == FocusSpells.MODE_GLASS_SHARD) {
            if (!level.isClientSide && level instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                if (elapsed % FocusSpells.SHARD_CHANNEL_INTERVAL_TICKS == 0) {
                    if (!FocusSpells.channelGlassShardStandalone(sl, sp, player.getUsedItemHand())) {
                        sp.stopUsingItem();
                    }
                }
            }
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeCharged) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        if (!(entity instanceof Player player)) return;
        if (FocusSpells.getMode(stack) == FocusSpells.MODE_HOLY_LIGHT) {
            int elapsed = getUseDuration(stack) - timeCharged;
            if (elapsed >= FocusSpells.HOLY_LIGHT_CHARGE_TICKS) {
                if (level.isClientSide) {
                    int castHand = player.getUsedItemHand() == InteractionHand.OFF_HAND
                            ? FocusWizardryClient.HAND_OFF : FocusWizardryClient.HAND_MAIN;
                    FocusWizardryClient.triggerLocalPulse(player, FocusWizardryClient.ACTION_POINT_DOWN, castHand);
                } else if (level instanceof ServerLevel sl && entity instanceof ServerPlayer sp) {
                    FocusSpells.releaseHolyLight(sl, sp, elapsed);
                }
            }
        }
        // MODE_GLASS_SHARD stops immediately upon release!
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        if (!FocusConfig.isFocusItemEnabled()) {
            tooltip.add(Component.translatable("tooltip.focus.disabled").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        int mode = FocusSpells.getMode(stack);
        Component spellComp = Component.translatable(
                mode == FocusSpells.MODE_GLASS_SHARD ? "spell.focus.glass_shard" : "spell.focus.holy_light")
                .withStyle(mode == FocusSpells.MODE_GLASS_SHARD ? ChatFormatting.AQUA : ChatFormatting.GOLD);
        tooltip.add(Component.translatable("tooltip.focus.current_spell", spellComp).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.focus.switch_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
