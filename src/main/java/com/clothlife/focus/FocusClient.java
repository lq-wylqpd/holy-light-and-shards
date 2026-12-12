package com.clothlife.focus;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

@Mod.EventBusSubscriber(modid = FocusMod.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FocusClient {
    private static final KeyMapping KEY_NEXT_SPELL = new KeyMapping(
            "key.focus.next_spell", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, "key.categories.focus");
    private static final KeyMapping KEY_PREV_SPELL = new KeyMapping(
            "key.focus.prev_spell", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, "key.categories.focus");

    private static volatile boolean wizardryCompatResolved = false;
    private static Method wizardryHolyChargeTicksMethod = null;
    private static Method wizardryReadWandManaMethod = null;

    static {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            ItemProperties.register(FocusMod.FOCUS.get(), new ResourceLocation(FocusMod.ID, "style"),
                    (stack, level, entity, seed) -> FocusStyles.BOOK_STYLE);
            FocusWizardryClient.ensureRegistered();
            FocusYsmMolang.register();
            FocusVfxManager.register();
        }));
        modBus.addListener((RegisterGuiOverlaysEvent event) -> {
            event.registerBelow(VanillaGuiOverlay.CROSSHAIR.id(), "charge_meter",
                    (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                            FocusHud.renderChargeMeter(guiGraphics, partialTick, screenWidth, screenHeight));
            event.registerBelow(VanillaGuiOverlay.HOTBAR.id(), "spell_hud",
                    (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                            FocusHud.renderSpellHud(guiGraphics, partialTick, screenWidth, screenHeight));
        });
        modBus.addListener((EntityRenderersEvent.RegisterRenderers event) ->
                event.registerEntityRenderer(FocusMod.GLASS_SHARD.get(), GlassShardRenderer::new));
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            if (!FocusMod.isWizardryLoaded()) {
                event.register(KEY_NEXT_SPELL);
                event.register(KEY_PREV_SPELL);
            }
        });

        // Shift + Mouse Wheel spell switching matching Electroblob's Wizardry Redux (MouseHandlerMixin)
        MinecraftForge.EVENT_BUS.addListener((InputEvent.MouseScrollingEvent event) -> {
            if (FocusMod.isWizardryLoaded() || !FocusConfig.isFocusItemEnabled()) return;
            double delta = event.getScrollDelta();
            if (delta == 0.0) return;
            Minecraft mc = Minecraft.getInstance();
            Player player = mc.player;
            if (player == null || mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) return;
            if (!player.isShiftKeyDown()) return;
            ItemStack held = FocusSpells.findHeldStandaloneFocus(player);
            if (held.isEmpty()) return;

            event.setCanceled(true);
            switchStandaloneSpell(held, delta > 0.0 ? 1 : -1);
        });

        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase != TickEvent.Phase.END) return;
            FocusFirstPersonCamera.ensureOffsetHandlerRegistered();
            FocusHud.tick();

            Minecraft mc = Minecraft.getInstance();
            Player player = mc.player;
            if (player == null || mc.level == null) return;

            // Standalone N/B spell switching matching Wizardry Redux (EBKeyBinding)
            if (!FocusMod.isWizardryLoaded() && FocusConfig.isFocusItemEnabled()
                    && mc.screen == null && mc.mouseHandler.isMouseGrabbed()) {
                ItemStack held = FocusSpells.findHeldStandaloneFocus(player);
                if (!held.isEmpty()) {
                    while (KEY_NEXT_SPELL.consumeClick()) {
                        switchStandaloneSpell(held, 1);
                    }
                    while (KEY_PREV_SPELL.consumeClick()) {
                        switchStandaloneSpell(held, -1);
                    }
                }
            }
        });
    }

    private static void switchStandaloneSpell(ItemStack stack, int direction) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        FocusSpells.cycleMode(stack, mc.player, direction);
        FocusNetwork.sendToServer(new FocusNetwork.SwitchSpell(direction));
        FocusHud.playSwitchAnimation(direction >= 0);
        mc.getSoundManager().play(SimpleSoundInstance.forUI(
                SoundEvents.AMETHYST_BLOCK_CHIME, direction >= 0 ? 1.45f : 1.20f, 0.35f));
    }

    private static void resolveWizardryCompat() {
        if (wizardryCompatResolved) return;
        wizardryCompatResolved = true;
        try {
            Class<?> cls = Class.forName("com.clothlife.focus.compat.WizardryFocusSpells");
            wizardryHolyChargeTicksMethod = cls.getMethod("getActiveHolyLightChargeTicks", Player.class, ItemStack.class);
            wizardryReadWandManaMethod = cls.getMethod("readWandMana", ItemStack.class);
        } catch (Throwable ignored) {
            wizardryHolyChargeTicksMethod = null;
            wizardryReadWandManaMethod = null;
        }
    }

    static int queryWizardryHolyLightChargeRequired(Player player, ItemStack stack) {
        resolveWizardryCompat();
        if (wizardryHolyChargeTicksMethod == null) return 0;
        try {
            Object res = wizardryHolyChargeTicksMethod.invoke(null, player, stack);
            return res instanceof Number n ? n.intValue() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    @Nullable
    static int[] queryWizardryWandMana(ItemStack stack) {
        resolveWizardryCompat();
        if (wizardryReadWandManaMethod == null) return null;
        try {
            Object res = wizardryReadWandManaMethod.invoke(null, stack);
            return res instanceof int[] arr ? arr : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
