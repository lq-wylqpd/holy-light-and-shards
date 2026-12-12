package com.clothlife.focus;

import net.minecraft.server.level.ServerPlayer;

/** Standalone per-player mana pool (100 MP max, gentle 2.0 MP/s natural regen). */
public final class FocusMana {

    public static final float MAX = 100.0F;
    private static final float REGEN_PER_TICK = 0.10F; // 2.0 MP / sec

    private static final java.util.Map<java.util.UUID, Float> MANA = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Float> LAST_SYNCED = new java.util.HashMap<>();

    private FocusMana() {}

    public static float get(ServerPlayer player) {
        return MANA.computeIfAbsent(player.getUUID(), u -> MAX);
    }

    public static void set(ServerPlayer player, float value) {
        float clamped = Math.max(0.0F, Math.min(MAX, value));
        MANA.put(player.getUUID(), clamped);
        Float prevSynced = LAST_SYNCED.get(player.getUUID());
        if (prevSynced == null || Math.abs(prevSynced - clamped) >= 0.5F || clamped == 0.0F || clamped == MAX) {
            if (prevSynced == null || Math.abs(prevSynced - clamped) > 0.01F) {
                sync(player);
            }
        }
    }

    public static void tick(ServerPlayer player) {
        float cur = get(player);
        if (cur < MAX) {
            set(player, cur + REGEN_PER_TICK);
        }
    }

    public static void sync(ServerPlayer player) {
        float cur = get(player);
        LAST_SYNCED.put(player.getUUID(), cur);
        FocusNetwork.send(player, new FocusNetwork.Mana(cur, MAX));
    }

    public static void copy(java.util.UUID from, java.util.UUID to) {
        Float v = MANA.get(from);
        if (v != null) MANA.put(to, v);
    }
}
