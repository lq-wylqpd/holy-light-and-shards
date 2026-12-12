package com.clothlife.focus;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.ChatFormatting;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Unified Wizardry-aligned Spell & Mana HUD:
 * <ul>
 *   <li><b>Standalone mode</b>: renders Wizardry Redux's exact bottom-left {@code 128 x 50} Spell HUD
 *       (icon frame, 3-tier spell name cascade with 4-tick slide animation, bottom {@code 79 x 3}
 *       spell cooldown bar, crosshair charge meter) PLUS a clearly distinguished docked
 *       <b>Sapphire-Blue Mana Bar + numeric MP readout</b> in the upper-right pocket of the HUD frame.</li>
 *   <li><b>Electroblob's Wizardry Redux mode</b>: defers frame, icon, spell cascade, and bottom cooldown bar
 *       to Wizardry's native {@code SpellGUIDisplay} (zero overlap!) and docks ONLY the sleek
 *       <b>Sapphire-Blue Mana Bar + live MP readout</b> (reading actual {@code IManaItem} mana/capacity)
 *       neatly inside the open upper-right pocket {@code (x=40, y=screenHeight-47..screenHeight-36)},
 *       so players clearly distinguish their actual mana pool from Wizardry's bottom cooldown bar!</li>
 * </ul>
 */
public final class FocusHud {

    private static final ResourceLocation HUD_TEXTURE =
            new ResourceLocation(FocusMod.ID, "textures/gui/spell_hud.png");
    private static final ResourceLocation CHARGE_METER_TEXTURE =
            new ResourceLocation(FocusMod.ID, "textures/gui/spell_charge_meter.png");
    private static final ResourceLocation ICON_HOLY_LIGHT =
            new ResourceLocation(FocusMod.ID, "textures/spells/holy_light.png");
    private static final ResourceLocation ICON_GLASS_SHARD =
            new ResourceLocation(FocusMod.ID, "textures/spells/glass_shard.png");

    // Exact SpellGUIDisplay layout constants from Electroblob's Wizardry Redux
    private static final int SPELL_UI_WIDTH = 128;
    private static final int SPELL_UI_HEIGHT = 50;
    private static final int SPELL_ICON_SIZE = 32;
    private static final int ICON_INSET = 2;
    private static final int TEXT_INSET_X = 42;
    private static final int TEXT_INSET_Y = 18;
    private static final int TEXT_MAX_WIDTH = 86;
    private static final int BAR_X = 42;
    private static final int BAR_Y_OFFSET = 2;
    private static final int BAR_LENGTH = 79;
    private static final int BAR_HEIGHT = 3;
    private static final int SPELL_SWITCH_TIME = 4;

    private static float mana = FocusMana.MAX;
    private static float max = FocusMana.MAX;
    private static float displayedMana = FocusMana.MAX;
    private static float displayedWizardryManaRatio = 1.0f;
    private static int switchTimer = 0;

    // Explicit debug preview state (OFF by default; only active via /focus hud preview on)
    private static boolean previewEnabled = false;
    private static int previewSpellMode = FocusSpells.MODE_HOLY_LIGHT;

    private FocusHud() {}

    public static void update(float current, float maximum) {
        mana = current;
        max = maximum;
    }

    public static float getManaRatio() {
        return max <= 0.0f ? 1.0f : Mth.clamp(mana / max, 0.0f, 1.0f);
    }

    public static boolean isPreviewActive() {
        return previewEnabled;
    }

    public static void handlePreviewPacket(boolean enable, int action) {
        previewEnabled = enable;
        if (!enable) return;
        if (action == 1) {
            previewSpellMode = FocusSpells.stepMode(previewSpellMode, 1);
            playSwitchAnimation(true);
        } else if (action == -1) {
            previewSpellMode = FocusSpells.stepMode(previewSpellMode, -1);
            playSwitchAnimation(false);
        }
        mana = 75.0f;
        max = FocusMana.MAX;
        displayedMana = 75.0f;
    }

    public static void playSwitchAnimation(boolean next) {
        switchTimer = next ? SPELL_SWITCH_TIME : -SPELL_SWITCH_TIME;
    }

    public static void tick() {
        if (switchTimer > 0) {
            switchTimer--;
        } else if (switchTimer < 0) {
            switchTimer++;
        }
        displayedMana += (mana - displayedMana) * 0.28f;
    }

    public static void renderSpellHud(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        if (!FocusConfig.isFocusItemEnabled() && !previewEnabled) return;
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.options.hideGui || player.isSpectator()) return;

        // 1. Wizardry mode: dock ONLY our sleek Sapphire Mana Bar inside the open upper-right pocket
        //    of Wizardry's bottom-left SpellGUIDisplay (zero collision with Wizardry's cooldown bar or text!)
        if (FocusMod.isWizardryLoaded()) {
            ItemStack wand = findHeldWizardryManaItem(player);
            if (!wand.isEmpty()) {
                if (!player.isCreative()) {
                    int[] mp = FocusClient.queryWizardryWandMana(wand);
                    if (mp != null && mp.length == 2 && mp[1] > 0) {
                        float targetRatio = Mth.clamp(mp[0] / (float) mp[1], 0.0f, 1.0f);
                        displayedWizardryManaRatio += (targetRatio - displayedWizardryManaRatio) * 0.30f;
                        drawDockedManaBar(graphics, mc.font, 0, screenHeight,
                                displayedWizardryManaRatio, mp[0], mp[1]);
                    }
                }
                return;
            }
            if (!previewEnabled) return;
        }

        // 2. Standalone mode (or explicit /focus hud preview on when not holding a Wizardry wand)
        boolean standaloneActive = !FocusMod.isWizardryLoaded();
        int currentMode;
        boolean creativeStyle;
        float cooldownReadyRatio = 1.0f;
        boolean onCooldown = false;

        if (standaloneActive) {
            ItemStack held = FocusSpells.findHeldStandaloneFocus(player);
            if (held.isEmpty()) return;
            currentMode = FocusSpells.getMode(held);
            creativeStyle = player.isCreative();
            float cdFrac = player.getCooldowns().getCooldownPercent(FocusMod.FOCUS.get(), partialTick);
            onCooldown = cdFrac > 0.001f;
            cooldownReadyRatio = Mth.clamp(1.0f - cdFrac, 0.0f, 1.0f);
        } else {
            currentMode = previewSpellMode;
            creativeStyle = false;
        }

        int originX = 0;
        int originY = screenHeight;

        float switchProgress = switchTimer == 0 ? 0.0f
                : Math.signum((float) switchTimer)
                * ((SPELL_SWITCH_TIME - Math.abs(switchTimer) + partialTick) / (float) SPELL_SWITCH_TIME);

        // Background ornate 128x50 frame, 32x32 spell icon, and bottom 79x3 cooldown bar (matching Wizardry!)
        drawBackground(graphics, originX, originY, getSpellIcon(currentMode), cooldownReadyRatio, creativeStyle);

        // Docked Sapphire-Blue Mana Bar + numeric MP readout (clearly distinct from bottom cooldown bar!)
        if (!creativeStyle) {
            float manaRatio = max <= 0.0f ? 1.0f : Mth.clamp(displayedMana / max, 0.0f, 1.0f);
            drawDockedManaBar(graphics, mc.font, originX, originY, manaRatio, Math.round(mana), Math.round(max));
        }

        // Three-tier previous / current / next spell name cascade with 4-tick slide animation
        int prevMode = FocusSpells.stepMode(currentMode, -1);
        int nextMode = FocusSpells.stepMode(currentMode, 1);
        Component prevName = getFormattedSpellName(prevMode, false);
        Component currName = getFormattedSpellName(currentMode, onCooldown);
        Component nextName = getFormattedSpellName(nextMode, false);
        drawTextCascade(graphics, mc.font, originX, originY, prevName, currName, nextName, switchProgress);
    }

    public static void renderChargeMeter(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        if (FocusMod.isWizardryLoaded() || !FocusConfig.isFocusItemEnabled()) return;
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.options.hideGui || player.isSpectator()) return;
        if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
        if (!player.isUsingItem()) return;

        ItemStack useStack = player.getUseItem();
        if (!useStack.is(FocusMod.FOCUS.get()) || FocusWizardryBridge.isWizardryCastItem(useStack)) return;
        if (FocusSpells.getMode(useStack) != FocusSpells.MODE_HOLY_LIGHT) return;

        int useTicks = player.getTicksUsingItem();
        if (useTicks <= 0) return;

        float progress = Mth.clamp((useTicks + partialTick) / (float) FocusSpells.HOLY_LIGHT_CHARGE_TICKS, 0.0f, 1.0f);
        int x = screenWidth / 2 - 12 - 1;
        int y = (int) (screenHeight / 2.0f - 4.5f - 0.5f);
        int halfWidth = (int) (12.5f * progress);
        int rightOffset = 25 - halfWidth;

        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        if (useTicks >= FocusSpells.HOLY_LIGHT_CHARGE_TICKS) {
            float pulse = 0.86f + 0.14f * Mth.sin((useTicks + partialTick) * 0.55f);
            RenderSystem.setShaderColor(1.0f, 0.96f, 0.72f, pulse);
        } else {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 0.92f);
        }
        graphics.blit(CHARGE_METER_TEXTURE, x, y, 0.0f, 0.0f, halfWidth, 9, 32, 32);
        graphics.blit(CHARGE_METER_TEXTURE, x + rightOffset, y, (float) rightOffset, 0.0f, halfWidth, 9, 32, 32);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.disableBlend();
    }

    /**
     * Draws a crisp, compact Sapphire-Blue Mana Bar + tiny numeric MP readout neatly docked
     * in the open upper-right pocket of the bottom-left 128x50 Spell HUD ({@code x=40..120, y=H-47..H-36}),
     * with zero collision against the icon box, spell name cascade, bottom cooldown bar, or chat.
     */
    private static void drawDockedManaBar(GuiGraphics graphics, Font font, int originX, int originY,
                                          float ratio, int currentMp, int maxMp) {
        int barX = originX + 41;
        int barW = 80;
        int barY = originY - 40;
        int barH = 4;

        // Compact numeric readout directly above the mana bar (scale 0.55x, stays inside H-48..H-42)
        String label = "MP " + currentMp + "/" + maxMp;
        PoseStack pose = graphics.pose();
        pose.pushPose();
        float textScale = 0.55f;
        pose.scale(textScale, textScale, textScale);
        int labelColor = ratio < 0.15f ? 0xFFFF8888 : 0xFFB8ECFF;
        graphics.drawString(font, label, (int) (barX / textScale), (int) ((barY - 6.5f) / textScale), labelColor, true);
        pose.popPose();

        // Ornate thin dark-bronze/navy housing + smooth sapphire-cyan fill with bright specular top highlight
        int fillW = ratio <= 0.0f ? 0 : Math.max(1, Math.round(barW * Mth.clamp(ratio, 0.0f, 1.0f)));
        graphics.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0xCC1E1610);
        graphics.fill(barX, barY, barX + barW, barY + barH, 0xCC121A2E);
        if (fillW > 0) {
            int mainCol = ratio < 0.15f ? 0xFFE05268 : 0xFF2E8FFF;
            int topSheen = ratio < 0.15f ? 0xFFFF98A8 : 0xFF8CE8FF;
            int botShade = ratio < 0.15f ? 0xFF9E2C42 : 0xFF1D5CD6;
            graphics.fill(barX, barY, barX + fillW, barY + barH, mainCol);
            graphics.fill(barX, barY, barX + fillW, barY + 1, topSheen);
            graphics.fill(barX, barY + barH - 1, barX + fillW, barY + barH, botShade);
        }
    }

    private static ItemStack findHeldWizardryManaItem(Player player) {
        ItemStack main = player.getMainHandItem();
        if (FocusWizardryBridge.isWizardryCastItem(main) && FocusClient.queryWizardryWandMana(main) != null) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (FocusWizardryBridge.isWizardryCastItem(off) && FocusClient.queryWizardryWandMana(off) != null) {
            return off;
        }
        return ItemStack.EMPTY;
    }

    private static void drawBackground(GuiGraphics graphics, int x, int y,
                                       ResourceLocation icon, float cooldownReadyRatio, boolean creative) {
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        int iconX = x + ICON_INSET;
        int iconY = y - ICON_INSET - SPELL_ICON_SIZE;
        graphics.blit(icon, iconX, iconY, 0.0f, 0.0f, SPELL_ICON_SIZE, SPELL_ICON_SIZE, SPELL_ICON_SIZE, SPELL_ICON_SIZE);

        int frameY = y - SPELL_UI_HEIGHT;
        graphics.blit(HUD_TEXTURE, x, frameY, creative ? 128.0f : 0.0f, 0.0f, SPELL_UI_WIDTH, SPELL_UI_HEIGHT, 256, 256);

        // Bottom 79x3 track = spell cooldown recovery bar (100% consistent with Wizardry Redux SpellGUIDisplay!)
        if (!creative && cooldownReadyRatio > 0.0f) {
            int fillW = (int) (cooldownReadyRatio * BAR_LENGTH);
            if (fillW > 0) {
                int barX = x + BAR_X;
                int barY = y - BAR_Y_OFFSET - BAR_HEIGHT;
                graphics.blit(HUD_TEXTURE, barX, barY, (float) BAR_X, (float) SPELL_UI_HEIGHT, fillW, BAR_HEIGHT, 256, 256);
            }
        }

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.disableBlend();
    }

    private static void drawTextCascade(GuiGraphics graphics, Font font, int x, int y,
                                        Component prevSpell, Component currSpell, Component nextSpell,
                                        float switchProgress) {
        int baseX = x + TEXT_INSET_X;
        int baseY = y - TEXT_INSET_Y - (9 / 2) - 1;

        if (switchProgress == 0.0f) {
            int fadedColor = withAlpha(0xFFFFFF, 0.30f);
            drawScaledStringToWidth(graphics, font, prevSpell, baseX - 2.0f, baseY - 9.0f, 0.5f, fadedColor, TEXT_MAX_WIDTH + 2.0f);
            drawScaledStringToWidth(graphics, font, currSpell, baseX, baseY, 1.0f, 0xFFFFFFFF, TEXT_MAX_WIDTH);
            drawScaledStringToWidth(graphics, font, nextSpell, baseX + 2.0f, baseY + 8.0f, 0.5f, fadedColor, TEXT_MAX_WIDTH - 2.0f);
            return;
        }

        boolean reverse = switchProgress < 0.0f;
        float t = reverse ? (1.0f - Math.abs(switchProgress)) : switchProgress;

        float xA = baseX - 2.0f * t;
        float xB = baseX + 2.0f * (1.0f - t);
        float yA = baseY - 9.0f * t;
        float yB = baseY + 8.0f * (1.0f - t);
        float maxWA = TEXT_MAX_WIDTH + 2.0f * t;
        float maxWB = TEXT_MAX_WIDTH - 2.0f * (1.0f - t);

        float scaleA = 0.5f + 0.5f * (1.0f - t);
        float scaleB = 0.5f + 0.5f * t;
        int colA = withAlpha(0xFFFFFF, 0.30f + 0.70f * (1.0f - t));
        int colB = withAlpha(0xFFFFFF, 0.30f + 0.70f * t);

        if (reverse) {
            drawScaledStringToWidth(graphics, font, currSpell, xA, yA, scaleA, colA, maxWA);
            drawScaledStringToWidth(graphics, font, nextSpell, xB, yB, scaleB, colB, maxWB);
        } else {
            drawScaledStringToWidth(graphics, font, prevSpell, xA, yA, scaleA, colA, maxWA);
            drawScaledStringToWidth(graphics, font, currSpell, xB, yB, scaleB, colB, maxWB);
        }
    }

    private static void drawScaledStringToWidth(GuiGraphics graphics, Font font, Component text,
                                                float x, float y, float scale, int color, float maxWidth) {
        float measuredW = font.width(text) * scale;
        float measuredH = 9.0f * scale;
        if (measuredW > maxWidth && measuredW > 0.0f) {
            scale *= maxWidth / measuredW;
        }
        float drawY = y + (9.0f - measuredH) * 0.5f;

        PoseStack pose = graphics.pose();
        pose.pushPose();
        RenderSystem.enableBlend();
        pose.scale(scale, scale, scale);
        graphics.drawString(font, text, (int) (x / scale), (int) (drawY / scale), color, true);
        RenderSystem.disableBlend();
        pose.popPose();
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 8, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private static ResourceLocation getSpellIcon(int mode) {
        return mode == FocusSpells.MODE_GLASS_SHARD ? ICON_GLASS_SHARD : ICON_HOLY_LIGHT;
    }

    private static Component getFormattedSpellName(int mode, boolean onCooldown) {
        String key = mode == FocusSpells.MODE_GLASS_SHARD ? "spell.focus.glass_shard" : "spell.focus.holy_light";
        ChatFormatting color = onCooldown
                ? ChatFormatting.GRAY
                : (mode == FocusSpells.MODE_GLASS_SHARD ? ChatFormatting.AQUA : ChatFormatting.GOLD);
        return Component.translatable(key).withStyle(Style.EMPTY.withColor(color));
    }
}
