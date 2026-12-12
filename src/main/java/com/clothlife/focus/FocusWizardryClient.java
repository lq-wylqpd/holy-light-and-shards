package com.clothlife.focus;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks client-side Electroblob's Wizardry Redux spellcasting state (charging,
 * instant release, continuous channeling, and SpellAction type) plus local preview
 * state, without a hard compile dependency on ebwizardry.
 */
public final class FocusWizardryClient {

    public static final int PHASE_NONE = 0;
    public static final int PHASE_CHARGE = 1;
    public static final int PHASE_INSTANT = 2;
    public static final int PHASE_CHANNEL = 3;

    public static final int ACTION_NONE = 0;
    public static final int ACTION_POINT = 1;
    public static final int ACTION_POINT_UP = 2;
    public static final int ACTION_IMBUE = 3;
    public static final int ACTION_POINT_DOWN = 4;

    public static final int HAND_NONE = 0;
    public static final int HAND_MAIN = 1;
    public static final int HAND_OFF = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger("focus");
    private static final long INSTANT_PULSE_MS = 260L;
    private static final long PREVIEW_INSTANT_MS = 260L;
    private static final long PREVIEW_CHARGE_MS = 2200L;
    private static final long PREVIEW_CHANNEL_MS = 3500L;

    private record CastPulse(int action, int hand, long startedMs, long untilMs) {}

    private static final Map<UUID, CastPulse> INSTANT_PULSES = new ConcurrentHashMap<>();
    private static long lastPruneMs = 0L;

    private static volatile boolean registered = false;
    private static volatile boolean wizardryResolved = false;
    private static volatile boolean wizardryUnavailable = false;

    private static Method eventGetCasterMethod;
    private static Method eventGetSpellMethod;
    private static Method eventGetContextMethod;
    private static Method playerContextHandMethod;
    private static Method spellIsInstantCastMethod;
    private static Method spellGetChargeUpMethod;
    private static Method spellGetActionMethod;
    private static Method spellGetLocationMethod;
    private static Field actionLocationField;
    private static Object spellsNone;
    private static Method registryGetSpellMethod;
    private static Method castHelperGetCurrentSpellMethod;

    // Optional charge-up modifier lookup
    private static Object objectDataService;
    private static Method getWizardDataMethod;
    private static Method getSpellModifiersMethod;
    private static Method calcChargeMethod;

    // Local preview override state
    private static volatile int previewPhase = PHASE_NONE;
    private static volatile int previewAction = ACTION_NONE;
    private static volatile long previewChargeUntilMs = 0L;
    private static volatile long previewEndMs = 0L;

    private FocusWizardryClient() {}

    public static void ensureRegistered() {
        if (registered) {
            return;
        }
        registered = true;
        resolveWizardry();
        if (wizardryUnavailable) {
            return;
        }
        try {
            Class<?> busCls = Class.forName("com.binaris.wizardry.core.event.WizardryEventBus");
            Class<?> listenerCls = Class.forName("com.binaris.wizardry.core.event.EventListener");
            Class<?> postCls = Class.forName("com.binaris.wizardry.api.content.event.SpellCastEvent$Post");
            Object bus = busCls.getMethod("getInstance").invoke(null);
            Method registerMethod = busCls.getMethod("register", Class.class, listenerCls);

            Object proxy = Proxy.newProxyInstance(
                    listenerCls.getClassLoader(),
                    new Class<?>[]{listenerCls},
                    (p, method, args) -> {
                        String name = method.getName();
                        if ("onEvent".equals(name) && args != null && args.length == 1 && args[0] != null) {
                            handlePostCastEvent(args[0]);
                            return null;
                        }
                        if ("equals".equals(name) && args != null && args.length == 1) {
                            return p == args[0];
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        }
                        if ("toString".equals(name)) {
                            return "FocusWizardrySpellCastListener";
                        }
                        return null;
                    }
            );
            registerMethod.invoke(bus, postCls, proxy);
            LOGGER.info("Registered Wizardry Redux SpellCastEvent.Post listener");
        } catch (Throwable t) {
            LOGGER.debug("Could not register Wizardry Redux SpellCastEvent.Post listener", t);
        }
    }

    public static void triggerPreview(int mode) {
        long now = System.currentTimeMillis();
        switch (mode) {
            case 1, 2, 3, 4 -> {
                previewPhase = PHASE_INSTANT;
                previewAction = mode;
                previewChargeUntilMs = 0L;
                previewEndMs = now + PREVIEW_INSTANT_MS;
            }
            case 5 -> {
                previewPhase = PHASE_CHARGE;
                previewAction = ACTION_POINT;
                previewChargeUntilMs = now + PREVIEW_CHARGE_MS;
                previewEndMs = previewChargeUntilMs + PREVIEW_INSTANT_MS;
            }
            case 6 -> {
                previewPhase = PHASE_CHANNEL;
                previewAction = ACTION_POINT;
                previewChargeUntilMs = 0L;
                previewEndMs = now + PREVIEW_CHANNEL_MS;
            }
            default -> {
                previewPhase = PHASE_NONE;
                previewAction = ACTION_NONE;
                previewChargeUntilMs = 0L;
                previewEndMs = 0L;
            }
        }
    }

    public static int queryCastPhase(@Nullable Player player) {
        return (evaluatePackState(player) >> 8) & 0xFF;
    }

    public static int queryCastAction(@Nullable Player player) {
        return evaluatePackState(player) & 0xFF;
    }

    public static int queryCastHand(@Nullable Player player) {
        return (evaluatePackState(player) >> 16) & 0xFF;
    }

    private static int pack(int phase, int action) {
        return pack(phase, action, HAND_MAIN);
    }

    private static int pack(int phase, int action, int hand) {
        return ((hand & 0xFF) << 16) | ((phase & 0xFF) << 8) | (action & 0xFF);
    }

    public static void triggerLocalPulse(Player player, int action) {
        triggerLocalPulse(player, action, HAND_MAIN);
    }

    public static void triggerLocalPulse(Player player, int action, int hand) {
        if (player == null) return;
        long now = System.currentTimeMillis();
        INSTANT_PULSES.put(player.getUUID(), new CastPulse(action, hand, now, now + INSTANT_PULSE_MS));
    }

    private static int evaluatePackState(@Nullable Player player) {
        if (player == null) {
            return 0;
        }
        long now = System.currentTimeMillis();
        prunePulsesIfNeeded(now);

        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player && now < previewEndMs) {
            if (previewPhase == PHASE_CHARGE && now >= previewChargeUntilMs) {
                return pack(PHASE_INSTANT, previewAction, HAND_MAIN);
            }
            return pack(previewPhase, previewAction, HAND_MAIN);
        }

        if (player.isUsingItem()) {
            ItemStack useStack = player.getUseItem();
            int hand = player.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND ? HAND_OFF : HAND_MAIN;
            // Check ICastItem BEFORE standalone FocusItem so WizardryFocusItem resolves its bound Wizardry spell!
            if (FocusWizardryBridge.isWizardryCastItem(useStack)) {
                Object spell = resolveActiveSpell(useStack);
                if (spell != null && spell != spellsNone) {
                    int action = mapSpellAction(spell);
                    boolean instant = isInstantCast(spell);
                    int chargeUp = getEffectiveChargeUp(player, spell);
                    int useTicks = player.getTicksUsingItem();
                    if (instant) {
                        long useStartMs = now - useTicks * 50L;
                        CastPulse pulse = INSTANT_PULSES.get(player.getUUID());
                        if (pulse != null && now < pulse.untilMs) {
                            return pack(PHASE_INSTANT, pulse.action, pulse.hand);
                        }
                        boolean alreadyFired = pulse != null && pulse.startedMs >= useStartMs - 120L;
                        if (chargeUp > 0) {
                            // Release-to-cast Focus Holy Light holds charge pose smoothly until player releases right-click
                            boolean releaseHoldSpell = isFocusHolyLightSpell(spell);
                            if (!alreadyFired && (releaseHoldSpell || useTicks <= chargeUp + 8)) {
                                return pack(PHASE_CHARGE, action, hand);
                            }
                            return 0;
                        }
                        if (!alreadyFired && useTicks <= 3) {
                            return pack(PHASE_INSTANT, action, hand);
                        }
                        return 0;
                    } else {
                        if (chargeUp > 0 && useTicks < chargeUp) {
                            return pack(PHASE_CHARGE, action, hand);
                        }
                        return pack(PHASE_CHANNEL, action, hand);
                    }
                }
            } else if (useStack.is(FocusMod.FOCUS.get())) {
                if (FocusSpells.getMode(useStack) == FocusSpells.MODE_GLASS_SHARD) {
                    return pack(PHASE_CHANNEL, ACTION_POINT, hand);
                }
                return pack(PHASE_CHARGE, ACTION_POINT_DOWN, hand);
            }
        }

        CastPulse pulse = INSTANT_PULSES.get(player.getUUID());
        if (pulse != null && now < pulse.untilMs) {
            return pack(PHASE_INSTANT, pulse.action, pulse.hand);
        }
        return 0;
    }

    private static void handlePostCastEvent(Object event) {
        try {
            Object caster = eventGetCasterMethod.invoke(event);
            if (!(caster instanceof Player player) || !player.level().isClientSide()) {
                return;
            }
            Object spell = eventGetSpellMethod.invoke(event);
            if (spell == null || spell == spellsNone) {
                return;
            }
            if (!isInstantCast(spell)) {
                return;
            }
            int hand = HAND_MAIN;
            if (eventGetContextMethod != null && playerContextHandMethod != null) {
                try {
                    Object ctx = eventGetContextMethod.invoke(event);
                    if (ctx != null && playerContextHandMethod.getDeclaringClass().isInstance(ctx)) {
                        Object hObj = playerContextHandMethod.invoke(ctx);
                        if (hObj == net.minecraft.world.InteractionHand.OFF_HAND) {
                            hand = HAND_OFF;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            int action = mapSpellAction(spell);
            long now = System.currentTimeMillis();
            INSTANT_PULSES.put(player.getUUID(), new CastPulse(action, hand, now, now + INSTANT_PULSE_MS));
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static Object resolveActiveSpell(ItemStack stack) {
        resolveWizardry();
        if (wizardryUnavailable || stack.isEmpty()) {
            return null;
        }
        try {
            Object spell = registryGetSpellMethod != null ? registryGetSpellMethod.invoke(null, stack) : null;
            if (spell != null && spell != spellsNone) {
                return spell;
            }
            if (castHelperGetCurrentSpellMethod != null) {
                spell = castHelperGetCurrentSpellMethod.invoke(null, stack);
                if (spell != null && spell != spellsNone) {
                    return spell;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isFocusHolyLightSpell(Object spell) {
        if (spell == null || spellGetLocationMethod == null) return false;
        try {
            Object locObj = spellGetLocationMethod.invoke(spell);
            if (locObj instanceof ResourceLocation loc) {
                return FocusMod.ID.equals(loc.getNamespace()) && "holy_light".equals(loc.getPath());
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isInstantCast(Object spell) {
        try {
            return Boolean.TRUE.equals(spellIsInstantCastMethod.invoke(spell));
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static int getEffectiveChargeUp(Player player, Object spell) {
        try {
            if (objectDataService != null && getWizardDataMethod != null && getSpellModifiersMethod != null && calcChargeMethod != null) {
                Object wizardData = getWizardDataMethod.invoke(objectDataService, player);
                if (wizardData != null) {
                    Object modifiers = getSpellModifiersMethod.invoke(wizardData);
                    if (modifiers != null) {
                        Object chargeObj = calcChargeMethod.invoke(null, spell, modifiers);
                        if (chargeObj instanceof Number n) {
                            return Math.max(0, n.intValue());
                        }
                    }
                }
            }
            Object raw = spellGetChargeUpMethod.invoke(spell);
            if (raw instanceof Number n) {
                return Math.max(0, n.intValue());
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static int mapSpellAction(Object spell) {
        try {
            Object actionObj = spellGetActionMethod.invoke(spell);
            if (actionObj == null) {
                return ACTION_POINT;
            }
            Object locObj = actionLocationField.get(actionObj);
            if (locObj instanceof ResourceLocation loc) {
                return switch (loc.getPath()) {
                    case "point_up" -> ACTION_POINT_UP;
                    case "imbue" -> ACTION_IMBUE;
                    case "point_down", "summon" -> ACTION_POINT_DOWN;
                    default -> ACTION_POINT;
                };
            }
        } catch (Throwable ignored) {
        }
        return ACTION_POINT;
    }

    private static void prunePulsesIfNeeded(long now) {
        if (now - lastPruneMs < 5000L || INSTANT_PULSES.isEmpty()) {
            return;
        }
        lastPruneMs = now;
        Iterator<Map.Entry<UUID, CastPulse>> it = INSTANT_PULSES.entrySet().iterator();
        while (it.hasNext()) {
            if (now >= it.next().getValue().untilMs + 5000L) {
                it.remove();
            }
        }
    }

    private static void resolveWizardry() {
        if (wizardryResolved) {
            return;
        }
        wizardryResolved = true;
        try {
            Class<?> spellCastEventCls = Class.forName("com.binaris.wizardry.api.content.event.SpellCastEvent");
            eventGetCasterMethod = spellCastEventCls.getMethod("getCaster");
            eventGetSpellMethod = spellCastEventCls.getMethod("getSpell");
            try {
                eventGetContextMethod = spellCastEventCls.getMethod("getContext");
                Class<?> playerCtxCls = Class.forName("com.binaris.wizardry.api.content.spell.internal.PlayerCastContext");
                playerContextHandMethod = playerCtxCls.getMethod("hand");
            } catch (Throwable ignored) {
                eventGetContextMethod = null;
                playerContextHandMethod = null;
            }

            Class<?> spellCls = Class.forName("com.binaris.wizardry.api.content.spell.Spell");
            spellIsInstantCastMethod = spellCls.getMethod("isInstantCast");
            spellGetChargeUpMethod = spellCls.getMethod("getChargeUp");
            spellGetActionMethod = spellCls.getMethod("getAction");
            spellGetLocationMethod = spellCls.getMethod("getLocation");

            Class<?> actionCls = Class.forName("com.binaris.wizardry.api.content.spell.SpellAction");
            actionLocationField = actionCls.getField("location");

            Class<?> spellsCls = Class.forName("com.binaris.wizardry.setup.registries.Spells");
            spellsNone = spellsCls.getField("NONE").get(null);

            Class<?> regUtilsCls = Class.forName("com.binaris.wizardry.api.content.util.RegistryUtils");
            registryGetSpellMethod = regUtilsCls.getMethod("getSpell", ItemStack.class);

            Class<?> castDataCls = Class.forName("com.binaris.wizardry.api.content.util.CastItemDataHelper");
            castHelperGetCurrentSpellMethod = castDataCls.getMethod("getCurrentSpell", ItemStack.class);

            try {
                Class<?> servicesCls = Class.forName("com.binaris.wizardry.core.platform.Services");
                objectDataService = servicesCls.getField("OBJECT_DATA").get(null);
                Class<?> objDataCls = Class.forName("com.binaris.wizardry.core.platform.services.IObjectData");
                getWizardDataMethod = objDataCls.getMethod("getWizardData", Player.class);
                Class<?> wizardDataCls = Class.forName("com.binaris.wizardry.api.content.data.WizardData");
                getSpellModifiersMethod = wizardDataCls.getMethod("getSpellModifiers");
                Class<?> castUtilsCls = Class.forName("com.binaris.wizardry.api.content.util.CastItemUtils");
                Class<?> modCls = Class.forName("com.binaris.wizardry.api.content.spell.internal.SpellModifiers");
                calcChargeMethod = castUtilsCls.getMethod("calcCharge", spellCls, modCls);
            } catch (Throwable ignored) {
                objectDataService = null;
            }
        } catch (Throwable t) {
            wizardryUnavailable = true;
            LOGGER.info("Electroblob's Wizardry Redux not detected; focus preview commands remain active");
        }
    }
}
