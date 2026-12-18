package io.github.chlebqowy.serverutils.test.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.test.TestPause;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class PauseWhenEmptyMixin {
	@ModifyReturnValue(method = "pauseWhenEmptySeconds", at = @At("RETURN"))
	private int serverutilsTest$pause(int seconds) {
		return TestPause.seconds;
	}
}
