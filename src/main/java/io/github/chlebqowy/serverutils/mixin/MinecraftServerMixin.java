package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chlebqowy.serverutils.ChunkloadManager;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Shadow
	private int emptyTicks;

	/** An empty server normally stops ticking after pause-when-empty-seconds, and chunkloads would stop with it. */
	@ModifyExpressionValue(
		method = "tickServer",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;pauseWhenEmptySeconds()I", ordinal = 0)
	)
	private int serverutils$stayAwake(int seconds) {
		if (!ChunkloadManager.keepsServerAwake()) {
			return seconds;
		}
		// Vanilla only saves the world when the counter hits the limit exactly, so a later pause has to count from zero.
		emptyTicks = 0;
		return 0;
	}
}
