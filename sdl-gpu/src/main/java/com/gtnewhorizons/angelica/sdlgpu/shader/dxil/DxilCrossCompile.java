package com.gtnewhorizons.angelica.sdlgpu.shader.dxil;

import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxbc.DxbcCrossCompile;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

public final class DxilCrossCompile {
    private static final CrossCompileCache CACHE = new CrossCompileCache("dxil",
        () -> CrossCompileUtil.spvcId() + '|' + DxcCompiler.toolchainId(), DxilCrossCompile::uncached);

    private DxilCrossCompile() {}

    public static CrossCompileCache.Output compile(ByteBuffer spirv, int glShaderType) {
        return CACHE.compile(spirv, glShaderType);
    }

    private static CrossCompileCache.Output uncached(ByteBuffer spirv, int glShaderType) {
        final String hlsl = DxbcCrossCompile.compileToHlsl(spirv, glShaderType);
        final String profile = profileFor(glShaderType);
        return new CrossCompileCache.Output(DxcCompiler.compile(hlsl, "main", profile), "main");
    }

    private static String profileFor(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return "vs_6_0";
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) return "ps_6_0";
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return "cs_6_0";
        throw new UnsupportedOperationException("Unsupported shader type for DXIL: 0x" + Integer.toHexString(glShaderType));
    }
}
