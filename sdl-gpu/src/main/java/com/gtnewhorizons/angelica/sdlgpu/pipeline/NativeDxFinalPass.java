package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxil.DxcCompiler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUColorTargetDescription;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.sdl.SDL_GPUSamplerCreateInfo;
import org.lwjgl.sdl.SDL_GPUShaderCreateInfo;
import org.lwjgl.sdl.SDL_GPUTextureCreateInfo;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.sdl.SDL_GPUViewport;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

/**
 * Native DirectX final pass: hand-written HLSL compiled to DXIL, sampled from the
 * regular final target and rendered into a ring of offscreen textures for presentation.
 *
 * SDL's D3D12 root signature binds fragment samplers/SRVs in space2 and fragment
 * uniforms in space3; using space0 here makes D3D12 reject the PSO with 0x80070057.
 */
public final class NativeDxFinalPass {
    private static final Logger LOG = LogManager.getLogger("Angelica-NativeDX");

    private static final int RING = 4;

    private static final String VS_HLSL = """
        struct VSOut {
            float4 pos : SV_Position;
            float2 uv  : TEXCOORD0;
        };

        VSOut vs_main(uint id : SV_VertexID) {
            float2 p = float2((id << 1) & 2, id & 2);
            VSOut o;
            o.pos = float4(p * float2(2.0, -2.0) + float2(-1.0, 1.0), 0.0, 1.0);
            o.uv = p;
            return o;
        }
        """;

    private static final String PS_HLSL = """
        Texture2D sceneTex : register(t0, space2);
        SamplerState sceneSampler : register(s0, space2);
        cbuffer FinalParams : register(b0, space3) {
            float4 params; // x = contrast amount, yz = resolution
        };

        float4 ps_main(float4 pos : SV_Position) : SV_Target0 {
            float2 uv = pos.xy / float2(params.y, params.z);
            float4 scene = sceneTex.Sample(sceneSampler, uv);
            float3 graded = saturate((scene.rgb - 0.5) * (1.0 + params.x) + 0.5);
            return float4(graded, scene.a);
        }
        """;

    private final Device device;
    private final FrameManager frameManager;
    private final FullscreenPass fullscreenPass;
    private final PipelineStore pipelineStore;
    private final long[] textures = new long[RING];
    private int width;
    private int height;
    private int ring;
    private long pipeline;
    private long sampler;
    private long vs;
    private long ps;
    private boolean failed;

    public NativeDxFinalPass(Device device, FrameManager frameManager, FullscreenPass fullscreenPass, PipelineStore pipelineStore) {
        this.device = device;
        this.frameManager = frameManager;
        this.fullscreenPass = fullscreenPass;
        this.pipelineStore = pipelineStore;
    }

    public boolean isEnabled() {
        return !failed
            && !Boolean.getBoolean("angelica.nativeDx.final.disable")
            && DxcCompiler.isAvailable()
            && device.supportsDxil();
    }

    public void render() {
        final FrameState f = frameManager.frame();
        if (!f.frameActive || !frameManager.finalTarget().hasContent() || !isEnabled()) return;
        if (!ensurePipeline()) return;
        final int w = frameManager.finalTarget().width();
        final int h = frameManager.finalTarget().height();
        if (w < 16 || h < 16) return;
        ensureTextures(w, h);
        final int slot = ring++ & (RING - 1);
        final long output = textures[slot];
        if (output == 0L) return;

        frameManager.endRenderPassForExternal();
        final long cb = frameManager.getCommandBuffer(f);
        if (cb == 0L) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long rp = beginRenderPass(cb, output, w, h);
            if (rp == 0L) {
                LOG.error("native DX final: SDL_BeginGPURenderPass failed: {}", SDLError.SDL_GetError());
                failed = true;
                return;
            }
            try {
                SDL_BindGPUGraphicsPipeline(rp, pipeline);
                SDL_SetGPUViewport(rp, SDL_GPUViewport.calloc(stack).x(0f).y(0f).w((float) w).h((float) h).min_depth(0f).max_depth(1f));
                SDL_SetGPUScissor(rp, SDL_Rect.calloc(stack).x(0).y(0).w(w).h(h));
                final SDL_GPUTextureSamplerBinding.Buffer binding = SDL_GPUTextureSamplerBinding.calloc(1, stack);
                binding.get(0).texture(frameManager.finalTarget().colorTexture()).sampler(sampler);
                SDL_BindGPUFragmentSamplers(rp, 0, binding);
                SDL_PushGPUFragmentUniformData(cb, 0, stack.floats(0.08f, (float) w, (float) h, 0f));
                SDL_DrawGPUPrimitives(rp, 3, 1, 0, 0);
            } finally {
                SDL_EndGPURenderPass(rp);
            }
        }
        frameManager.setPresentOverride(output, w, h);
    }

    private long beginRenderPass(long cb, long output, int w, int h) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer target = SDL_GPUColorTargetInfo.calloc(1, stack);
            target.get(0)
                .texture(output)
                .load_op(SDL_GPU_LOADOP_LOAD)
                .store_op(SDL_GPU_STOREOP_STORE)
                .clear_color(SDL_FColor.calloc(stack).r(0f).g(0f).b(0f).a(1f));
            return SDL_BeginGPURenderPass(cb, target, null);
        }
    }

    private boolean ensurePipeline() {
        if (pipeline != 0L) return true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (fullscreenPass.ensureVertexShaderForNativeDx() == 0L) return fail("vertex shader unavailable");
            ps = createShader(stack, PS_HLSL, "ps_main", SDL_GPU_SHADERSTAGE_FRAGMENT, "ps_6_0", 1, 1);
            if (ps == 0L) return fail("shader creation");
            sampler = SDL_CreateGPUSampler(device.getDevice(), SDL_GPUSamplerCreateInfo.calloc(stack)
                .min_filter(SDL_GPU_FILTER_LINEAR)
                .mag_filter(SDL_GPU_FILTER_LINEAR)
                .mipmap_mode(SDL_GPU_SAMPLERMIPMAPMODE_NEAREST)
                .address_mode_u(SDL_GPU_SAMPLERADDRESSMODE_CLAMP_TO_EDGE)
                .address_mode_v(SDL_GPU_SAMPLERADDRESSMODE_CLAMP_TO_EDGE)
                .address_mode_w(SDL_GPU_SAMPLERADDRESSMODE_CLAMP_TO_EDGE));
            if (sampler == 0L) return fail("sampler creation");

            final SDL_GPUColorTargetDescription.Buffer colors = SDL_GPUColorTargetDescription.calloc(1, stack);
            colors.get(0).format(frameManager.finalTarget().sdlFormat())
                .blend_state().enable_blend(false).color_write_mask((byte) 0xF).enable_color_write_mask(true);
            final SDL_GPUDepthStencilState depthStencil = SDL_GPUDepthStencilState.calloc(stack)
                .enable_depth_test(false).enable_depth_write(false).compare_op(SDL_GPU_COMPAREOP_ALWAYS);
            pipeline = fullscreenPass.createPipeline(pipelineStore, stack, ps, colors, 1, depthStencil, 0, "NativeDxFinalPass");
            if (pipeline <= 0L) {
                LOG.error("native DX final: pipeline details format={} ps={} sampler={}",
                    frameManager.finalTarget().sdlFormat(), ps, sampler);
                return fail("pipeline creation");
            }
            LOG.info("Native DX final pass ready (DXIL)");
            return true;
        }
    }

    private long createShader(MemoryStack stack, String hlsl, String entry, int stage, String profile, int samplers, int ubos) {
        final ByteBuffer dxil = DxcCompiler.compile(hlsl, entry, profile);
        try {
      
            final SDL_GPUShaderCreateInfo ci = SDL_GPUShaderCreateInfo.calloc(stack)
                .code(dxil)
                .entrypoint(stack.ASCII(entry))
                .format(SDL_GPU_SHADERFORMAT_DXIL)
                .stage(stage)
                .num_samplers(samplers)
                .num_uniform_buffers(ubos)
                .num_storage_buffers(0)
                .num_storage_textures(0);
            final long shader = SDL_CreateGPUShader(device.getDevice(), ci);
            if (shader == 0L) LOG.error("native DX final: SDL_CreateGPUShader failed: {}", SDLError.SDL_GetError());
            return shader;
        } finally {
            MemoryUtil.memFree(dxil);
        }
    }

    private void ensureTextures(int w, int h) {
        if (w == width && h == height && textures[0] != 0L) return;
        destroyTextures();
        width = w;
        height = h;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final int format = device.getSwapchainTextureFormat();
            for (int i = 0; i < RING; i++) {
                textures[i] = SDL_CreateGPUTexture(device.getDevice(), SDL_GPUTextureCreateInfo.calloc(stack)
                    .type(SDL_GPU_TEXTURETYPE_2D)
                    .format(format)
                    .usage(SDL_GPU_TEXTUREUSAGE_SAMPLER | SDL_GPU_TEXTUREUSAGE_COLOR_TARGET)
                    .width(w).height(h)
                    .layer_count_or_depth(1)
                    .num_levels(1)
                    .sample_count(SDL_GPU_SAMPLECOUNT_1));
                if (textures[i] == 0L) {
                    LOG.error("native DX final: offscreen texture creation failed: {}", SDLError.SDL_GetError());
                    failed = true;
                    return;
                }
            }
        }
    }

    private void destroyTextures() {
        for (int i = 0; i < RING; i++) {
            if (textures[i] != 0L) SDL_ReleaseGPUTexture(device.getDevice(), textures[i]);
            textures[i] = 0L;
        }
    }

    private boolean fail(String what) {
        failed = true;
        LOG.error("native DX final: {} failed: {}", what, SDLError.SDL_GetError());
        return false;
    }

    public void shutdown() {
        final long dev = device.getDevice();
        if (dev != 0L) {
            destroyTextures();
            if (sampler != 0L) SDL_ReleaseGPUSampler(dev, sampler);
            if (pipeline != 0L) SDL_ReleaseGPUGraphicsPipeline(dev, pipeline);
            if (vs != 0L) SDL_ReleaseGPUShader(dev, vs);
            if (ps != 0L) SDL_ReleaseGPUShader(dev, ps);
        }
        sampler = 0L;
        pipeline = 0L;
        vs = 0L;
        ps = 0L;
        failed = false;
    }
}
