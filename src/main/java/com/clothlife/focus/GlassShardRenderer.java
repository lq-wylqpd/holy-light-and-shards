package com.clothlife.focus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Custom 3D Arcaea-style Memory Glass Shard renderer.
 * Smoothly aligns each crystal shard along its live curved flight velocity vector
 * (and smoothly manifests during the brief halo hover before launch).
 */
public final class GlassShardRenderer extends EntityRenderer<GlassShardProjectile> {

    public GlassShardRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.shadowRadius = 0.0f;
    }

    @Override
    public ResourceLocation getTextureLocation(GlassShardProjectile entity) {
        return FocusVfxManager.TEX_ARCAEA_SHARD;
    }

    @Override
    public void render(GlassShardProjectile entity, float entityYaw, float partialTick,
                       PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        poseStack.pushPose();

        // Smoothly orient crystal tip (+Z) along velocity/aim vector
        Vec3 vel = entity.getDeltaMovement();
        float yaw;
        float pitch;
        if (vel.lengthSqr() > 1.0e-6) {
            double horiz = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
            float velYaw = (float) Math.toDegrees(Math.atan2(vel.x, vel.z));
            float velPitch = (float) -Math.toDegrees(Math.atan2(vel.y, horiz));
            float prevYaw = entity.yRotO;
            float prevPitch = -entity.xRotO;
            yaw = Mth.rotLerp(partialTick, prevYaw, velYaw);
            pitch = Mth.lerp(partialTick, prevPitch, velPitch);
        } else {
            yaw = Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
            pitch = -Mth.lerp(partialTick, entity.xRotO, entity.getXRot());
        }

        float age = entity.tickCount + partialTick;
        int delay = Math.max(1, entity.getLaunchDelay());
        boolean manifesting = age < delay;
        float spinSpeed = manifesting ? 5.0f : (10.5f + entity.getVariant() * 2.2f);
        float roll = entity.getRollSeed() + age * spinSpeed;

        // Crisp Arcaea crystal materialization pop-in during manifest hover
        float appear = Mth.clamp(age / Math.max(2.0f, delay * 0.75f), 0.15f, 1.0f);
        float scale = 0.25f + 0.75f * (1.0f - (1.0f - appear) * (1.0f - appear));

        poseStack.mulPose(Axis.YP.rotationDegrees(yaw));
        poseStack.mulPose(Axis.XP.rotationDegrees(pitch));
        poseStack.mulPose(Axis.ZP.rotationDegrees(roll));
        poseStack.scale(scale, scale, scale);

        int variant = entity.getVariant();
        int crystalLight = LightTexture.FULL_BRIGHT;

        // Pass 1: Faceted translucent Arcaea crystal body
        VertexConsumer body = bufferSource.getBuffer(FocusRenderTypes.crystalBody(FocusVfxManager.TEX_ARCAEA_SHARD));
        emitCrystalMesh(poseStack, body, variant, 0.86f, crystalLight, false);

        // Pass 2: Luminous prismatic edge shell (additive glow via gbuffers_spidereyes)
        poseStack.pushPose();
        poseStack.scale(1.06f, 1.06f, 1.04f);
        VertexConsumer edge = bufferSource.getBuffer(FocusRenderTypes.emissiveAdditive(FocusVfxManager.TEX_ARCAEA_EDGE));
        emitCrystalMesh(poseStack, edge, variant, manifesting ? 0.96f : 0.88f, LightTexture.FULL_BRIGHT, true);
        poseStack.popPose();

        // Pass 3: Delicate luminous inner diamond core (Arcaea Zero white-rose crystal heart)
        poseStack.pushPose();
        poseStack.scale(0.38f, 0.38f, 0.42f);
        emitCoreDiamond(poseStack, edge, variant == 0 || variant == 3);
        poseStack.popPose();

        poseStack.popPose();
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    static void emitCrystalMesh(PoseStack poseStack, VertexConsumer vc, int variant,
                                float alpha, int light, boolean isAdditiveEdge) {
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        int ai = Mth.clamp((int) (alpha * 255.0f), 0, 255);

        switch (variant & 3) {
            case 1 -> {
                Vector3f tip  = new Vector3f( 0.00f,  0.005f,  0.66f);
                Vector3f tail = new Vector3f( 0.00f, -0.005f, -0.46f);
                Vector3f[] belt = {
                        new Vector3f( 0.105f,  0.015f,  0.14f),
                        new Vector3f( 0.010f,  0.068f,  0.09f),
                        new Vector3f(-0.088f, -0.010f,  0.11f),
                        new Vector3f(-0.012f, -0.056f,  0.05f)
                };
                emitBipyramid(vc, mat, norm, tip, tail, belt, ai, light, isAdditiveEdge, 1);
            }
            case 2 -> {
                Vector3f tip  = new Vector3f( 0.02f,  0.01f,  0.54f);
                Vector3f tail = new Vector3f(-0.02f, -0.01f, -0.40f);
                Vector3f[] belt = {
                        new Vector3f( 0.165f, -0.025f,  0.06f),
                        new Vector3f(-0.035f,  0.115f,  0.14f),
                        new Vector3f(-0.130f, -0.055f,  0.02f)
                };
                emitBipyramid(vc, mat, norm, tip, tail, belt, ai, light, isAdditiveEdge, 2);
            }
            case 3 -> {
                Vector3f tip  = new Vector3f( 0.00f,  0.00f,  0.58f);
                Vector3f tail = new Vector3f( 0.01f,  0.00f, -0.38f);
                Vector3f[] belt = {
                        new Vector3f( 0.190f,  0.010f,  0.02f),
                        new Vector3f( 0.015f,  0.062f,  0.14f),
                        new Vector3f(-0.165f, -0.012f, -0.02f),
                        new Vector3f(-0.010f, -0.054f,  0.10f)
                };
                emitBipyramid(vc, mat, norm, tip, tail, belt, ai, light, isAdditiveEdge, 3);
            }
            default -> {
                Vector3f tip  = new Vector3f( 0.00f,  0.00f,  0.58f);
                Vector3f tail = new Vector3f( 0.00f,  0.00f, -0.42f);
                Vector3f[] belt = {
                        new Vector3f( 0.155f,  0.012f,  0.10f),
                        new Vector3f( 0.008f,  0.082f,  0.06f),
                        new Vector3f(-0.128f, -0.010f,  0.04f),
                        new Vector3f(-0.010f, -0.070f,  0.09f)
                };
                emitBipyramid(vc, mat, norm, tip, tail, belt, ai, light, isAdditiveEdge, 0);
            }
        }
    }

    private static void emitBipyramid(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                      Vector3f tip, Vector3f tail, Vector3f[] belt,
                                      int alpha, int light, boolean isAdditiveEdge, int variant) {
        int sides = belt.length;
        for (int i = 0; i < sides; i++) {
            Vector3f a = belt[i];
            Vector3f b = belt[(i + 1) % sides];
            int[] frontCol = facetColor(i, true, isAdditiveEdge, variant);
            int[] backCol = facetColor(i, false, isAdditiveEdge, variant);
            emitTriAsQuad(vc, mat, norm, tip, a, b, frontCol[0], frontCol[1], frontCol[2], alpha, light);
            emitTriAsQuad(vc, mat, norm, tail, b, a, backCol[0], backCol[1], backCol[2], alpha, light);
        }
    }

    private static int[] facetColor(int facetIdx, boolean front, boolean edgePass, int variant) {
        if (edgePass) {
            return switch ((facetIdx + variant) % 3) {
                case 0 -> new int[]{245, 252, 255};
                case 1 -> new int[]{188, 236, 255};
                default -> new int[]{220, 206, 255};
            };
        }
        if (front) {
            return switch ((facetIdx + variant) % 4) {
                case 0 -> new int[]{248, 252, 255};
                case 1 -> new int[]{206, 240, 255};
                case 2 -> new int[]{230, 220, 255};
                default -> new int[]{255, 240, 248};
            };
        } else {
            return switch ((facetIdx + variant) % 4) {
                case 0 -> new int[]{214, 238, 255};
                case 1 -> new int[]{186, 224, 252};
                case 2 -> new int[]{210, 198, 248};
                default -> new int[]{236, 228, 252};
            };
        }
    }

    private static void emitCoreDiamond(PoseStack poseStack, VertexConsumer vc, boolean roseTint) {
        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        Vector3f tip  = new Vector3f(0.0f, 0.0f,  0.55f);
        Vector3f tail = new Vector3f(0.0f, 0.0f, -0.40f);
        Vector3f[] belt = {
                new Vector3f( 0.14f,  0.00f, 0.05f),
                new Vector3f( 0.00f,  0.09f, 0.05f),
                new Vector3f(-0.14f,  0.00f, 0.05f),
                new Vector3f( 0.00f, -0.09f, 0.05f)
        };
        int r = roseTint ? 255 : 235;
        int g = roseTint ? 196 : 248;
        int b = roseTint ? 222 : 255;
        int a = 210;
        for (int i = 0; i < 4; i++) {
            Vector3f v0 = belt[i];
            Vector3f v1 = belt[(i + 1) % 4];
            emitTriAsQuad(vc, mat, norm, tip, v0, v1, r, g, b, a, LightTexture.FULL_BRIGHT);
            emitTriAsQuad(vc, mat, norm, tail, v1, v0, r, g, b, a, LightTexture.FULL_BRIGHT);
        }
    }

    private static void emitTriAsQuad(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                      Vector3f p0, Vector3f p1, Vector3f p2,
                                      int r, int g, int b, int a, int light) {
        float e1x = p1.x - p0.x, e1y = p1.y - p0.y, e1z = p1.z - p0.z;
        float e2x = p2.x - p0.x, e2y = p2.y - p0.y, e2z = p2.z - p0.z;
        float nx = e1y * e2z - e1z * e2y;
        float ny = e1z * e2x - e1x * e2z;
        float nz = e1x * e2y - e1y * e2x;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 1.0e-5f) {
            nx /= len;
            ny /= len;
            nz /= len;
        } else {
            nx = 0;
            ny = 1;
            nz = 0;
        }
        putVertex(vc, mat, norm, p0.x, p0.y, p0.z, 0.0f, 0.0f, r, g, b, a, light, nx, ny, nz);
        putVertex(vc, mat, norm, p1.x, p1.y, p1.z, 1.0f, 0.0f, r, g, b, a, light, nx, ny, nz);
        putVertex(vc, mat, norm, p2.x, p2.y, p2.z, 0.0f, 1.0f, r, g, b, a, light, nx, ny, nz);
        putVertex(vc, mat, norm, p2.x, p2.y, p2.z, 0.0f, 1.0f, r, g, b, a, light, nx, ny, nz);
    }

    private static void putVertex(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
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
}
