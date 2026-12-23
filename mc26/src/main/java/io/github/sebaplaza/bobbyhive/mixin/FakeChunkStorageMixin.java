package io.github.sebaplaza.bobbyhive.mixin;

import de.johni0702.minecraft.bobby.FakeChunkStorage;
import io.github.sebaplaza.bobbyhive.BobbyHive;
import io.github.sebaplaza.bobbyhive.HiveStorage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

@Mixin(value = FakeChunkStorage.class, remap = false)
public abstract class FakeChunkStorageMixin implements HiveStorage {
    @Shadow @Final private Path directory;
    @Shadow @Final private boolean writeable;

    @Override
    public Path bobbyhive$directory() {
        return directory;
    }

    // Every chunk Bobby writes to its cache also goes to the LAN peers.
    @Inject(method = "save", at = @At("HEAD"))
    private void bobbyhive$share(ChunkPos pos, CompoundTag nbt, CallbackInfo ci) {
        if (writeable) {
            BobbyHive.onBobbySave(this, pos, nbt);
        }
    }
}
