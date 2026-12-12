package com.clothlife.focus;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;

import java.lang.reflect.Method;

public final class FocusCommand {
    private FocusCommand() {}

    public static void init() {
        MinecraftForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> register(event.getDispatcher()));
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("focus")
                .then(Commands.literal("preview")
                        .then(Commands.literal("point").executes(ctx -> preview(ctx.getSource(), 1, "前指释放")))
                        .then(Commands.literal("up").executes(ctx -> preview(ctx.getSource(), 2, "上举释放")))
                        .then(Commands.literal("imbue").executes(ctx -> preview(ctx.getSource(), 3, "附魔/祈愿")))
                        .then(Commands.literal("down").executes(ctx -> preview(ctx.getSource(), 4, "下点/召唤")))
                        .then(Commands.literal("charge").executes(ctx -> preview(ctx.getSource(), 5, "蓄力并释放")))
                        .then(Commands.literal("channel").executes(ctx -> preview(ctx.getSource(), 6, "持续引导")))
                        .then(Commands.literal("off").executes(ctx -> preview(ctx.getSource(), 0, "关闭预览"))))
                .then(Commands.literal("cam")
                        .then(Commands.literal("iso").executes(ctx -> cam(ctx.getSource(), true, 3.8f, "正侧俯中景视角")))
                        .then(Commands.literal("close").executes(ctx -> cam(ctx.getSource(), true, 3.0f, "正侧俯近景视角")))
                        .then(Commands.literal("far").executes(ctx -> cam(ctx.getSource(), true, 4.8f, "正侧俯远景视角")))
                        .then(Commands.literal("off").executes(ctx -> cam(ctx.getSource(), false, 0.0f, "恢复默认视角"))))
                .then(Commands.literal("cast")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("holy_light")
                                .executes(ctx -> castHolyLight(ctx.getSource(), false)))
                        .then(Commands.literal("holy_charge")
                                .executes(ctx -> castHolyLight(ctx.getSource(), true)))
                        .then(Commands.literal("glass_shard")
                                .executes(ctx -> castGlassShard(ctx.getSource(), 1))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 7))
                                        .executes(ctx -> castGlassShard(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("bind")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> bindWizardrySpells(ctx.getSource())))
                .then(Commands.literal("hud")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("preview")
                                .then(Commands.literal("on").executes(ctx -> hudPreview(ctx.getSource(), true, 0, "开启独立法术 HUD 预览")))
                                .then(Commands.literal("off").executes(ctx -> hudPreview(ctx.getSource(), false, 0, "关闭独立法术 HUD 预览")))
                                .then(Commands.literal("next").executes(ctx -> hudPreview(ctx.getSource(), true, 1, "切换下一个预览法术")))
                                .then(Commands.literal("prev").executes(ctx -> hudPreview(ctx.getSource(), true, -1, "切换上一个预览法术"))))));
    }

    private static int preview(CommandSourceStack source, int mode, String label) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            FocusNetwork.send(player, new FocusNetwork.Preview(mode));
            source.sendSuccess(() -> Component.literal("法器施法预览：" + label), false);
        } catch (Exception e) {
            source.sendFailure(Component.literal("只有玩家能用这个命令"));
        }
        return 1;
    }

    private static int cam(CommandSourceStack source, boolean enable, float distance, String label) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            FocusNetwork.send(player, new FocusNetwork.Camera(enable, distance));
            source.sendSuccess(() -> Component.literal("法器录制视角：" + label), false);
        } catch (Exception e) {
            source.sendFailure(Component.literal("只有玩家能用这个命令"));
        }
        return 1;
    }

    private static int castHolyLight(CommandSourceStack source, boolean withCharge) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            ServerLevel level = player.serverLevel();
            Vec3 target = resolveDebugGroundTarget(player, 7.5);
            if (withCharge) {
                // 32 ticks (1.6s) charge preview, then auto-triggers full celestial descent strike!
                FocusNetwork.broadcastNearHorizontal(level, target.x, target.z, 128.0,
                        new FocusNetwork.HolyLightChargeVfx(target.x, target.y, target.z, 32, true));
                FocusNetwork.send(player, new FocusNetwork.Preview(5));
                source.sendSuccess(() -> Component.literal("已释放圣光蓄力预览（1.6秒后自动降临）"), false);
            } else {
                FocusNetwork.send(player, new FocusNetwork.Preview(4));
                FocusSpells.executeHolyLight(level, player, target);
                source.sendSuccess(() -> Component.literal("已释放圣光降临 3D 特效"), false);
            }
        } catch (Exception e) {
            source.sendFailure(Component.literal("只有玩家能用这个命令"));
        }
        return 1;
    }

    private static int castGlassShard(CommandSourceStack source, int count) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            ServerLevel level = player.serverLevel();
            FocusNetwork.send(player, new FocusNetwork.Preview(1));
            FocusSpells.spawnGlassShardVolley(level, player, count);
            source.sendSuccess(() -> Component.literal("已发射棱面记忆玻璃碎片 x" + count), false);
        } catch (Exception e) {
            source.sendFailure(Component.literal("只有玩家能用这个命令"));
        }
        return 1;
    }

    private static int bindWizardrySpells(CommandSourceStack source) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            if (!FocusMod.isWizardryLoaded()) {
                source.sendFailure(Component.literal("当前处于独立模式（未加载巫术学），法器已自带圣光降临与记忆碎片"));
                return 0;
            }
            ItemStack stack = player.getMainHandItem();
            if (!FocusWizardryBridge.isWizardryCastItem(stack)
                    || (!FocusConfig.isFocusItemEnabled() && stack.is(FocusMod.FOCUS.get()))) {
                stack = player.getOffhandItem();
            }
            if (!FocusWizardryBridge.isWizardryCastItem(stack)
                    || (!FocusConfig.isFocusItemEnabled() && stack.is(FocusMod.FOCUS.get()))) {
                if (!FocusConfig.isFocusItemEnabled()) {
                    source.sendFailure(Component.literal("法器物品已在配置中关闭；请手持任意巫术学法杖再执行 /focus bind"));
                    return 0;
                }
                stack = new ItemStack(FocusMod.FOCUS.get());
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            }
            Class<?> cls = Class.forName("com.clothlife.focus.compat.WizardryFocusSpells");
            Method bind = cls.getMethod("bindFocusSpells", ServerPlayer.class, ItemStack.class);
            boolean ok = Boolean.TRUE.equals(bind.invoke(null, player, stack));
            if (ok) {
                source.sendSuccess(() -> Component.literal("已将「圣光降临」与「记忆碎片」绑定至手持法器（按 N/B 或 Shift+滚轮切换）"), false);
                return 1;
            }
            source.sendFailure(Component.literal("法术绑定失败"));
            return 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal("绑定法术失败：" + e.getMessage()));
            return 0;
        }
    }

    private static int hudPreview(CommandSourceStack source, boolean enable, int action, String label) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            FocusNetwork.send(player, new FocusNetwork.HudPreview(enable, action));
            source.sendSuccess(() -> Component.literal(label), false);
        } catch (Exception e) {
            source.sendFailure(Component.literal("只有玩家能用这个命令"));
        }
        return 1;
    }

    private static Vec3 resolveDebugGroundTarget(ServerPlayer player, double fallbackDist) {
        return FocusSpells.resolveHolyLightTarget(player);
    }
}
