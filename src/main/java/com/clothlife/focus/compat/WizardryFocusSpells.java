package com.clothlife.focus.compat;

import com.binaris.wizardry.api.content.data.SpellManagerData;
import com.binaris.wizardry.api.content.item.IManaItem;
import com.binaris.wizardry.api.content.spell.Spell;
import com.binaris.wizardry.api.content.spell.SpellAction;
import com.binaris.wizardry.api.content.spell.SpellTypes;
import com.binaris.wizardry.api.content.spell.internal.PlayerCastContext;
import com.binaris.wizardry.api.content.spell.properties.SpellProperties;
import com.binaris.wizardry.api.content.util.CastItemDataHelper;
import com.binaris.wizardry.api.content.util.CastItemUtils;
import com.binaris.wizardry.core.platform.Services;
import com.binaris.wizardry.core.registry.EBRegistries;
import com.binaris.wizardry.setup.registries.Elements;
import com.binaris.wizardry.setup.registries.SpellTiers;
import com.binaris.wizardry.setup.registries.Spells;
import com.clothlife.focus.FocusMod;
import com.clothlife.focus.FocusSpells;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Soft-loaded Electroblob's Wizardry Redux spell integration.
 * Registers {@code focus:holy_light} (release-to-cast, grounded, 12 dmg) and
 * {@code focus:glass_shard} (continuous hold-to-channel, unobstructed halo spawn, live crosshair tracking,
 * ultra-low cost) into {@link EBRegistries#SPELL}.
 */
public final class WizardryFocusSpells {

    public static final String TAG_DEFAULT_SPELLS_APPLIED = "FocusDefaultSpellsApplied";
    public static final String TAG_DEFAULT_DISCOVERED = "FocusDefaultDiscovered";

    private static final DeferredRegister<Spell> SPELLS =
            DeferredRegister.create(EBRegistries.SPELL, FocusMod.ID);

    public static final RegistryObject<Spell> HOLY_LIGHT =
            SPELLS.register("holy_light", HolyLightWizardrySpell::new);

    public static final RegistryObject<Spell> GLASS_SHARD =
            SPELLS.register("glass_shard", GlassShardWizardrySpell::new);

    private WizardryFocusSpells() {}

    public static void register(IEventBus modBus) {
        SPELLS.register(modBus);
    }

    public static boolean isHolyLight(@Nullable Spell spell) {
        return spell != null && HOLY_LIGHT.isPresent() && spell == HOLY_LIGHT.get();
    }

    public static boolean isGlassShard(@Nullable Spell spell) {
        return spell != null && GLASS_SHARD.isPresent() && spell == GLASS_SHARD.get();
    }

    /**
     * Returns the effective charge-up duration in ticks if {@code stack}'s active Wizardry spell
     * is {@code focus:holy_light}, or {@code 0} otherwise.
     */
    public static int getActiveHolyLightChargeTicks(Player player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) return 0;
        Spell current = CastItemDataHelper.getCurrentSpell(stack);
        if (!isHolyLight(current)) return 0;
        try {
            var wizardData = Services.OBJECT_DATA.getWizardData(player);
            if (wizardData != null && wizardData.getSpellModifiers() != null) {
                int calc = CastItemUtils.calcCharge(current, wizardData.getSpellModifiers());
                if (calc > 0) return calc;
            }
        } catch (Throwable ignored) {
        }
        return Math.max(FocusSpells.HOLY_LIGHT_CHARGE_TICKS, current.getChargeUp());
    }

    /**
     * Reads the current and maximum mana of a Wizardry {@link IManaItem} stack (returns {@code null} if not applicable).
     */
    @Nullable
    public static int[] readWandMana(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (stack.getItem() instanceof IManaItem manaItem) {
            return new int[]{manaItem.getMana(stack), manaItem.getManaCapacity(stack)};
        }
        return null;
    }

    /**
     * One-time initialization for a freshly created {@code focus:focus} stack: pre-binds
     * {@code focus:glass_shard} (slot 0) and {@code focus:holy_light} (slot 1) with full mana
     * and sets {@link #TAG_DEFAULT_SPELLS_APPLIED} so player edits at an Arcane Workbench are never overwritten.
     */
    public static void applyDefaultSpellsToStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (!GLASS_SHARD.isPresent() || !HOLY_LIGHT.isPresent()) return;
        CompoundTag tag = stack.getOrCreateTag();
        if (tag.getBoolean(TAG_DEFAULT_SPELLS_APPLIED)) return;

        // Only populate if no real spells are already bound on this stack
        boolean hasExistingSpell = false;
        for (Spell s : CastItemDataHelper.getSpells(stack)) {
            if (s != null && s != Spells.NONE) {
                hasExistingSpell = true;
                break;
            }
        }
        if (!hasExistingSpell) {
            CastItemDataHelper.setSpells(stack, List.of(GLASS_SHARD.get(), HOLY_LIGHT.get()));
            CastItemDataHelper.setCurrentSpell(stack, 0);
            stack.setDamageValue(0);
        }
        tag.putBoolean(TAG_DEFAULT_SPELLS_APPLIED, true);
    }

    /**
     * Applies one-time default pre-bound spells to {@code stack} and marks both signature spells
     * discovered for {@code player} so they display with full icons & names immediately.
     */
    public static void ensureDefaultSpells(ItemStack stack, @Nullable Player player) {
        if (stack == null || stack.isEmpty()) return;
        if (!GLASS_SHARD.isPresent() || !HOLY_LIGHT.isPresent()) return;
        applyDefaultSpellsToStack(stack);
        if (player instanceof ServerPlayer sp) {
            CompoundTag tag = stack.getOrCreateTag();
            if (!tag.getBoolean(TAG_DEFAULT_DISCOVERED)) {
                try {
                    SpellManagerData data = Services.OBJECT_DATA.getSpellManagerData(sp);
                    if (data != null) {
                        data.discoverSpell(GLASS_SHARD.get());
                        data.discoverSpell(HOLY_LIGHT.get());
                        data.sync();
                    }
                } catch (Throwable ignored) {
                }
                tag.putBoolean(TAG_DEFAULT_DISCOVERED, true);
            }
        }
    }

    /**
     * Binds {@code focus:glass_shard} (slot 0) and {@code focus:holy_light} (slot 1) onto the held Wizardry wand/focus
     * and marks both spells discovered for the player (used by {@code /focus bind}).
     */
    public static boolean bindFocusSpells(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) return false;
        if (!HOLY_LIGHT.isPresent() || !GLASS_SHARD.isPresent()) return false;
        Spell shard = GLASS_SHARD.get();
        Spell holy = HOLY_LIGHT.get();
        CastItemDataHelper.setSpells(stack, List.of(shard, holy));
        CastItemDataHelper.setCurrentSpell(stack, 0);
        CompoundTag tag = stack.getOrCreateTag();
        tag.putBoolean(TAG_DEFAULT_SPELLS_APPLIED, true);
        tag.putBoolean(TAG_DEFAULT_DISCOVERED, true);
        try {
            SpellManagerData data = Services.OBJECT_DATA.getSpellManagerData(player);
            if (data != null) {
                data.discoverSpell(shard);
                data.discoverSpell(holy);
                data.sync();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static final class HolyLightWizardrySpell extends Spell {
        @Override
        public boolean cast(PlayerCastContext ctx) {
            if (!ctx.world().isClientSide() && ctx.world() instanceof ServerLevel sl
                    && ctx.caster() instanceof ServerPlayer sp) {
                FocusSpells.executeHolyLight(sl, sp, FocusSpells.resolveHolyLightTarget(sp));
            }
            return true;
        }

        @Override
        protected SpellProperties properties() {
            return SpellProperties.builder()
                    .assignBaseProperties(
                            SpellTiers.ADVANCED,
                            Elements.HEALING,
                            SpellTypes.ATTACK,
                            SpellAction.POINT_DOWN,
                            25, // mana cost
                            FocusSpells.HOLY_LIGHT_CHARGE_TICKS,
                            FocusSpells.HOLY_LIGHT_COOLDOWN_TICKS
                    )
                    .build();
        }
    }

    public static final class GlassShardWizardrySpell extends Spell {
        @Override
        public boolean isInstantCast() {
            // Continuous hold-to-channel spell (stops immediately on right-click release!)
            return false;
        }

        @Override
        public boolean cast(PlayerCastContext ctx) {
            // Standard non-Focus WandItem fallback (WizardryFocusItem handles 1 MP/shard live channeling directly)
            if (!ctx.world().isClientSide() && ctx.world() instanceof ServerLevel sl
                    && ctx.caster() instanceof ServerPlayer sp) {
                if (ctx.castingTicks() % FocusSpells.SHARD_CHANNEL_INTERVAL_TICKS == 0) {
                    FocusSpells.spawnArcaeaHaloShard(sl, sp, ctx.hand(), -1);
                }
            }
            return true;
        }

        @Override
        protected SpellProperties properties() {
            return SpellProperties.builder()
                    .assignBaseProperties(
                            SpellTiers.APPRENTICE,
                            Elements.ICE,
                            SpellTypes.PROJECTILE,
                            SpellAction.POINT,
                            2, // ultra-low continuous mana cost per second on standard wands (1 MP/shard on Focus)
                            0, // instant start on press
                            0  // zero cooldown flash on release
                    )
                    .build();
        }
    }
}
