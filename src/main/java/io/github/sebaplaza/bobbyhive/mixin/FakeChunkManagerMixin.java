package io.github.sebaplaza.bobbyhive.mixin;

import de.johni0702.minecraft.bobby.FakeChunkManager;
import io.github.sebaplaza.bobbyhive.BobbyHive;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Bobby puts this string on the F3 screen in 1.21.11 and every 26.x version, so we add our stats to it.
@Mixin(value = FakeChunkManager.class, remap = false)
public abstract class FakeChunkManagerMixin {
    @Inject(method = "getDebugString", at = @At("RETURN"), cancellable = true)
    private void bobbyhive$debug(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(cir.getReturnValue() + " | " + BobbyHive.debugLine());
    }
}
