package com.clothlife.focus;

import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Function;

/**
 * Registers custom {@code ysm.focus_*} Molang query functions on Yes Steve Model's
 * query singleton during client initialization before YSM packs are parsed.
 */
public final class FocusYsmMolang {

    private static final Logger LOGGER = LoggerFactory.getLogger("focus");
    private static volatile boolean registered = false;

    private FocusYsmMolang() {}

    public static void register() {
        if (registered) {
            return;
        }
        var mod = ModList.get().getModContainerById("yes_steve_model");
        if (mod.isEmpty()) return;
        try {
            boolean legacy = mod.get().getModInfo().getVersion().toString().startsWith("2.6.3-forge");
            Class<?> queryClass = ysmClass(legacy ? "Oo0O0Oo0Oo0O00000O0O0Oo0" : "Oo000O00O0OOoO00OOOO000O");
            Field singleton = queryClass.getField(legacy ? "OOooo0oo0OOOo00OoooOooOO" : "oOo0OO0O0o000OO0O000oo0o");
            Object query = singleton.get(null);
            Object ysmQueryInstance = query.getClass().getMethod("get").invoke(query);

            Class<?> fnInterface = ysmClass(legacy ? "ooo0oOoOOoO0O0O0oooOO0OO" : "OOO0oOo0ooO0oO00OoOOo0Oo");
            Class<?> ctxInterface = ysmClass(legacy ? "oOo0O00O00oo0OO0OOoOoO0o" : "O000o00000000OOoO0OooOO0");
            Method getEntityMethod = ctxInterface.getMethod(legacy ? "OOooo0oo0OOOo00OoooOooOO" : "oOo0OO0O0o000OO0O000oo0o");
            Method registerPlayerFn = ysmQueryInstance.getClass().getMethod(
                    legacy ? "oo0oo0oOOOoO0oOOOooO0O00" : "O0o0OoOOooOo0O0OOoo0Oo00", String.class, fnInterface);

            registerPlayerFloatQuery(ysmQueryInstance, registerPlayerFn, fnInterface, getEntityMethod,
                    "focus_is_caster", p -> FocusMod.isHoldingFocus(p) ? 1.0f : 0.0f);
            registerPlayerFloatQuery(ysmQueryInstance, registerPlayerFn, fnInterface, getEntityMethod,
                    "focus_is_wand", p -> (!p.getMainHandItem().is(FocusMod.FOCUS.get()) && FocusWizardryBridge.isWizardryWand(p.getMainHandItem())) ? 1.0f : 0.0f);
            registerPlayerFloatQuery(ysmQueryInstance, registerPlayerFn, fnInterface, getEntityMethod,
                    "focus_style", p -> (float) FocusStyles.BOOK_STYLE);
            registerPlayerFloatQuery(ysmQueryInstance, registerPlayerFn, fnInterface, getEntityMethod,
                    "focus_cast_phase", p -> (float) FocusWizardryClient.queryCastPhase(p));
            registerPlayerFloatQuery(ysmQueryInstance, registerPlayerFn, fnInterface, getEntityMethod,
                    "focus_cast_action", p -> (float) FocusWizardryClient.queryCastAction(p));

            registered = true;
            LOGGER.info("Registered 5 YSM Molang focus queries");
        } catch (Throwable t) {
            LOGGER.warn("Failed to register YSM Molang focus queries", t);
        }
    }

    private static Class<?> ysmClass(String name) throws ClassNotFoundException {
        return Class.forName("com.elfmcys.yesstevemodel." + name);
    }

    private static void registerPlayerFloatQuery(
            Object ysmQueryInstance,
            Method registerPlayerFn,
            Class<?> fnInterface,
            Method getEntityMethod,
            String name,
            Function<Player, Float> evaluator
    ) throws Exception {
        Object proxy = Proxy.newProxyInstance(
                fnInterface.getClassLoader(),
                new Class<?>[]{fnInterface},
                (p, method, args) -> {
                    String mName = method.getName();
                    if ("eval".equals(mName) && args != null && args.length == 1 && args[0] != null) {
                        try {
                            Object entity = getEntityMethod.invoke(args[0]);
                            if (entity instanceof Player player) {
                                return evaluator.apply(player);
                            }
                        } catch (Throwable ignored) {
                        }
                        return 0.0f;
                    }
                    if ("equals".equals(mName) && args != null && args.length == 1) {
                        return p == args[0];
                    }
                    if ("hashCode".equals(mName)) {
                        return System.identityHashCode(p);
                    }
                    if ("toString".equals(mName)) {
                        return "FocusYsmMolangQuery(" + name + ")";
                    }
                    return 0.0f;
                }
        );
        registerPlayerFn.invoke(ysmQueryInstance, name, proxy);
    }
}
