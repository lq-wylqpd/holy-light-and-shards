package com.clothlife.focus;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Common configuration ({@code config/focus-common.toml}) compatible with Forge & Configured GUIs.
 * <ul>
 *   <li>{@code enableFocusItem = true} (default): Full mod with craftable Spellcasting Focus, standalone
 *       mana/HUD/casting, pre-bound signature spells, and Wizardry Redux wand integration.</li>
 *   <li>{@code enableFocusItem = false}: Electroblob's Wizardry Redux spell-addon-only mode — disables
 *       the {@code focus:focus} item, crafting recipe, standalone HUD/mana/keybinds, and floating-focus
 *       movement tweaks while keeping {@code focus:holy_light}, {@code focus:glass_shard}, spell books,
 *       survival recipes, 3D VFX, and YSM 3.0 {@code focus.*} casting Molang support 100% active.</li>
 * </ul>
 */
public final class FocusConfig {

    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLE_FOCUS_ITEM;
    public static final ForgeConfigSpec.BooleanValue ENABLE_FIRST_PERSON_HEIGHT_OFFSET;
    public static final ForgeConfigSpec.DoubleValue FIRST_PERSON_CAMERA_OFFSET_Y;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("Holy Light & Shards (圣光与碎片) configuration").push("general");

        ENABLE_FOCUS_ITEM = builder
                .comment(
                        "Enable the craftable Spellcasting Focus item (focus:focus), standalone mana/HUD/keybinds, and floating-focus effects.",
                        "Set to false to run purely as an Electroblob's Wizardry Redux spell addon",
                        "(keeping Holy Light Descent & Memory Glass Shard spells, spell books, recipes, 3D VFX, and YSM 3.0 casting support)."
                )
                .define("enableFocusItem", true);

        builder.pop();

        builder.comment("Optional FirstPersonModel height compatibility (disabled by default for standard player models)").push("first_person_compat");

        ENABLE_FIRST_PERSON_HEIGHT_OFFSET = builder
                .comment(
                        "Enable vertical first-person camera/body height adjustment when FirstPersonModel is installed.",
                        "Useful for shorter custom YSM player models; leave false for vanilla Steve/Alex eye height."
                )
                .define("enableFirstPersonHeightOffset", false);

        FIRST_PERSON_CAMERA_OFFSET_Y = builder
                .comment("Vertical Y offset in blocks applied when enableFirstPersonHeightOffset is true (default -0.22).")
                .defineInRange("firstPersonCameraOffsetY", -0.22, -0.60, 0.60);

        builder.pop();

        SPEC = builder.build();
    }

    private FocusConfig() {}

    public static boolean isFocusItemEnabled() {
        try {
            return SPEC.isLoaded() ? ENABLE_FOCUS_ITEM.get() : true;
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static boolean isFirstPersonHeightOffsetEnabled() {
        try {
            return SPEC.isLoaded() && ENABLE_FIRST_PERSON_HEIGHT_OFFSET.get();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static double getFirstPersonCameraOffsetY() {
        try {
            return SPEC.isLoaded() ? FIRST_PERSON_CAMERA_OFFSET_Y.get() : -0.22;
        } catch (Throwable ignored) {
            return -0.22;
        }
    }
}
