package com.clothlife.focus;

import com.elfmcys.ysm.api.annotation.MolangFunction;
import com.elfmcys.ysm.api.annotation.YsmEntityComponent;
import com.elfmcys.ysm.api.molang.MolangContextView;
import com.elfmcys.ysm.api.molang.MolangEffect;
import com.elfmcys.ysm.client.entity.AnimatableEntity;
import com.elfmcys.ysm.expression.host.EntityComponent;
import net.minecraft.world.entity.player.Player;

/**
 * YSM 3.0 native Molang extension exposing {@code focus.*} queries for both
 * {@code focus:focus} and Electroblob's Wizardry Redux casting items (wands & scrolls).
 */
@YsmEntityComponent(value = "focus", modId = "focus")
public final class FocusYsm3Component implements EntityComponent<Player> {

    public FocusYsm3Component(AnimatableEntity<Player> entity) {
    }

    @MolangFunction(value = "is_caster", effect = MolangEffect.CONTEXT)
    public static boolean isCaster(MolangContextView<Player> ctx) {
        return FocusMod.isHoldingFocus(ctx.subject());
    }

    @MolangFunction(value = "is_offhand_caster", effect = MolangEffect.CONTEXT)
    public static boolean isOffhandCaster(MolangContextView<Player> ctx) {
        return FocusMod.isHoldingFocusOffhand(ctx.subject());
    }

    @MolangFunction(value = "is_wand", effect = MolangEffect.CONTEXT)
    public static boolean isWand(MolangContextView<Player> ctx) {
        Player p = ctx.subject();
        return p != null && !p.getMainHandItem().is(FocusMod.FOCUS.get())
                && FocusWizardryBridge.isWizardryWand(p.getMainHandItem());
    }

    @MolangFunction(value = "is_scroll", effect = MolangEffect.CONTEXT)
    public static boolean isScroll(MolangContextView<Player> ctx) {
        Player p = ctx.subject();
        if (p == null) return false;
        return FocusWizardryBridge.isWizardryScroll(p.getMainHandItem())
                || FocusWizardryBridge.isWizardryScroll(p.getOffhandItem());
    }

    @MolangFunction(value = "cast_phase", effect = MolangEffect.CONTEXT)
    public static int castPhase(MolangContextView<Player> ctx) {
        return FocusWizardryClient.queryCastPhase(ctx.subject());
    }

    @MolangFunction(value = "cast_action", effect = MolangEffect.CONTEXT)
    public static int castAction(MolangContextView<Player> ctx) {
        return FocusWizardryClient.queryCastAction(ctx.subject());
    }

    @MolangFunction(value = "cast_hand", effect = MolangEffect.CONTEXT)
    public static int castHand(MolangContextView<Player> ctx) {
        return FocusWizardryClient.queryCastHand(ctx.subject());
    }

    @MolangFunction(value = "style", effect = MolangEffect.CONTEXT)
    public static int style(MolangContextView<Player> ctx) {
        return FocusStyles.BOOK_STYLE;
    }
}
