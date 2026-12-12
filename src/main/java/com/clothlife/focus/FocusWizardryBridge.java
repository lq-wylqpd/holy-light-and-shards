package com.clothlife.focus;

import net.minecraft.world.item.ItemStack;
import javax.annotation.Nullable;

/**
 * Optional, reflection-based helpers for Electroblob's Wizardry Redux items.
 * Never throws if ebwizardry is absent.
 */
public final class FocusWizardryBridge {

    private static volatile boolean resolved = false;
    private static volatile Class<?> wandItemClass;
    private static volatile Class<?> castItemClass;
    private static volatile Class<?> scrollItemClass;

    private FocusWizardryBridge() {}

    public static boolean isWizardryWand(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        resolve();
        Class<?> cls = wandItemClass;
        return cls != null && cls.isInstance(stack.getItem());
    }

    public static boolean isWizardryCastItem(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        resolve();
        Class<?> cls = castItemClass;
        return cls != null && cls.isInstance(stack.getItem());
    }

    public static boolean isWizardryScroll(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        resolve();
        Class<?> cls = scrollItemClass;
        return cls != null && cls.isInstance(stack.getItem());
    }

    private static void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            wandItemClass = Class.forName("com.binaris.wizardry.content.item.WandItem");
        } catch (Throwable ignored) {
            wandItemClass = null;
        }
        try {
            castItemClass = Class.forName("com.binaris.wizardry.api.content.item.ICastItem");
        } catch (Throwable ignored) {
            castItemClass = null;
        }
        try {
            scrollItemClass = Class.forName("com.binaris.wizardry.content.item.ScrollItem");
        } catch (Throwable ignored) {
            scrollItemClass = null;
        }
    }
}
