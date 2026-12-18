package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chlebqowy.serverutils.Config;
import io.github.chlebqowy.serverutils.StringDupeLog;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TripWireHookBlock.class)
abstract class TripWireHookBlockMixin {
	/**
	 * When a line changes between attached and detached, the hook writes back every string it
	 * remembers. Since 1.21.2 it first checks {@code is(TRIPWIRE) || is(TRIPWIRE_HOOK)} and skips
	 * string that is already gone. Ordinal 3 is the first half of that check; answering true
	 * makes the write unconditional again, as in 1.21.1. Turned off in the config, vanilla decides.
	 */
	@WrapOperation(
		method = "calculateState",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;is(Ljava/lang/Object;)Z",
			ordinal = 3
		)
	)
	private static boolean serverutils$alwaysRestoreString(
		BlockState current, Object tripwire, Operation<Boolean> original,
		@Local(argsOnly = true) Level level, @Local(argsOnly = true) BlockPos hookPos
	) {
		boolean vanilla = original.call(current, tripwire);
		if (vanilla || !Config.STRING_DUPE.get()) {
			return vanilla;
		}
		if (!current.is(Blocks.TRIPWIRE_HOOK)) {
			StringDupeLog.restored(level, hookPos);
		}
		return true;
	}
}
