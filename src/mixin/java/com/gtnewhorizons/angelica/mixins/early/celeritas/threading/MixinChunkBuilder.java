package com.gtnewhorizons.angelica.mixins.early.celeritas.threading;

import org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import org.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** ChunkJobQueue.isEmpty() 与 pollJob() 之间存在并发窗口；空 poll 时用无操作任务占位，避免 Objects.requireNonNull 崩溃。 */
@Mixin(value = ChunkBuilder.class, remap = false)
public abstract class MixinChunkBuilder {
    private static final ChunkJob ANGELICA_NOOP_JOB = new ChunkJob() {
        @Override public void execute(ChunkBuildContext context) {}
        @Override public boolean isStarted() { return true; }
        @Override public boolean isCancelled() { return true; }
        @Override public void setCancelled() {}
    };

    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Ljava/util/Objects;requireNonNull(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object angelica$guardNullPolledJob(Object job) {
        return job != null ? job : ANGELICA_NOOP_JOB;
    }
}
