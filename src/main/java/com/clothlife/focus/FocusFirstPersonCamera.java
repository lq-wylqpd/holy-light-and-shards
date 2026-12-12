package com.clothlife.focus;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Optional FirstPersonModel vertical camera & body height adjustment, gated strictly behind
 * {@link FocusConfig#ENABLE_FIRST_PERSON_HEIGHT_OFFSET} (default {@code false} for standard player models).
 * Contains zero hardcoded personal YSM model names.
 */
public final class FocusFirstPersonCamera {

    private static final Logger LOGGER = LoggerFactory.getLogger("focus");
    private static final double SMOOTH_RATE = 12.0;

    private static boolean fpReflectionResolved = false;
    private static boolean fpUnavailable = false;
    private static boolean fpHandlerRegistered = false;
    private static Method fpIsEnabledMethod;
    private static Method fpRegisterPlayerHandlerMethod;
    private static Class<?> fpOffsetHandlerClass;

    private static double smoothedCameraY = 0.0;
    private static long lastCameraNs = 0L;

    private static double smoothedBodyY = 0.0;
    private static long lastBodyNs = 0L;

    private FocusFirstPersonCamera() {}

    public static boolean isFirstPersonModEnabled() {
        if (!FocusConfig.isFirstPersonHeightOffsetEnabled()) {
            return false;
        }
        resolveFirstPersonReflection();
        if (fpUnavailable || fpIsEnabledMethod == null) {
            return false;
        }
        try {
            Object result = fpIsEnabledMethod.invoke(null);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void ensureOffsetHandlerRegistered() {
        if (!FocusConfig.isFirstPersonHeightOffsetEnabled() || fpHandlerRegistered || fpUnavailable) {
            return;
        }
        resolveFirstPersonReflection();
        if (fpUnavailable || fpRegisterPlayerHandlerMethod == null || fpOffsetHandlerClass == null) {
            return;
        }
        try {
            Object proxy = Proxy.newProxyInstance(
                    fpOffsetHandlerClass.getClassLoader(),
                    new Class<?>[]{fpOffsetHandlerClass},
                    (p, method, args) -> {
                        String name = method.getName();
                        if ("applyOffset".equals(name) && args != null && args.length >= 4) {
                            if (!FocusConfig.isFirstPersonHeightOffsetEnabled()) {
                                return args[3];
                            }
                            if (args[0] instanceof Player player && args[3] instanceof Vec3 current) {
                                double bodyDy = player instanceof LocalPlayer
                                        ? updateAndGetBodyOffsetY(player)
                                        : (shouldOffsetInFirstPerson(player) ? FocusConfig.getFirstPersonCameraOffsetY() : 0.0);
                                return new Vec3(current.x, current.y + bodyDy, current.z);
                            }
                            return args[3];
                        }
                        if ("equals".equals(name) && args != null && args.length == 1) {
                            return p == args[0];
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        }
                        if ("toString".equals(name)) {
                            return "FocusFirstPersonOffsetHandler";
                        }
                        return null;
                    }
            );
            fpRegisterPlayerHandlerMethod.invoke(null, proxy);
            fpHandlerRegistered = true;
            LOGGER.info("Registered optional FirstPersonModel player offset handler");
        } catch (Throwable t) {
            fpUnavailable = true;
            LOGGER.debug("FirstPersonModel API not available; skipping first-person height adjustment", t);
        }
    }

    public static double updateAndGetCameraOffsetY(Player player) {
        if (!FocusConfig.isFirstPersonHeightOffsetEnabled()) {
            smoothedCameraY = 0.0;
            lastCameraNs = 0L;
            return 0.0;
        }
        double target = shouldOffsetInFirstPerson(player) ? FocusConfig.getFirstPersonCameraOffsetY() : 0.0;
        long now = System.nanoTime();
        if (lastCameraNs == 0L) {
            lastCameraNs = now;
            smoothedCameraY = target;
            return smoothedCameraY;
        }
        double dt = Math.min(0.1, Math.max(0.0, (now - lastCameraNs) / 1_000_000_000.0));
        lastCameraNs = now;
        double alpha = 1.0 - Math.exp(-dt * SMOOTH_RATE);
        smoothedCameraY += (target - smoothedCameraY) * alpha;
        return smoothedCameraY;
    }

    public static double updateAndGetBodyOffsetY(Player player) {
        if (!FocusConfig.isFirstPersonHeightOffsetEnabled()) {
            smoothedBodyY = 0.0;
            lastBodyNs = 0L;
            return 0.0;
        }
        double target = shouldOffsetInFirstPerson(player) ? FocusConfig.getFirstPersonCameraOffsetY() : 0.0;
        long now = System.nanoTime();
        if (lastBodyNs == 0L) {
            lastBodyNs = now;
            smoothedBodyY = target;
            return smoothedBodyY;
        }
        double dt = Math.min(0.1, Math.max(0.0, (now - lastBodyNs) / 1_000_000_000.0));
        lastBodyNs = now;
        double alpha = 1.0 - Math.exp(-dt * SMOOTH_RATE);
        smoothedBodyY += (target - smoothedBodyY) * alpha;
        return smoothedBodyY;
    }

    private static boolean shouldOffsetInFirstPerson(Player player) {
        return player != null
                && !player.isVisuallySwimming()
                && !player.isSleeping()
                && !player.isFallFlying();
    }

    private static void resolveFirstPersonReflection() {
        if (fpReflectionResolved) {
            return;
        }
        fpReflectionResolved = true;
        try {
            Class<?> apiClass = Class.forName("dev.tr7zw.firstperson.api.FirstPersonAPI");
            fpOffsetHandlerClass = Class.forName("dev.tr7zw.firstperson.api.PlayerOffsetHandler");
            fpIsEnabledMethod = apiClass.getMethod("isEnabled");
            fpRegisterPlayerHandlerMethod = apiClass.getMethod("registerPlayerHandler", Object.class);
        } catch (Throwable t) {
            fpUnavailable = true;
            LOGGER.debug("FirstPersonModel API not available; skipping first-person height adjustment");
        }
    }
}
