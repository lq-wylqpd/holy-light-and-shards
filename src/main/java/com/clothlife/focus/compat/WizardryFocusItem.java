package com.clothlife.focus.compat;

import com.binaris.wizardry.api.content.spell.Spell;
import com.binaris.wizardry.api.content.spell.internal.PlayerCastContext;
import com.binaris.wizardry.api.content.util.CastItemDataHelper;
import com.binaris.wizardry.api.content.util.CastItemUtils;
import com.binaris.wizardry.content.item.WandItem;
import com.binaris.wizardry.setup.registries.Elements;
import com.binaris.wizardry.setup.registries.SpellTiers;
import com.clothlife.focus.FocusConfig;
import com.clothlife.focus.FocusSpells;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Wizardry-enabled Focus item loaded only when Electroblob's Wizardry Redux is present.
 * <p>
 * Preserves full native Wizardry support (Arcane Workbench binding, crystal mana recharging,
 * upgrades, all Wizardry spells) while upgrading our two Focus spells to their ideal feel:
 * <ul>
 *   <li>{@code focus:holy_light}: <b>Release-to-cast</b> — hold right-click to charge & smoothly aim the
 *       grounded sacred circle indefinitely; release right-click once charged to unleash the pillar!</li>
 *   <li>{@code focus:glass_shard}: <b>Hold-to-channel / Release-to-stop</b> — continuously summons
 *       unobstructed Arcaea halo shards at ultra-low mana cost (1 MP/shard) with zero cooldown-bar flash!</li>
 * </ul>
 */
public class WizardryFocusItem extends WandItem {

    public WizardryFocusItem() {
        super(SpellTiers.MASTER, Elements.MAGIC);
    }

    @Override
    protected ItemStack applyTierUpgrade(@Nullable Player player, ItemStack wand, ItemStack tomeStack) {
        return wand;
    }

    @Override
    public boolean isFoil(@Nonnull ItemStack stack) {
        return false;
    }

    @Override
    public @Nonnull Component getName(@Nonnull ItemStack stack) {
        return Component.translatable(this.getDescriptionId(stack));
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        super.onCraftedBy(stack, level, player);
        if (!level.isClientSide) {
            WizardryFocusSpells.ensureDefaultSpells(stack, player);
        }
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (!level.isClientSide && entity instanceof Player player) {
            CompoundTag tag = stack.getTag();
            if (tag == null
                    || !tag.getBoolean(WizardryFocusSpells.TAG_DEFAULT_SPELLS_APPLIED)
                    || !tag.getBoolean(WizardryFocusSpells.TAG_DEFAULT_DISCOVERED)) {
                WizardryFocusSpells.ensureDefaultSpells(stack, player);
            }
        }
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        if (!FocusConfig.isFocusItemEnabled()) return false;
        return super.isBarVisible(stack);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!FocusConfig.isFocusItemEnabled()) {
            return InteractionResultHolder.pass(player.getItemInHand(hand));
        }
        return super.use(level, player, hand);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        if (!FocusConfig.isFocusItemEnabled()) {
            tooltip.add(Component.translatable("tooltip.focus.disabled").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        super.appendHoverText(stack, level, tooltip, flag);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        // Fix upstream WandItem bug where raw damageValue was passed unnormalized; use smooth 0..1 fullness!
        float fullness = Mth.clamp(this.getFullness(stack), 0.0f, 1.0f);
        int r = Mth.clamp((int) Mth.lerp(fullness, 0x38, 0x7A), 0, 255);
        int g = Mth.clamp((int) Mth.lerp(fullness, 0x8E, 0xD8), 0, 255);
        int b = Mth.clamp((int) Mth.lerp(fullness, 0xE8, 0xFF), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        if (!(entity instanceof Player player)) {
            super.onUseTick(level, entity, stack, remainingUseDuration);
            return;
        }
        Spell current = CastItemDataHelper.getCurrentSpell(stack);

        // 1. Holy Light: Release-to-cast (intercept WandItem's auto-fire at chargeUp!)
        if (WizardryFocusSpells.isHolyLight(current)) {
            int elapsed = stack.getUseDuration() - remainingUseDuration;
            int required = WizardryFocusSpells.getActiveHolyLightChargeTicks(player, stack);
            if (level.isClientSide && elapsed == required) {
                // Crisp harmonic ready-chime when Holy Light reaches full charge and is ready to release
                player.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.65f, 1.65f);
            }
            return;
        }

        // 2. Arcaea Glass Shards: Hold-to-channel, 1 mana/shard, stops immediately on release, zero cooldown spam!
        if (WizardryFocusSpells.isGlassShard(current)) {
            int elapsed = stack.getUseDuration() - remainingUseDuration;
            if (!level.isClientSide && level instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                if (elapsed % FocusSpells.SHARD_CHANNEL_INTERVAL_TICKS == 0) {
                    if (!sp.isCreative() && this.getMana(stack) < 1) {
                        sp.stopUsingItem();
                        return;
                    }
                    this.consumeMana(stack, 1, sp);
                    InteractionHand hand = player.getUsedItemHand();
                    FocusSpells.spawnArcaeaHaloShard(sl, sp, hand, -1);
                }
            }
            return;
        }

        super.onUseTick(level, entity, stack, remainingUseDuration);
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeCharged) {
        if (!FocusConfig.isFocusItemEnabled()) return;
        if (!(entity instanceof Player player)) {
            super.releaseUsing(stack, level, entity, timeCharged);
            return;
        }
        Spell current = CastItemDataHelper.getCurrentSpell(stack);

        // 1. Holy Light: Unleash on release if charged past minimum charge time!
        if (WizardryFocusSpells.isHolyLight(current)) {
            int elapsed = stack.getUseDuration() - timeCharged;
            int required = WizardryFocusSpells.getActiveHolyLightChargeTicks(player, stack);
            if (elapsed >= required) {
                InteractionHand hand = player.getUsedItemHand();
                PlayerCastContext ctx = this.createContext(level, player, hand, 0, stack, current);
                if (this.canCast(stack, current, ctx)) {
                    if (!level.isClientSide) {
                        int manaCost = CastItemUtils.calcCastCost(current, ctx.modifiers());
                        this.consumeMana(stack, manaCost, player);
                        if (!player.isCreative()) {
                            int cd = CastItemUtils.calcCastCooldown(current, ctx.modifiers());
                            CastItemDataHelper.setCurrentCooldown(stack, cd, level.getGameTime());
                        }
                    }
                    this.cast(stack, current, ctx);
                }
            }
            return;
        }

        // 2. Arcaea Glass Shards: Stop immediately on release with ZERO extra mana drain or cooldown bar flash!
        if (WizardryFocusSpells.isGlassShard(current)) {
            return;
        }

        super.releaseUsing(stack, level, entity, timeCharged);
    }
}
