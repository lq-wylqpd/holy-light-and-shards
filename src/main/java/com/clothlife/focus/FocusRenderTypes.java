package com.clothlife.focus;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.function.Function;

/**
 * Shader-safe custom RenderTypes for Holy Light and Arcaea Glass Shard 3D VFX.
 * <p>
 * Verified against Iris/Oculus + VanillaPlus shaders:
 * - {@code RENDERTYPE_EYES_SHADER} and {@code RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER}
 *   route through {@code gbuffers_spidereyes} ({@code overlay.fsh}) which discards only {@code alpha < 0.01},
 *   applies {@code rgb *= pi} for vivid HDR bloom, and respects additive/alpha GL blending.
 * - {@code RENDERTYPE_ENTITY_TRANSLUCENT_SHADER} routes through {@code gbuffers_entities} with full
 *   directional facet lighting and translucency (textures keep alpha >= 0.70 so nothing is discarded).
 */
public final class FocusRenderTypes extends RenderType {

    private FocusRenderTypes(String name, VertexFormat format, VertexFormat.Mode mode, int bufferSize,
                             boolean affectsCrumbling, boolean sortOnUpload, Runnable setup, Runnable clear) {
        super(name, format, mode, bufferSize, affectsCrumbling, sortOnUpload, setup, clear);
    }

    private static final Function<ResourceLocation, RenderType> EMISSIVE_ADDITIVE = Util.memoize(texture ->
            RenderType.create(
                    "focus_emissive_additive",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    true,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_EYES_SHADER)
                            .setTextureState(new TextureStateShard(texture, true, false))
                            // LIGHTNING_TRANSPARENCY uses SRC_ALPHA, ONE (matching VanillaPlus blend.gbuffers_spidereyes)
                            // so texture alpha gradients and smooth fade-outs blend identically in Vanilla & VanillaPlus!
                            .setTransparencyState(LIGHTNING_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setWriteMaskState(COLOR_WRITE)
                            .setOverlayState(OVERLAY)
                            .setLightmapState(LIGHTMAP)
                            .createCompositeState(false)
            ));

    private static final Function<ResourceLocation, RenderType> EMISSIVE_TRANSLUCENT = Util.memoize(texture ->
            RenderType.create(
                    "focus_emissive_translucent",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    true,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER)
                            .setTextureState(new TextureStateShard(texture, true, false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setWriteMaskState(COLOR_WRITE)
                            .setOverlayState(OVERLAY)
                            .setLightmapState(LIGHTMAP)
                            .createCompositeState(false)
            ));

    private static final Function<ResourceLocation, RenderType> CRYSTAL_BODY = Util.memoize(texture ->
            RenderType.create(
                    "focus_crystal_body",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    true,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(new TextureStateShard(texture, true, false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setWriteMaskState(COLOR_DEPTH_WRITE)
                            .setOverlayState(OVERLAY)
                            .setLightmapState(LIGHTMAP)
                            .createCompositeState(false)
            ));

    public static RenderType emissiveAdditive(ResourceLocation texture) {
        return EMISSIVE_ADDITIVE.apply(texture);
    }

    public static RenderType emissiveTranslucent(ResourceLocation texture) {
        return EMISSIVE_TRANSLUCENT.apply(texture);
    }

    public static RenderType crystalBody(ResourceLocation texture) {
        return CRYSTAL_BODY.apply(texture);
    }
}
