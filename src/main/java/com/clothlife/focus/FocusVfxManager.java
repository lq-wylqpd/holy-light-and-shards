package com.clothlife.focus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Client-side 3D VFX renderer for:
 * 1. Silky per-frame wall-piercing, overhang-locking, horizontal-XZ grounded Holy Light Charge VFX (190m guide beam).
 * 2. Sky-piercing 210m Celestial Holy Light Descent Pillar (28-segment smooth volumetric Fresnel columns,
 *    cathedral shafts, tall intertwined helical ribbons, 4 floating filigree angel-halo crowns, ground circles,
 *    shockwave rings, starburst flare, and 64 diamond motes).
 * 3. Faceted Memory Glass Shard manifest glints, curved flight ribbon trails, and custom 3D crystal shatter bursts.
 */
public final class FocusVfxManager {

    static final ResourceLocation TEX_MAGIC_CIRCLE = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_magic_circle.png");
    static final ResourceLocation TEX_BEAM = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_beam.png");
    static final ResourceLocation TEX_HALO = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_halo.png");
    static final ResourceLocation TEX_RIBBON = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_ribbon.png");
    static final ResourceLocation TEX_RING = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_ring.png");
    static final ResourceLocation TEX_STARFLARE = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_starflare.png");
    static final ResourceLocation TEX_MOTE = new ResourceLocation(FocusMod.ID, "textures/vfx/holy_mote.png");
    static final ResourceLocation TEX_ARCAEA_SHARD = new ResourceLocation(FocusMod.ID, "textures/vfx/arcaea_shard.png");
    static final ResourceLocation TEX_ARCAEA_EDGE = new ResourceLocation(FocusMod.ID, "textures/vfx/arcaea_edge.png");

    private static volatile boolean registered = false;

    private static final List<HolyLightStrike> STRIKES = new ArrayList<>();
    private static final List<TimedChargePreview> TIMED_CHARGES = new ArrayList<>();
    private static final List<ShardShatterBurst> SHATTERS = new ArrayList<>();
    private static final Map<Integer, ShardTrail> SHARD_TRAILS = new HashMap<>();

    // Per-frame smoothly damped grounded Holy Light aim preview
    private static Vec3 smoothedChargePos = null;
    private static long lastFrameNs = 0L;

    private FocusVfxManager() {}

    public static void register() {
        if (registered) return;
        registered = true;
        MinecraftForge.EVENT_BUS.addListener(FocusVfxManager::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(FocusVfxManager::onRenderLevelStage);
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> clearAll());
    }

    public static void clearAll() {
        STRIKES.clear();
        TIMED_CHARGES.clear();
        SHATTERS.clear();
        SHARD_TRAILS.clear();
        smoothedChargePos = null;
        lastFrameNs = 0L;
    }

    public static void spawnHolyLightStrike(double x, double y, double z) {
        STRIKES.add(new HolyLightStrike(new Vec3(x, y, z)));
    }

    public static void spawnTimedHolyCharge(double x, double y, double z, int durationTicks, boolean strikeOnEnd) {
        TIMED_CHARGES.add(new TimedChargePreview(new Vec3(x, y, z), Math.max(10, durationTicks), strikeOnEnd));
    }

    public static void spawnGlassShardShatter(double x, double y, double z, double vx, double vy, double vz, int variant) {
        SHATTERS.add(new ShardShatterBurst(new Vec3(x, y, z), new Vec3(vx, vy, vz), variant));
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.isPaused()) return;
        long nowTick = mc.level.getGameTime();

        Iterator<HolyLightStrike> sit = STRIKES.iterator();
        while (sit.hasNext()) {
            HolyLightStrike s = sit.next();
            s.ageTicks++;
            if (s.ageTicks > HolyLightStrike.DURATION_TICKS) {
                sit.remove();
            }
        }

        Iterator<TimedChargePreview> cit = TIMED_CHARGES.iterator();
        while (cit.hasNext()) {
            TimedChargePreview c = cit.next();
            c.ageTicks++;
            if (c.ageTicks >= c.durationTicks) {
                if (c.strikeOnEnd) {
                    spawnHolyLightStrike(c.pos.x, c.pos.y, c.pos.z);
                }
                cit.remove();
            }
        }

        Iterator<ShardShatterBurst> bit = SHATTERS.iterator();
        while (bit.hasNext()) {
            ShardShatterBurst b = bit.next();
            b.tick();
            if (b.ageTicks > ShardShatterBurst.DURATION_TICKS) {
                bit.remove();
            }
        }

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof GlassShardProjectile shard && shard.isAlive()) {
                ShardTrail trail = SHARD_TRAILS.computeIfAbsent(shard.getId(), id -> new ShardTrail(shard.getVariant()));
                if (!shard.isManifesting()) {
                    trail.push(shard.position());
                }
                trail.lastSeenTick = nowTick;
                trail.fadeTicks = 0;
            }
        }

        Iterator<Map.Entry<Integer, ShardTrail>> tit = SHARD_TRAILS.entrySet().iterator();
        while (tit.hasNext()) {
            Map.Entry<Integer, ShardTrail> entry = tit.next();
            ShardTrail trail = entry.getValue();
            if (trail.lastSeenTick != nowTick) {
                trail.fadeTicks++;
                if (trail.fadeTicks > 7) {
                    tit.remove();
                }
            }
        }
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        long nowNs = System.nanoTime();
        float dt = lastFrameNs == 0L ? (1.0f / 60.0f) : Mth.clamp((nowNs - lastFrameNs) / 1_000_000_000.0f, 0.0005f, 0.08f);
        lastFrameNs = nowNs;

        float partialTick = event.getPartialTick();
        Player player = mc.player;
        int requiredChargeTicks = queryLocalHolyChargeRequired(player);
        boolean localCharging = requiredChargeTicks > 0;
        if (localCharging) {
            Vec3 eye = player.getEyePosition(partialTick);
            Vec3 look = player.getViewVector(partialTick);
            Vec3 rawTarget = FocusSpells.resolveGroundedHolyLightTarget(mc.level, player, eye, look);
            if (smoothedChargePos == null || smoothedChargePos.distanceToSqr(rawTarget) > 196.0) {
                smoothedChargePos = rawTarget;
            } else {
                double aXZ = 1.0 - Math.exp(-dt * 24.0);
                double aY = 1.0 - Math.exp(-dt * 18.0);
                smoothedChargePos = new Vec3(
                        Mth.lerp(aXZ, smoothedChargePos.x, rawTarget.x),
                        Mth.lerp(aY, smoothedChargePos.y, rawTarget.y),
                        Mth.lerp(aXZ, smoothedChargePos.z, rawTarget.z)
                );
            }
        } else {
            smoothedChargePos = null;
        }

        boolean hasManifestShards = false;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof GlassShardProjectile s && s.isAlive() && s.isManifesting()) {
                hasManifestShards = true;
                break;
            }
        }

        if (!localCharging && TIMED_CHARGES.isEmpty() && STRIKES.isEmpty()
                && SHATTERS.isEmpty() && SHARD_TRAILS.isEmpty() && !hasManifestShards) {
            return;
        }

        PoseStack poseStack = event.getPoseStack();
        Camera camera = event.getCamera();
        Vec3 camPos = camera.getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        // 1. Live Per-Frame Wall-Piercing Grounded Holy Light Charge VFX
        if (localCharging && smoothedChargePos != null) {
            float elapsed = player.getTicksUsingItem() + partialTick;
            float progress = Mth.clamp(elapsed / (float) requiredChargeTicks, 0.0f, 1.0f);
            renderHolyCharge(poseStack, buffers, camera, camPos, smoothedChargePos, progress, elapsed / 20.0f);
        }
        for (TimedChargePreview preview : TIMED_CHARGES) {
            float prog = Mth.clamp((preview.ageTicks + partialTick) / (float) preview.durationTicks, 0.0f, 1.0f);
            renderHolyCharge(poseStack, buffers, camera, camPos, preview.pos, prog, (preview.ageTicks + partialTick) / 20.0f);
        }

        // 2. Sky-High 200m Exquisite Holy Light Celestial Descent Strikes
        for (HolyLightStrike strike : STRIKES) {
            renderHolyLightStrike(poseStack, buffers, camera, camPos, strike, partialTick);
        }

        // 3. Arcaea Glass Shard Manifest Glints & Curved Flight Trails
        if (hasManifestShards) {
            VertexConsumer flareBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE));
            for (Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof GlassShardProjectile shard && shard.isAlive() && shard.isManifesting()) {
                    float age = shard.tickCount + partialTick;
                    float frac = Mth.clamp(age / Math.max(1.0f, shard.getLaunchDelay()), 0.0f, 1.0f);
                    float mx = (float) Mth.lerp(partialTick, shard.xOld, shard.getX());
                    float my = (float) Mth.lerp(partialTick, shard.yOld, shard.getY());
                    float mz = (float) Mth.lerp(partialTick, shard.zOld, shard.getZ());
                    float size = 0.55f * Mth.sin(frac * Mth.PI) + 0.20f;
                    drawBillboard(poseStack, flareBuf, camera, mx, my, mz, size, age * 28.0f,
                            0.82f, 0.94f, 1.0f, (1.0f - 0.35f * frac) * 0.85f);
                }
            }
        }

        for (Map.Entry<Integer, ShardTrail> entry : SHARD_TRAILS.entrySet()) {
            Entity e = mc.level.getEntity(entry.getKey());
            Vec3 liveHead = null;
            if (e instanceof GlassShardProjectile shard && shard.isAlive() && !shard.isManifesting()) {
                liveHead = new Vec3(
                        Mth.lerp(partialTick, shard.xOld, shard.getX()),
                        Mth.lerp(partialTick, shard.yOld, shard.getY()),
                        Mth.lerp(partialTick, shard.zOld, shard.getZ())
                );
            }
            renderShardTrail(poseStack, buffers, camera, entry.getValue(), liveHead, partialTick);
        }

        // 4. Arcaea Glass Shard 3D Shatter Bursts
        for (ShardShatterBurst burst : SHATTERS) {
            renderShardShatter(poseStack, buffers, camera, burst, partialTick);
        }

        poseStack.popPose();

        // Flush every RenderType cleanly inside AFTER_PARTICLES
        buffers.endBatch(FocusRenderTypes.crystalBody(TEX_ARCAEA_SHARD));
        buffers.endBatch(FocusRenderTypes.emissiveTranslucent(TEX_BEAM));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_BEAM));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_MAGIC_CIRCLE));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_HALO));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_RIBBON));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_RING));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_MOTE));
        buffers.endBatch(FocusRenderTypes.emissiveAdditive(TEX_ARCAEA_EDGE));
    }

    private static int queryLocalHolyChargeRequired(Player player) {
        if (!player.isUsingItem()) return 0;
        ItemStack useStack = player.getUseItem();
        if (useStack.isEmpty()) return 0;
        if (!FocusMod.isWizardryLoaded()) {
            if (!FocusConfig.isFocusItemEnabled()) return 0;
            if (useStack.is(FocusMod.FOCUS.get()) && FocusSpells.getMode(useStack) == FocusSpells.MODE_HOLY_LIGHT) {
                return FocusSpells.HOLY_LIGHT_CHARGE_TICKS;
            }
            return 0;
        }
        if (FocusWizardryBridge.isWizardryCastItem(useStack)) {
            if (!FocusConfig.isFocusItemEnabled() && useStack.is(FocusMod.FOCUS.get())) {
                return 0;
            }
            return FocusClient.queryWizardryHolyLightChargeRequired(player, useStack);
        }
        return 0;
    }

    // =========================================================================
    //  HOLY LIGHT GROUNDED CHARGE PHASE 3D VFX (190m SKY-PIERCING GUIDE BEAM)
    // =========================================================================

    private static void renderHolyCharge(PoseStack poseStack, MultiBufferSource buffers, Camera camera, Vec3 camPos,
                                         Vec3 target, float progress, float timeSec) {
        float eased = easeOutCubic(progress);
        boolean ready = progress >= 0.99f;
        float readyPulse = ready ? (0.88f + 0.12f * Mth.sin(timeSec * 12.0f)) : 1.0f;

        float outerRadius = Mth.lerp(eased, 0.85f, 2.70f) * (ready ? (1.0f + 0.03f * Mth.sin(timeSec * 8.0f)) : 1.0f);
        float innerRadius = outerRadius * 0.66f;
        float baseAlpha = Mth.clamp(0.32f + 0.58f * eased, 0.0f, 0.92f) * readyPulse;

        poseStack.pushPose();
        poseStack.translate(target.x, target.y + 0.05, target.z);

        // Dual counter-rotating grounded sacred geometric magic circles
        drawGroundQuad(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MAGIC_CIRCLE)),
                outerRadius, timeSec * 40.0f,
                1.0f, ready ? 0.96f : 0.86f, ready ? 0.76f : 0.52f, baseAlpha);

        poseStack.pushPose();
        poseStack.translate(0.0, 0.20 + 0.10 * eased, 0.0);
        drawGroundQuad(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MAGIC_CIRCLE)),
                innerRadius, -timeSec * 64.0f,
                1.0f, 0.99f, 0.88f, baseAlpha * 0.78f);
        poseStack.popPose();

        // Delicate elevated halo crown hovering smoothly above target once charging approaches lock-on
        if (eased > 0.25f) {
            float haloFade = Mth.clamp((eased - 0.25f) / 0.75f, 0.0f, 1.0f);
            poseStack.pushPose();
            poseStack.translate(0.0, 1.85 + 0.18 * Mth.sin(timeSec * 3.0f), 0.0);
            drawTiltedHalo(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_HALO)),
                    outerRadius * 0.58f, timeSec * 48.0f, 5.0f,
                    1.0f, 0.95f, 0.74f, haloFade * 0.65f * readyPulse);
            poseStack.popPose();
        }

        // Crisp lock-on pulse ripple when ready to release
        if (ready) {
            float ringPhase = (timeSec * 1.25f) % 1.0f;
            float rRad = Mth.lerp(easeOutCubic(ringPhase), outerRadius * 0.58f, outerRadius * 1.35f);
            float rAlpha = (1.0f - ringPhase) * 0.60f;
            drawGroundQuad(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RING)),
                    rRad, timeSec * 28.0f, 1.0f, 0.96f, 0.76f, rAlpha);
        }

        // Sky-piercing 190m convergence guide filament
        float beamHeight = 190.0f;
        float beamRad = Mth.lerp(eased, 0.30f, 0.15f) * (ready ? 1.22f : 1.0f);
        float beamAlpha = (0.16f + 0.46f * eased) * readyPulse;
        drawFresnelLightColumn(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_BEAM)),
                target, camPos, beamRad * 1.4f, beamRad * 0.65f, 0.0f, beamHeight,
                16, 10, 1.6f, -timeSec * 2.0f, 14.0f,
                1.0f, 0.94f, 0.74f, beamAlpha, 0.02f);

        drawFresnelLightColumn(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_BEAM)),
                target, camPos, beamRad * 0.50f, beamRad * 0.28f, 0.0f, beamHeight,
                14, 8, 0.9f, -timeSec * 3.0f, 18.0f,
                1.0f, 0.99f, 0.93f, beamAlpha * 0.95f, 0.04f);

        // 4 ascending helical light streamers gathering into the target
        VertexConsumer ribbonBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RIBBON));
        for (int i = 0; i < 4; i++) {
            float phaseOffset = i * (Mth.TWO_PI / 4.0f);
            float cycle = (timeSec * 0.80f + i * 0.25f) % 1.0f;
            float yStart = cycle * 4.5f;
            float ySpan = 4.5f + 2.5f * eased;
            float rBottom = outerRadius * (0.88f - 0.18f * cycle);
            float rTop = outerRadius * (0.42f - 0.12f * cycle);
            float ribAlpha = Mth.sin(cycle * Mth.PI) * (0.34f + 0.42f * eased);
            drawHelicalRibbon(poseStack, ribbonBuf,
                    rBottom, rTop, yStart, yStart + ySpan,
                    0.80f, phaseOffset + timeSec * 1.9f, 0.11f, 20,
                    1.0f, 0.94f, 0.74f, ribAlpha);
        }

        // Central starburst core glint
        drawBillboard(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE)),
                camera, 0.0f, 0.26f, 0.0f, 0.80f + 0.90f * eased, timeSec * 26.0f,
                1.0f, 0.98f, 0.84f, 0.36f + 0.44f * eased);

        // 18 custom-rendered ascending diamond starlight motes
        VertexConsumer moteBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MOTE));
        for (int i = 0; i < 18; i++) {
            float seed = i * 1.6180339f;
            float life = (timeSec * (0.46f + (i % 5) * 0.08f) + seed) % 1.0f;
            float ang = seed * Mth.TWO_PI + timeSec * (0.72f + (i % 3) * 0.20f);
            float rad = Mth.lerp(life, outerRadius * (0.32f + 0.60f * ((i * 37) % 10) / 10.0f), outerRadius * 0.22f);
            float mx = Mth.cos(ang) * rad;
            float mz = Mth.sin(ang) * rad;
            float my = 0.12f + life * (4.4f + 2.6f * eased);
            float mAlpha = Mth.sin(life * Mth.PI) * (0.45f + 0.45f * eased);
            float mSize = (0.12f + 0.09f * ((i % 4) / 3.0f)) * (0.7f + 0.5f * Mth.sin(life * Mth.PI));
            drawBillboard(poseStack, moteBuf, camera, mx, my, mz, mSize, ang * 18.0f,
                    1.0f, 0.96f, 0.78f, mAlpha);
        }

        poseStack.popPose();
    }

    // =========================================================================
    //  SKY-PIERCING 200m EXQUISITE HOLY LIGHT CELESTIAL DESCENT PILLAR 3D VFX
    // =========================================================================

    private static void renderHolyLightStrike(PoseStack poseStack, MultiBufferSource buffers, Camera camera, Vec3 camPos,
                                              HolyLightStrike strike, float partialTick) {
        float t = (strike.ageTicks + partialTick) / 20.0f; // 0.0 .. 2.6s
        float dur = HolyLightStrike.DURATION_TICKS / 20.0f;
        if (t > dur) return;

        float descentDur = 0.14f;
        float descentFrac = Mth.clamp(t / descentDur, 0.0f, 1.0f);
        float beamBottomY = Mth.lerp(easeInCubic(descentFrac), 165.0f, 0.0f);
        float beamTopY = 210.0f;

        float impactT = Math.max(0.0f, t - descentDur);
        float pillarIntensity;
        float radiusScale;
        if (t < descentDur) {
            pillarIntensity = 0.78f + 0.22f * descentFrac;
            radiusScale = 0.62f + 0.38f * descentFrac;
        } else if (impactT < 0.18f) {
            float k = impactT / 0.18f;
            pillarIntensity = 1.0f;
            radiusScale = Mth.lerp(easeOutBack(k), 0.94f, 1.12f);
        } else if (impactT < 1.20f) {
            float k = (impactT - 0.18f) / 1.02f;
            pillarIntensity = 1.0f - 0.10f * k + 0.04f * Mth.sin(t * 20.0f);
            radiusScale = Mth.lerp(k, 1.12f, 0.94f);
        } else {
            float k = Mth.clamp((impactT - 1.20f) / (dur - descentDur - 1.20f), 0.0f, 1.0f);
            pillarIntensity = (1.0f - easeInOutCubic(k)) * 0.92f;
            radiusScale = Mth.lerp(easeInCubic(k), 0.94f, 0.14f);
        }

        poseStack.pushPose();
        poseStack.translate(strike.pos.x, strike.pos.y, strike.pos.z);

        // --- LAYER 1–3: Sky-Piercing 210m Volumetric Fresnel Light Pillar (28 segs × 12 rings) ---
        if (pillarIntensity > 0.01f) {
            VertexConsumer coreTrans = buffers.getBuffer(FocusRenderTypes.emissiveTranslucent(TEX_BEAM));
            VertexConsumer beamAdd = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_BEAM));

            // 1A: Razor-pure incandescent pearl-white inner spine reaching 210m into the heavens
            drawFresnelLightColumn(poseStack, coreTrans, strike.pos, camPos,
                    0.58f * radiusScale, 0.38f * radiusScale, beamBottomY, beamTopY,
                    24, 12, 0.85f, -t * 3.8f, 16.0f,
                    1.0f, 0.99f, 0.94f, Mth.clamp(pillarIntensity * 0.72f, 0.0f, 0.78f), 0.14f);

            drawFresnelLightColumn(poseStack, beamAdd, strike.pos, camPos,
                    0.46f * radiusScale, 0.30f * radiusScale, beamBottomY, beamTopY,
                    24, 12, 0.90f, -t * 5.2f, 20.0f,
                    1.0f, 1.0f, 0.97f, Mth.clamp(pillarIntensity * 0.84f, 0.0f, 0.90f), 0.18f);

            // 1B: Refined warm honey-gold radiant inner mantle
            drawFresnelLightColumn(poseStack, beamAdd, strike.pos, camPos,
                    1.46f * radiusScale, 0.92f * radiusScale, beamBottomY, beamTopY,
                    28, 12, 1.75f, -t * 2.5f, 14.0f,
                    1.0f, 0.86f, 0.44f, Mth.clamp(pillarIntensity * 0.54f, 0.0f, 0.62f), 0.06f);

            // 1C: Airy sunlit-ivory ethereal outer glow veil (steep Fresnel 2.65 -> pure atmospheric glow!)
            drawFresnelLightColumn(poseStack, beamAdd, strike.pos, camPos,
                    2.65f * radiusScale, 1.75f * radiusScale, beamBottomY, beamTopY,
                    28, 12, 2.65f, -t * 1.4f, 10.0f,
                    1.0f, 0.93f, 0.68f, Mth.clamp(pillarIntensity * 0.34f, 0.0f, 0.40f), 0.02f);

            // --- LAYER 4: 8 Tall Orbiting Cathedral Vertical Light Filaments (reaching up to ~110m) ---
            VertexConsumer ribbonBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RIBBON));
            for (int i = 0; i < 8; i++) {
                float ang = i * (Mth.TWO_PI / 8.0f) + t * (0.52f + (i % 2) * 0.32f) * (i % 2 == 0 ? 1.0f : -1.0f);
                float orbitR = (0.68f + 0.12f * (i % 4) * 1.8f) * radiusScale;
                float cycle = (t * (0.38f + (i % 3) * 0.10f) + i * 0.17f) % 1.0f;
                float y0 = beamBottomY + cycle * 24.0f;
                float len = 34.0f + (i % 3) * 22.0f;
                float shaftW = (0.075f + (i % 2) * 0.038f) * radiusScale;
                float shaftAlpha = Mth.clamp(pillarIntensity * (0.56f + 0.24f * Mth.sin(t * 7.0f + i)), 0.0f, 0.82f);
                drawVerticalLightShaft(poseStack, ribbonBuf, strike.pos, camPos,
                        Mth.cos(ang) * orbitR, Mth.sin(ang) * orbitR, y0, Math.min(beamTopY, y0 + len),
                        shaftW, 1.0f, i % 2 == 0 ? 0.98f : 0.90f, i % 2 == 0 ? 0.88f : 0.56f, shaftAlpha);
            }

            // --- LAYER 5: Tall Intertwined Helical Golden-White Ribbons (reaching 76m + upper sky helix 135m) ---
            for (int i = 0; i < 3; i++) {
                float basePhase = i * (Mth.TWO_PI / 3.0f);
                float spiralRot = basePhase + t * 5.0f;
                float rBot = (1.14f + 0.16f * i) * radiusScale;
                float rTop = (1.50f + 0.15f * i) * radiusScale;
                float yBot = beamBottomY + 0.12f;
                float yTop = Math.min(beamTopY, yBot + 76.0f);
                drawHelicalRibbon(poseStack, ribbonBuf,
                        rBot, rTop, yBot, yTop,
                        4.8f, spiralRot, 0.21f * radiusScale, 72,
                        1.0f, i == 0 ? 0.98f : 0.87f, i == 0 ? 0.86f : 0.48f,
                        Mth.clamp(pillarIntensity * 0.78f, 0.0f, 0.84f));
            }
            // Counter-twisting slender luminous pearl-white inner ribbon stretching 120m skyward
            drawHelicalRibbon(poseStack, ribbonBuf,
                    0.76f * radiusScale, 1.15f * radiusScale, beamBottomY + 0.1f, Math.min(beamTopY, beamBottomY + 120.0f),
                    -5.2f, -t * 6.0f, 0.14f * radiusScale, 78,
                    1.0f, 0.99f, 0.94f, Mth.clamp(pillarIntensity * 0.74f, 0.0f, 0.80f));
        }

        // --- LAYER 6: Ground Dual Sacred Magic Circles + 4 Floating Filigree Angel-Halo Crown Rings ---
        if (impactT > 0.0f || descentFrac > 0.35f) {
            float circleT = Math.max(0.0f, t - 0.04f);
            float open = easeOutBack(Mth.clamp(circleT / 0.26f, 0.0f, 1.0f));
            float fade = 1.0f - easeInCubic(Mth.clamp((t - 1.50f) / (dur - 1.50f), 0.0f, 1.0f));
            float circleAlpha = Mth.clamp(open * fade, 0.0f, 1.0f);

            if (circleAlpha > 0.01f) {
                VertexConsumer circleBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MAGIC_CIRCLE));
                VertexConsumer haloBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_HALO));

                // Ground outer sacred circle (clearly above scorched earth decal)
                poseStack.pushPose();
                poseStack.translate(0.0, 0.06, 0.0);
                drawGroundQuad(poseStack, circleBuf, 3.55f * open, t * 32.0f,
                        1.0f, 0.92f, 0.62f, circleAlpha * 0.94f);
                poseStack.popPose();

                // Elevated inner counter-rotating sacred star sigil
                poseStack.pushPose();
                poseStack.translate(0.0, 0.28, 0.0);
                drawGroundQuad(poseStack, circleBuf, 2.25f * open, -t * 54.0f,
                        1.0f, 0.99f, 0.88f, circleAlpha * 0.82f);
                poseStack.popPose();

                // 4 Floating Filigree Angel-Halo Crown Rings ascending along the sky-high pillar
                float[][] halos = {
                        { 2.4f, 1.25f, 1.85f,  44.0f,  5.5f, 0.78f},
                        { 6.5f, 1.65f, 1.48f, -62.0f, -4.5f, 0.74f},
                        {14.5f, 2.20f, 2.35f,  34.0f,  3.5f, 0.68f},
                        {29.0f, 2.90f, 2.85f, -28.0f, -3.0f, 0.58f}
                };
                for (float[] h : halos) {
                    poseStack.pushPose();
                    poseStack.translate(0.0, h[0] + impactT * h[1], 0.0);
                    drawTiltedHalo(poseStack, haloBuf, h[2] * open, t * h[3], h[4],
                            1.0f, 0.96f, 0.76f, circleAlpha * h[5]);
                    poseStack.popPose();
                }
            }
        }

        // --- LAYER 7: Expanding Ground Shockwave Halo Rings + Ascending Ring + Impact Starflare ---
        if (impactT > 0.0f) {
            VertexConsumer ringBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RING));
            if (impactT < 0.62f) {
                float k = impactT / 0.62f;
                float r = Mth.lerp(easeOutCubic(k), 0.60f, 6.4f);
                float a = (1.0f - easeInCubic(k)) * 0.92f;
                poseStack.pushPose();
                poseStack.translate(0.0, 0.13, 0.0);
                drawGroundQuad(poseStack, ringBuf, r, impactT * 88.0f, 1.0f, 0.96f, 0.74f, a);
                poseStack.popPose();
            }
            if (impactT > 0.11f && impactT < 0.88f) {
                float k = (impactT - 0.11f) / 0.77f;
                float r = Mth.lerp(easeOutCubic(k), 0.50f, 4.8f);
                float a = (1.0f - k) * 0.68f;
                poseStack.pushPose();
                poseStack.translate(0.0, 0.22, 0.0);
                drawGroundQuad(poseStack, ringBuf, r, -impactT * 62.0f, 1.0f, 0.90f, 0.54f, a);
                poseStack.popPose();
            }
            if (impactT < 1.35f) {
                float k = impactT / 1.35f;
                float y = 0.35f + easeOutCubic(k) * 28.0f;
                float r = Mth.lerp(k, 1.65f, 3.4f);
                float a = Mth.sin(k * Mth.PI) * 0.74f;
                poseStack.pushPose();
                poseStack.translate(0.0, y, 0.0);
                drawGroundQuad(poseStack, ringBuf, r, impactT * 105.0f, 1.0f, 0.98f, 0.82f, a);
                poseStack.popPose();
            }

            if (impactT < 0.85f) {
                float k = impactT / 0.85f;
                float flareScale = Mth.lerp(easeOutCubic(Math.min(1.0f, k * 2.6f)), 1.3f, 4.8f) * (1.0f - 0.35f * k);
                float flareAlpha = (1.0f - easeInCubic(k)) * 0.95f;
                drawBillboard(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE)),
                        camera, 0.0f, 0.68f, 0.0f, flareScale, impactT * 34.0f,
                        1.0f, 0.99f, 0.88f, flareAlpha);
            }
        } else {
            drawBillboard(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE)),
                    camera, 0.0f, beamBottomY, 0.0f, 3.4f, t * 180.0f,
                    1.0f, 0.99f, 0.92f, 0.95f);
        }

        // --- LAYER 8: 64 Crisp Sparkling Diamond Starlight Motes ---
        VertexConsumer moteBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MOTE));
        for (HolyMote mote : strike.motes) {
            float mt = t - mote.delaySec;
            if (mt <= 0.0f || mt >= mote.lifeSec) continue;
            float frac = mt / mote.lifeSec;
            float ang = mote.startAngle + mote.angularVel * mt;
            float rad = mote.startRadius + mote.radialVel * easeOutCubic(frac);
            float my = mote.startY + mote.riseSpeed * mt;
            float mx = Mth.cos(ang) * rad;
            float mz = Mth.sin(ang) * rad;
            float twinkle = 0.62f + 0.38f * Mth.sin(t * mote.twinkleFreq + mote.startAngle * 3.0f);
            float alpha = Mth.sin(frac * Mth.PI) * twinkle * 0.95f;
            float size = mote.size * (0.65f + 0.45f * Mth.sin(frac * Mth.PI));
            drawBillboard(poseStack, moteBuf, camera, mx, my, mz, size, ang * 25.0f,
                    1.0f, mote.warmth, mote.blue, alpha);
        }

        poseStack.popPose();
    }

    // =========================================================================
    //  ARCAEA GLASS SHARD FLIGHT RIBBON TRAIL & 3D SHATTER BURST
    // =========================================================================

    private static void renderShardTrail(PoseStack poseStack, MultiBufferSource buffers, Camera camera,
                                         ShardTrail trail, Vec3 liveHead, float partialTick) {
        List<Vec3> pts = trail.snapshotWithHead(liveHead);
        if (pts.size() < 2) return;

        float fadeMul = trail.fadeTicks <= 0 ? 1.0f : Mth.clamp(1.0f - (trail.fadeTicks + partialTick) / 7.0f, 0.0f, 1.0f);
        if (fadeMul <= 0.01f) return;

        Vec3 camPos = camera.getPosition();
        VertexConsumer ribbon = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RIBBON));
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();

        float rOuter = (trail.variant == 2) ? 0.80f : 0.62f;
        float gOuter = (trail.variant == 2) ? 0.78f : 0.90f;
        float bOuter = 1.0f;

        int n = pts.size();
        for (int i = 0; i < n - 1; i++) {
            Vec3 p0 = pts.get(i);
            Vec3 p1 = pts.get(i + 1);
            Vec3 dir = p1.subtract(p0);
            if (dir.lengthSqr() < 1.0e-7) continue;

            float t0 = i / (float) (n - 1);
            float t1 = (i + 1) / (float) (n - 1);

            Vec3 toCam0 = camPos.subtract(p0);
            Vec3 side0 = dir.cross(toCam0);
            if (side0.lengthSqr() < 1.0e-7) side0 = new Vec3(0, 1, 0);
            side0 = side0.normalize();

            Vec3 toCam1 = camPos.subtract(p1);
            Vec3 side1 = dir.cross(toCam1);
            if (side1.lengthSqr() < 1.0e-7) side1 = side0;
            side1 = side1.normalize();

            float w0 = 0.014f + 0.110f * t0 * t0;
            float w1 = 0.014f + 0.110f * t1 * t1;
            float a0 = t0 * t0 * 0.60f * fadeMul;
            float a1 = t1 * t1 * 0.60f * fadeMul;
            emitRibbonQuad(ribbon, mat, norm, p0, p1, side0, side1, w0, w1, t0, t1, rOuter, gOuter, bOuter, a0, a1);

            float cw0 = w0 * 0.36f;
            float cw1 = w1 * 0.36f;
            float ca0 = t0 * t0 * 0.92f * fadeMul;
            float ca1 = t1 * t1 * 0.92f * fadeMul;
            emitRibbonQuad(ribbon, mat, norm, p0, p1, side0, side1, cw0, cw1, t0, t1, 0.95f, 0.98f, 1.0f, ca0, ca1);
        }

        if (n >= 4) {
            VertexConsumer moteBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_MOTE));
            int step = Math.max(2, n / 3);
            for (int i = 1; i < n - 1; i += step) {
                float frac = i / (float) (n - 1);
                Vec3 gp = pts.get(i);
                drawBillboard(poseStack, moteBuf, camera,
                        (float) gp.x, (float) gp.y, (float) gp.z,
                        0.08f + 0.08f * frac, i * 45.0f,
                        0.88f, 0.96f, 1.0f, frac * 0.65f * fadeMul);
            }
        }
    }

    private static void renderShardShatter(PoseStack poseStack, MultiBufferSource buffers, Camera camera,
                                           ShardShatterBurst burst, float partialTick) {
        float t = (burst.ageTicks + partialTick) / 20.0f;
        float dur = ShardShatterBurst.DURATION_TICKS / 20.0f;
        if (t > dur) return;

        if (t < 0.24f) {
            float k = t / 0.24f;
            float flashSize = Mth.lerp(easeOutCubic(k), 0.35f, 1.35f);
            float flashAlpha = (1.0f - easeInCubic(k)) * 0.95f;
            drawBillboard(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_STARFLARE)),
                    camera, (float) burst.origin.x, (float) burst.origin.y, (float) burst.origin.z,
                    flashSize, t * 220.0f, 0.84f, 0.95f, 1.0f, flashAlpha);

            float ringSize = Mth.lerp(easeOutCubic(k), 0.20f, 1.15f);
            drawBillboard(poseStack, buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_RING)),
                    camera, (float) burst.origin.x, (float) burst.origin.y, (float) burst.origin.z,
                    ringSize, -t * 140.0f, 0.78f, 0.90f, 1.0f, flashAlpha * 0.85f);
        }

        VertexConsumer bodyBuf = buffers.getBuffer(FocusRenderTypes.crystalBody(TEX_ARCAEA_SHARD));
        VertexConsumer edgeBuf = buffers.getBuffer(FocusRenderTypes.emissiveAdditive(TEX_ARCAEA_EDGE));

        for (GlassSplinter sp : burst.splinters) {
            if (t > sp.lifeSec) continue;
            float frac = t / sp.lifeSec;
            float alpha = 1.0f - easeInCubic(frac);
            float scale = sp.scale * (1.0f - 0.55f * frac);
            if (scale <= 0.01f || alpha <= 0.02f) continue;

            double px = Mth.lerp(partialTick, sp.prevPos.x, sp.pos.x);
            double py = Mth.lerp(partialTick, sp.prevPos.y, sp.pos.y);
            double pz = Mth.lerp(partialTick, sp.prevPos.z, sp.pos.z);

            poseStack.pushPose();
            poseStack.translate(px, py, pz);
            poseStack.mulPose(Axis.YP.rotationDegrees(sp.rotY + sp.velRotY * partialTick));
            poseStack.mulPose(Axis.XP.rotationDegrees(sp.rotX + sp.velRotX * partialTick));
            poseStack.mulPose(Axis.ZP.rotationDegrees(sp.rotZ + sp.velRotZ * partialTick));
            poseStack.scale(scale, scale, scale);

            if (alpha > 0.14f) {
                GlassShardRenderer.emitCrystalMesh(poseStack, bodyBuf, sp.variant,
                        alpha * 0.85f, LightTexture.FULL_BRIGHT, false);
            }
            poseStack.scale(1.06f, 1.06f, 1.06f);
            GlassShardRenderer.emitCrystalMesh(poseStack, edgeBuf, sp.variant,
                    alpha * 0.90f, LightTexture.FULL_BRIGHT, true);

            poseStack.popPose();
        }
    }

    // =========================================================================
    //  EXQUISITE 3D PROCEDURAL GEOMETRY HELPERS
    // =========================================================================

    private static void drawFresnelLightColumn(PoseStack poseStack, VertexConsumer vc,
                                               Vec3 pillarOrigin, Vec3 camPos,
                                               float radBottom, float radTop, float yBottom, float yTop,
                                               int segments, int heightRings, float fresnelExp,
                                               float vScroll, float vRepeat,
                                               float r, float g, float b, float alphaBottom, float alphaTop) {
        if ((alphaBottom <= 0.005f && alphaTop <= 0.005f) || yTop <= yBottom + 0.05f) return;

        double dxCam = camPos.x - pillarOrigin.x;
        double dzCam = camPos.z - pillarOrigin.z;
        double camHorizLen = Math.sqrt(dxCam * dxCam + dzCam * dzCam);
        float vx = camHorizLen > 1.0e-4 ? (float) (dxCam / camHorizLen) : 0.0f;
        float vz = camHorizLen > 1.0e-4 ? (float) (dzCam / camHorizLen) : 1.0f;
        boolean insideColumn = camHorizLen < radBottom * 1.15;

        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        int ri = toByte(r), gi = toByte(g), bi = toByte(b);

        float[] ys = new float[heightRings + 1];
        float[] rads = new float[heightRings + 1];
        float[] alphas = new float[heightRings + 1];
        float[] vs = new float[heightRings + 1];
        float span = yTop - yBottom;

        for (int k = 0; k <= heightRings; k++) {
            float u = k / (float) heightRings;
            // Cluster lower rings tightly near ground (u^2.2) for silky lotus curve even on a 210m pillar!
            float hFrac = (float) Math.pow(u, 2.2);
            float y = yBottom + span * hFrac;
            float dy = y - yBottom;
            float flare = (float) Math.exp(-dy / 2.8);
            ys[k] = y;
            rads[k] = radTop + (radBottom - radTop) * flare;
            // Hold strong radiance high into the sky, fading softly only in the upper stratosphere
            float topFade = 1.0f - (float) Math.pow(hFrac, 1.55);
            alphas[k] = Mth.lerp(1.0f - topFade, alphaBottom, alphaTop);
            vs[k] = vScroll + vRepeat * hFrac;
        }

        float[] cosA = new float[segments + 1];
        float[] sinA = new float[segments + 1];
        float[] fres = new float[segments + 1];
        for (int i = 0; i <= segments; i++) {
            float ang = (i / (float) segments) * Mth.TWO_PI;
            float c = Mth.cos(ang);
            float s = Mth.sin(ang);
            cosA[i] = c;
            sinA[i] = s;
            float facing = Math.abs(c * vx + s * vz);
            fres[i] = insideColumn ? 0.55f : (float) Math.pow(Mth.clamp(facing, 0.0f, 1.0f), fresnelExp);
        }

        for (int k = 0; k < heightRings; k++) {
            float y0 = ys[k], y1 = ys[k + 1];
            float r0 = rads[k], r1 = rads[k + 1];
            float aBase0 = alphas[k], aBase1 = alphas[k + 1];
            float v0 = vs[k], v1 = vs[k + 1];

            for (int i = 0; i < segments; i++) {
                float u0 = i / (float) segments;
                float u1 = (i + 1) / (float) segments;
                float c0 = cosA[i], s0 = sinA[i];
                float c1 = cosA[i + 1], s1 = sinA[i + 1];
                float f0 = fres[i], f1 = fres[i + 1];

                int a00 = toByte(aBase0 * f0);
                int a10 = toByte(aBase0 * f1);
                int a11 = toByte(aBase1 * f1);
                int a01 = toByte(aBase1 * f0);
                if ((a00 | a10 | a11 | a01) == 0) continue;

                putEntityVertex(vc, mat, norm, c0 * r0, y0, s0 * r0, u0, v0, ri, gi, bi, a00, c0, 0, s0);
                putEntityVertex(vc, mat, norm, c1 * r0, y0, s1 * r0, u1, v0, ri, gi, bi, a10, c1, 0, s1);
                putEntityVertex(vc, mat, norm, c1 * r1, y1, s1 * r1, u1, v1, ri, gi, bi, a11, c1, 0, s1);
                putEntityVertex(vc, mat, norm, c0 * r1, y1, s0 * r1, u0, v1, ri, gi, bi, a01, c0, 0, s0);
            }
        }
    }

    private static void drawVerticalLightShaft(PoseStack poseStack, VertexConsumer vc,
                                               Vec3 pillarOrigin, Vec3 camPos,
                                               float lx, float lz, float y0, float y1, float halfWidth,
                                               float r, float g, float b, float alpha) {
        if (alpha <= 0.005f || y1 <= y0 + 0.1f) return;
        double dx = camPos.x - (pillarOrigin.x + lx);
        double dz = camPos.z - (pillarOrigin.z + lz);
        double len = Math.sqrt(dx * dx + dz * dz);
        float sx = len > 1.0e-4 ? (float) (-dz / len) * halfWidth : halfWidth;
        float sz = len > 1.0e-4 ? (float) (dx / len) * halfWidth : 0.0f;

        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        int ri = toByte(r), gi = toByte(g), bi = toByte(b);
        int ai = toByte(alpha);

        putEntityVertex(vc, mat, norm, lx - sx, y0, lz - sz, 0.0f, 0.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm, lx + sx, y0, lz + sz, 0.0f, 1.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm, lx + sx, y1, lz + sz, 1.0f, 1.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm, lx - sx, y1, lz - sz, 1.0f, 0.0f, ri, gi, bi, ai, 0, 1, 0);
    }

    private static void drawTiltedHalo(PoseStack poseStack, VertexConsumer vc,
                                       float radius, float rotDeg, float tiltDeg,
                                       float r, float g, float b, float a) {
        if (a <= 0.005f || radius <= 0.001f) return;
        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotationDegrees(rotDeg));
        poseStack.mulPose(Axis.XP.rotationDegrees(tiltDeg));
        drawGroundQuad(poseStack, vc, radius, 0.0f, r, g, b, a);
        poseStack.popPose();
    }

    private static void drawGroundQuad(PoseStack poseStack, VertexConsumer vc, float radius, float rotDeg,
                                       float r, float g, float b, float a) {
        if (a <= 0.005f || radius <= 0.001f) return;
        poseStack.pushPose();
        if (rotDeg != 0.0f) {
            poseStack.mulPose(Axis.YP.rotationDegrees(rotDeg));
        }
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();

        int ri = toByte(r), gi = toByte(g), bi = toByte(b), ai = toByte(a);
        putEntityVertex(vc, mat, norm, -radius, 0.0f, -radius, 0.0f, 0.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm, -radius, 0.0f,  radius, 0.0f, 1.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm,  radius, 0.0f,  radius, 1.0f, 1.0f, ri, gi, bi, ai, 0, 1, 0);
        putEntityVertex(vc, mat, norm,  radius, 0.0f, -radius, 1.0f, 0.0f, ri, gi, bi, ai, 0, 1, 0);

        poseStack.popPose();
    }

    private static void drawBillboard(PoseStack poseStack, VertexConsumer vc, Camera camera,
                                      float x, float y, float z, float size, float rollDeg,
                                      float r, float g, float b, float a) {
        if (a <= 0.005f || size <= 0.001f) return;
        poseStack.pushPose();
        poseStack.translate(x, y, z);
        Quaternionf camRot = new Quaternionf(camera.rotation());
        poseStack.mulPose(camRot);
        if (rollDeg != 0.0f) {
            poseStack.mulPose(Axis.ZP.rotationDegrees(rollDeg));
        }
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        float h = size * 0.5f;
        int ri = toByte(r), gi = toByte(g), bi = toByte(b), ai = toByte(a);
        putEntityVertex(vc, mat, norm, -h, -h, 0.0f, 0.0f, 1.0f, ri, gi, bi, ai, 0, 0, 1);
        putEntityVertex(vc, mat, norm,  h, -h, 0.0f, 1.0f, 1.0f, ri, gi, bi, ai, 0, 0, 1);
        putEntityVertex(vc, mat, norm,  h,  h, 0.0f, 1.0f, 0.0f, ri, gi, bi, ai, 0, 0, 1);
        putEntityVertex(vc, mat, norm, -h,  h, 0.0f, 0.0f, 0.0f, ri, gi, bi, ai, 0, 0, 1);
        poseStack.popPose();
    }

    private static void drawHelicalRibbon(PoseStack poseStack, VertexConsumer vc,
                                          float radBottom, float radTop, float yBottom, float yTop,
                                          float turns, float startPhase, float halfWidth, int steps,
                                          float r, float g, float b, float alpha) {
        if (alpha <= 0.005f || steps < 2) return;
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        int ri = toByte(r), gi = toByte(g), bi = toByte(b);

        for (int i = 0; i < steps; i++) {
            float f0 = i / (float) steps;
            float f1 = (i + 1) / (float) steps;

            float ang0 = startPhase + f0 * turns * Mth.TWO_PI;
            float ang1 = startPhase + f1 * turns * Mth.TWO_PI;

            float rad0 = Mth.lerp(f0, radBottom, radTop);
            float rad1 = Mth.lerp(f1, radBottom, radTop);

            float y0 = Mth.lerp(f0, yBottom, yTop);
            float y1 = Mth.lerp(f1, yBottom, yTop);

            float env0 = Mth.sin(f0 * Mth.PI);
            float env1 = Mth.sin(f1 * Mth.PI);
            float w0 = halfWidth * (0.35f + 0.65f * env0);
            float w1 = halfWidth * (0.35f + 0.65f * env1);
            int a0 = toByte(alpha * env0);
            int a1 = toByte(alpha * env1);

            float c0 = Mth.cos(ang0), s0 = Mth.sin(ang0);
            float c1 = Mth.cos(ang1), s1 = Mth.sin(ang1);

            float x0 = c0 * rad0, z0 = s0 * rad0;
            float x1 = c1 * rad1, z1 = s1 * rad1;
            float out0 = w0 * 0.35f, out1 = w1 * 0.35f;

            putEntityVertex(vc, mat, norm, x0 - c0 * out0, y0 - w0, z0 - s0 * out0, f0, 0.0f, ri, gi, bi, a0, c0, 0, s0);
            putEntityVertex(vc, mat, norm, x1 - c1 * out1, y1 - w1, z1 - s1 * out1, f1, 0.0f, ri, gi, bi, a1, c1, 0, s1);
            putEntityVertex(vc, mat, norm, x1 + c1 * out1, y1 + w1, z1 + s1 * out1, f1, 1.0f, ri, gi, bi, a1, c1, 0, s1);
            putEntityVertex(vc, mat, norm, x0 + c0 * out0, y0 + w0, z0 + s0 * out0, f0, 1.0f, ri, gi, bi, a0, c0, 0, s0);
        }
    }

    private static void emitRibbonQuad(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                       Vec3 p0, Vec3 p1, Vec3 side0, Vec3 side1,
                                       float w0, float w1, float u0, float u1,
                                       float r, float g, float b, float a0, float a1) {
        int ri = toByte(r), gi = toByte(g), bi = toByte(b);
        int ai0 = toByte(a0), ai1 = toByte(a1);
        putEntityVertex(vc, mat, norm,
                (float) (p0.x - side0.x * w0), (float) (p0.y - side0.y * w0), (float) (p0.z - side0.z * w0),
                u0, 0.0f, ri, gi, bi, ai0, 0, 1, 0);
        putEntityVertex(vc, mat, norm,
                (float) (p1.x - side1.x * w1), (float) (p1.y - side1.y * w1), (float) (p1.z - side1.z * w1),
                u1, 0.0f, ri, gi, bi, ai1, 0, 1, 0);
        putEntityVertex(vc, mat, norm,
                (float) (p1.x + side1.x * w1), (float) (p1.y + side1.y * w1), (float) (p1.z + side1.z * w1),
                u1, 1.0f, ri, gi, bi, ai1, 0, 1, 0);
        putEntityVertex(vc, mat, norm,
                (float) (p0.x + side0.x * w0), (float) (p0.y + side0.y * w0), (float) (p0.z + side0.z * w0),
                u0, 1.0f, ri, gi, bi, ai0, 0, 1, 0);
    }

    private static void putEntityVertex(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                        float x, float y, float z, float u, float v,
                                        int r, int g, int b, int a,
                                        float nx, float ny, float nz) {
        putLitVertex(vc, mat, norm, x, y, z, u, v, r, g, b, a, LightTexture.FULL_BRIGHT, nx, ny, nz);
    }

    private static void putLitVertex(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                     float x, float y, float z, float u, float v,
                                     int r, int g, int b, int a, int light,
                                     float nx, float ny, float nz) {
        vc.vertex(mat, x, y, z)
                .color(r, g, b, a)
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, nx, ny, nz)
                .endVertex();
    }

    private static int toByte(float f) {
        return Mth.clamp((int) (f * 255.0f), 0, 255);
    }

    private static float easeInCubic(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        return c * c * c;
    }

    private static float easeOutCubic(float x) {
        float c = 1.0f - Mth.clamp(x, 0.0f, 1.0f);
        return 1.0f - c * c * c;
    }

    private static float easeInOutCubic(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        return c < 0.5f ? 4.0f * c * c * c : 1.0f - (float) Math.pow(-2.0f * c + 2.0f, 3.0) / 2.0f;
    }

    private static float easeOutBack(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        float c1 = 1.70158f;
        float c3 = c1 + 1.0f;
        float d = c - 1.0f;
        return 1.0f + c3 * d * d * d + c1 * d * d;
    }

    // =========================================================================
    //  VFX DATA STRUCTURES
    // =========================================================================

    private static final class HolyLightStrike {
        static final int DURATION_TICKS = 52; // 2.6 seconds
        final Vec3 pos;
        final List<HolyMote> motes;
        int ageTicks = 0;

        HolyLightStrike(Vec3 pos) {
            this.pos = pos;
            this.motes = new ArrayList<>(64);
            Random rng = new Random(Double.doubleToLongBits(pos.x * 31.0 + pos.z * 17.0 + System.nanoTime()));
            for (int i = 0; i < 64; i++) {
                boolean inner = i < 38;
                float startAng = rng.nextFloat() * Mth.TWO_PI;
                float startRad = inner ? (0.42f + rng.nextFloat() * 1.35f) : (1.35f + rng.nextFloat() * 2.25f);
                float radialVel = inner ? (0.45f + rng.nextFloat() * 1.15f) : (1.20f + rng.nextFloat() * 2.25f);
                float angularVel = (rng.nextBoolean() ? 1.0f : -1.0f) * (0.85f + rng.nextFloat() * 1.85f);
                float startY = 0.15f + rng.nextFloat() * (inner ? 24.0f : 1.8f);
                float riseSpeed = inner ? (2.6f + rng.nextFloat() * 5.0f) : (0.95f + rng.nextFloat() * 2.2f);
                float delaySec = 0.08f + rng.nextFloat() * 0.55f;
                float lifeSec = 1.05f + rng.nextFloat() * 1.15f;
                float size = 0.12f + rng.nextFloat() * 0.24f;
                float warmth = 0.90f + rng.nextFloat() * 0.10f;
                float blue = 0.58f + rng.nextFloat() * 0.38f;
                float twinkleFreq = 8.0f + rng.nextFloat() * 11.0f;
                this.motes.add(new HolyMote(startAng, startRad, radialVel, angularVel, startY, riseSpeed,
                        delaySec, lifeSec, size, warmth, blue, twinkleFreq));
            }
        }
    }

    private record HolyMote(
            float startAngle, float startRadius, float radialVel, float angularVel,
            float startY, float riseSpeed, float delaySec, float lifeSec,
            float size, float warmth, float blue, float twinkleFreq
    ) {}

    private static final class TimedChargePreview {
        final Vec3 pos;
        final int durationTicks;
        final boolean strikeOnEnd;
        int ageTicks = 0;

        TimedChargePreview(Vec3 pos, int durationTicks, boolean strikeOnEnd) {
            this.pos = pos;
            this.durationTicks = durationTicks;
            this.strikeOnEnd = strikeOnEnd;
        }
    }

    private static final class ShardTrail {
        private static final int MAX_POINTS = 12;
        final int variant;
        final Deque<Vec3> points = new ArrayDeque<>(MAX_POINTS + 1);
        long lastSeenTick = 0L;
        int fadeTicks = 0;

        ShardTrail(int variant) {
            this.variant = variant;
        }

        void push(Vec3 p) {
            if (!points.isEmpty() && points.peekLast().distanceToSqr(p) < 0.0025) return;
            points.addLast(p);
            while (points.size() > MAX_POINTS) {
                points.removeFirst();
            }
        }

        List<Vec3> snapshotWithHead(Vec3 liveHead) {
            List<Vec3> list = new ArrayList<>(points.size() + 1);
            list.addAll(points);
            if (liveHead != null && (list.isEmpty() || list.get(list.size() - 1).distanceToSqr(liveHead) > 1.0e-5)) {
                list.add(liveHead);
            }
            return list;
        }
    }

    private static final class ShardShatterBurst {
        static final int DURATION_TICKS = 16;
        final Vec3 origin;
        final List<GlassSplinter> splinters = new ArrayList<>(16);
        int ageTicks = 0;

        ShardShatterBurst(Vec3 origin, Vec3 incomingVel, int baseVariant) {
            this.origin = origin;
            Vec3 backDir = incomingVel.lengthSqr() > 1.0e-4 ? incomingVel.normalize().scale(-0.35) : Vec3.ZERO;
            Random rng = new Random(Double.doubleToLongBits(origin.x * 13.0 + origin.y * 7.0 + System.nanoTime()));
            for (int i = 0; i < 16; i++) {
                double theta = rng.nextDouble() * Math.PI * 2.0;
                double phi = (rng.nextDouble() - 0.35) * Math.PI;
                double spd = 0.14 + rng.nextDouble() * 0.24;
                Vec3 v = new Vec3(
                        Math.cos(theta) * Math.cos(phi) * spd + backDir.x * (0.4 + rng.nextDouble() * 0.6),
                        Math.sin(phi) * spd + 0.09 + rng.nextDouble() * 0.12 + backDir.y * 0.3,
                        Math.sin(theta) * Math.cos(phi) * spd + backDir.z * (0.4 + rng.nextDouble() * 0.6)
                );
                splinters.add(new GlassSplinter(
                        origin, v,
                        (baseVariant + i) & 3,
                        0.26f + rng.nextFloat() * 0.30f,
                        0.46f + rng.nextFloat() * 0.32f,
                        rng.nextFloat() * 360.0f, rng.nextFloat() * 360.0f, rng.nextFloat() * 360.0f,
                        (rng.nextFloat() - 0.5f) * 38.0f, (rng.nextFloat() - 0.5f) * 38.0f, (rng.nextFloat() - 0.5f) * 44.0f
                ));
            }
        }

        void tick() {
            ageTicks++;
            for (GlassSplinter sp : splinters) {
                sp.prevPos = sp.pos;
                sp.pos = sp.pos.add(sp.vel);
                sp.vel = new Vec3(sp.vel.x * 0.89, sp.vel.y * 0.89 - 0.022, sp.vel.z * 0.89);
                sp.rotX += sp.velRotX;
                sp.rotY += sp.velRotY;
                sp.rotZ += sp.velRotZ;
            }
        }
    }

    private static final class GlassSplinter {
        Vec3 prevPos;
        Vec3 pos;
        Vec3 vel;
        final int variant;
        final float scale;
        final float lifeSec;
        float rotX, rotY, rotZ;
        final float velRotX, velRotY, velRotZ;

        GlassSplinter(Vec3 start, Vec3 vel, int variant, float scale, float lifeSec,
                      float rotX, float rotY, float rotZ,
                      float velRotX, float velRotY, float velRotZ) {
            this.prevPos = start;
            this.pos = start;
            this.vel = vel;
            this.variant = variant;
            this.scale = scale;
            this.lifeSec = lifeSec;
            this.rotX = rotX;
            this.rotY = rotY;
            this.rotZ = rotZ;
            this.velRotX = velRotX;
            this.velRotY = velRotY;
            this.velRotZ = velRotZ;
        }
    }
}
