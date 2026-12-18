package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.Config;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The "A new version of SkinsRestorer is available" banner in the console, skipped like the join warning. */
@Pseudo
@Mixin(targets = "net.skinsrestorer.shared.update.UpdateCheckerGitHub", remap = false)
abstract class SkinsRestorerUpdateBannerMixin {
	@Inject(method = "printUpdateAvailable", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void serverutils$hideBanner(CallbackInfo ci) {
		if (Config.SR_HIDE_UPDATE_WARNING.get()) {
			ci.cancel();
		}
	}
}
