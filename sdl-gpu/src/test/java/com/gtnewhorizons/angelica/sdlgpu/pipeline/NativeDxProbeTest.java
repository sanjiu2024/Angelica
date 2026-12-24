package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.RealDeviceExtension;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxil.DxcCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUColorTargetDescription;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.sdl.SDL_GPUGraphicsPipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUGraphicsPipelineTargetInfo;
import org.lwjgl.sdl.SDL_GPUMultisampleState;
import org.lwjgl.sdl.SDL_GPURasterizerState;
import org.lwjgl.sdl.SDL_GPUShaderCreateInfo;
import org.lwjgl.sdl.SDL_GPUVertexInputState;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.lwjgl.sdl.SDLGPU.*;

@ExtendWith(RealDeviceExtension.class)
@Tag("sdl-gpu-device")
class NativeDxProbeTest {
    private static final String VS = "struct VSOut { float4 pos : SV_Position; float2 uv : TEXCOORD0; };\n"
        + "VSOut vs_main(uint id : SV_VertexID) { float2 p = float2((id << 1) & 2, id & 2); VSOut o; o.pos = float4(p * float2(2.0, -2.0) + float2(-1.0, 1.0), 0.0, 1.0); o.uv = p; return o; }\n";

    private static final String PS_OLD = "Texture2D sceneTex : register(t0);\nSamplerState sceneSampler : register(s0);\n"
        + "cbuffer FinalParams : register(b0) { float4 params; };\n"
        + "float4 ps_main(float4 pos : SV_Position) : SV_Target0 { return sceneTex.Sample(sceneSampler, pos.xy / float2(params.y, params.z)); }\n";

    private static final String PS_NEW = "Texture2D sceneTex : register(t0, space2);\nSamplerState sceneSampler : register(s0, space2);\n"
        + "cbuffer FinalParams : register(b0, space3) { float4 params; };\n"
        + "float4 ps_main(float4 pos : SV_Position) : SV_Target0 { return sceneTex.Sample(sceneSampler, pos.xy / float2(params.y, params.z)); }\n";

    private static long shader(SdlTestRig rig, String hlsl, String entry, int stage, int samplers, int ubos) {
        final ByteBuffer code = DxcCompiler.compile(hlsl, entry, stage == SDL_GPU_SHADERSTAGE_VERTEX ? "vs_6_0" : "ps_6_0");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUShaderCreateInfo ci = SDL_GPUShaderCreateInfo.calloc(stack)
                .code(code)
                .entrypoint(stack.ASCII(entry))
                .format(SDL_GPU_SHADERFORMAT_DXIL)
                .stage(stage)
                .num_samplers(samplers)
                .num_uniform_buffers(ubos)
                .num_storage_buffers(0)
                .num_storage_textures(0);
            final long s = SDL_CreateGPUShader(rig.sdlHandle, ci);
            if (s == 0) System.out.println("shader failed: " + SDLError.SDL_GetError());
            return s;
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(code);
        }
    }

    private static long pipeline(SdlTestRig rig, long vs, long ps) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUColorTargetDescription.Buffer colors = SDL_GPUColorTargetDescription.calloc(1, stack);
            colors.get(0).format(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM).blend_state().enable_blend(false).color_write_mask((byte) 0xF).enable_color_write_mask(true);
            final SDL_GPUDepthStencilState ds = SDL_GPUDepthStencilState.calloc(stack).enable_depth_test(false).enable_depth_write(false).compare_op(SDL_GPU_COMPAREOP_ALWAYS);
            final SDL_GPURasterizerState raster = SDL_GPURasterizerState.calloc(stack).cull_mode(SDL_GPU_CULLMODE_NONE).front_face(SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE).fill_mode(SDL_GPU_FILLMODE_FILL);
            final SDL_GPUMultisampleState ms = SDL_GPUMultisampleState.calloc(stack).sample_count(SDL_GPU_SAMPLECOUNT_1);
            final SDL_GPUGraphicsPipelineTargetInfo ti = SDL_GPUGraphicsPipelineTargetInfo.calloc(stack).num_color_targets(1).color_target_descriptions(colors).depth_stencil_format(0).has_depth_stencil_target(false);
            final SDL_GPUVertexInputState vi = SDL_GPUVertexInputState.calloc(stack);
            final SDL_GPUGraphicsPipelineCreateInfo ci = SDL_GPUGraphicsPipelineCreateInfo.calloc(stack)
                .vertex_shader(vs).fragment_shader(ps).primitive_type(SDL_GPU_PRIMITIVETYPE_TRIANGLELIST)
                .rasterizer_state(raster).multisample_state(ms).depth_stencil_state(ds).target_info(ti).vertex_input_state(vi);
            final long p = SDL_CreateGPUGraphicsPipeline(rig.sdlHandle, ci);
            if (p == 0) System.out.println("pipeline failed: " + SDLError.SDL_GetError());
            return p;
        }
    }

    @Test
    void dxilPipelineNeedsSdlRegisterSpaces() {
        check(RealDeviceExtension.rig());
    }

    public static void main(String[] args) {
        final SdlTestRig rig = SdlTestRig.acquireRealDevice();
        try { check(rig); } finally { SdlTestRig.releaseRealDevice(); }
    }

    private static void check(SdlTestRig rig) {
        Assumptions.assumeTrue("direct3d12".equalsIgnoreCase(SDL_GetGPUDeviceDriver(rig.sdlHandle)));
        final long vs = shader(rig, VS, "vs_main", SDL_GPU_SHADERSTAGE_VERTEX, 0, 0);
        final long oldPs = shader(rig, PS_OLD, "ps_main", SDL_GPU_SHADERSTAGE_FRAGMENT, 1, 1);
        final long newPs = shader(rig, PS_NEW, "ps_main", SDL_GPU_SHADERSTAGE_FRAGMENT, 1, 1);
        assertNotEquals(0L, vs);
        assertNotEquals(0L, oldPs);
        assertNotEquals(0L, newPs);
        final long pOld = pipeline(rig, vs, oldPs);
        final long pNew = pipeline(rig, vs, newPs);
        System.out.println("pOld=" + pOld + " pNew=" + pNew);
        assertEquals(0L, pOld, "space0 HLSL reproduces the 0x80070057 failure");
        assertNotEquals(0L, pNew, "space2/space3 HLSL must create the D3D12 PSO");
        if (pNew != 0) SDL_ReleaseGPUGraphicsPipeline(rig.sdlHandle, pNew);
        SDL_ReleaseGPUShader(rig.sdlHandle, oldPs);
        SDL_ReleaseGPUShader(rig.sdlHandle, newPs);
        SDL_ReleaseGPUShader(rig.sdlHandle, vs);
    }
}
