package com.clothlife.focus;

import net.minecraft.server.level.ServerPlayer;

/** 法器外观固定为书（1）。 */
public final class FocusStyles {
    public static final int BOOK_STYLE = 1;

    private FocusStyles() {}

    public static void sync(ServerPlayer player) {
        FocusNetwork.send(player, new FocusNetwork.Style(BOOK_STYLE));
    }
}
