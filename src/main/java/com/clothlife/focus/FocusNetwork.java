package com.clothlife.focus;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class FocusNetwork {
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(FocusMod.ID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private FocusNetwork() {}

    public static void register() {
        CHANNEL.messageBuilder(Mana.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> { b.writeFloat(m.mana); b.writeFloat(m.max); })
                .decoder(b -> new Mana(b.readFloat(), b.readFloat()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusHud.update(m.mana, m.max)));
                    ctx.get().setPacketHandled(true);
                }).add();

        CHANNEL.messageBuilder(Style.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> b.writeVarInt(m.style))
                .decoder(b -> new Style(b.readVarInt()))
                .consumerMainThread((m, ctx) -> ctx.get().setPacketHandled(true)).add();

        CHANNEL.messageBuilder(Preview.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> b.writeVarInt(m.mode))
                .decoder(b -> new Preview(b.readVarInt()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusWizardryClient.triggerPreview(m.mode)));
                    ctx.get().setPacketHandled(true);
                }).add();

        CHANNEL.messageBuilder(Camera.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> { b.writeBoolean(m.enable); b.writeDouble(m.distance); })
                .decoder(b -> new Camera(b.readBoolean(), b.readDouble()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusShowcaseCamera.setMode(m.enable, (float) m.distance)));
                    ctx.get().setPacketHandled(true);
                }).add();

        // C2S: Standalone spell switching (N/B keys or Shift+Scroll) synced authoritatively to server
        CHANNEL.messageBuilder(SwitchSpell.class, 4, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m, b) -> b.writeByte(m.direction))
                .decoder(b -> new SwitchSpell(b.readByte()))
                .consumerMainThread((m, ctx) -> {
                    ServerPlayer sender = ctx.get().getSender();
                    if (sender != null) {
                        ctx.get().enqueueWork(() -> FocusSpells.handleServerSpellSwitch(sender, m.direction));
                    }
                    ctx.get().setPacketHandled(true);
                }).add();

        // S2C: Custom 3D Holy Light Celestial Descent VFX
        CHANNEL.messageBuilder(HolyLightVfx.class, 5, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> {
                    b.writeDouble(m.x);
                    b.writeDouble(m.y);
                    b.writeDouble(m.z);
                })
                .decoder(b -> new HolyLightVfx(b.readDouble(), b.readDouble(), b.readDouble()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusVfxManager.spawnHolyLightStrike(m.x, m.y, m.z)));
                    ctx.get().setPacketHandled(true);
                }).add();

        // S2C: Timed 3D Holy Light Charge Preview VFX (optionally auto-releasing into full strike)
        CHANNEL.messageBuilder(HolyLightChargeVfx.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> {
                    b.writeDouble(m.x);
                    b.writeDouble(m.y);
                    b.writeDouble(m.z);
                    b.writeVarInt(m.durationTicks);
                    b.writeBoolean(m.strikeOnEnd);
                })
                .decoder(b -> new HolyLightChargeVfx(b.readDouble(), b.readDouble(), b.readDouble(),
                        b.readVarInt(), b.readBoolean()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusVfxManager.spawnTimedHolyCharge(m.x, m.y, m.z, m.durationTicks, m.strikeOnEnd)));
                    ctx.get().setPacketHandled(true);
                }).add();

        // S2C: Custom 3D Arcaea Glass Shard Shatter Burst VFX
        CHANNEL.messageBuilder(GlassShardImpact.class, 7, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> {
                    b.writeDouble(m.x);
                    b.writeDouble(m.y);
                    b.writeDouble(m.z);
                    b.writeDouble(m.vx);
                    b.writeDouble(m.vy);
                    b.writeDouble(m.vz);
                    b.writeByte(m.variant);
                })
                .decoder(b -> new GlassShardImpact(b.readDouble(), b.readDouble(), b.readDouble(),
                        b.readDouble(), b.readDouble(), b.readDouble(), b.readByte()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusVfxManager.spawnGlassShardShatter(m.x, m.y, m.z, m.vx, m.vy, m.vz, m.variant)));
                    ctx.get().setPacketHandled(true);
                }).add();

        // S2C: Standalone Wizardry-aligned HUD preview control (for verification even when Wizardry is installed)
        CHANNEL.messageBuilder(HudPreview.class, 8, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m, b) -> {
                    b.writeBoolean(m.enable);
                    b.writeByte(m.action);
                })
                .decoder(b -> new HudPreview(b.readBoolean(), b.readByte()))
                .consumerMainThread((m, ctx) -> {
                    ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> FocusHud.handlePreviewPacket(m.enable, m.action)));
                    ctx.get().setPacketHandled(true);
                }).add();
    }

    public static void send(ServerPlayer player, Object payload) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), payload);
    }

    public static void sendToServer(Object payload) {
        CHANNEL.sendToServer(payload);
    }

    public static void broadcastNear(ServerLevel level, double x, double y, double z, double radius, Object payload) {
        CHANNEL.send(PacketDistributor.NEAR.with(
                () -> new PacketDistributor.TargetPoint(x, y, z, radius, level.dimension())), payload);
    }

    /**
     * Broadcasts to every player in {@code level} within {@code horizRadius} blocks horizontally (XZ only,
     * ignoring Y altitude difference) so sky-high casters always receive Holy Light VFX packets.
     */
    public static void broadcastNearHorizontal(ServerLevel level, double x, double z, double horizRadius, Object payload) {
        double rSq = horizRadius * horizRadius;
        for (ServerPlayer sp : level.players()) {
            double dx = sp.getX() - x;
            double dz = sp.getZ() - z;
            if (dx * dx + dz * dz <= rSq) {
                send(sp, payload);
            }
        }
    }

    public record Mana(float mana, float max) {}
    public record Style(int style) {}
    public record Preview(int mode) {}
    public record Camera(boolean enable, double distance) {}
    public record SwitchSpell(int direction) {}
    public record HolyLightVfx(double x, double y, double z) {}
    public record HolyLightChargeVfx(double x, double y, double z, int durationTicks, boolean strikeOnEnd) {}
    public record GlassShardImpact(double x, double y, double z, double vx, double vy, double vz, int variant) {}
    public record HudPreview(boolean enable, int action) {}
}
