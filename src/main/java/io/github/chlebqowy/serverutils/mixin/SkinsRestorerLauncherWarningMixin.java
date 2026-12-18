package io.github.chlebqowy.serverutils.mixin;

import io.github.chlebqowy.serverutils.Config;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * SkinsRestorer warns every offline-mode player once about third-party launchers that override skins. It can't tell
 * which launcher they use, so on most servers everyone gets it. Skipped while {@code skinsrestorer hide-launcher-warning}
 * is on. Only applied when SkinsRestorer is installed (see {@code MixinPlugin}); {@code require = 0} so that a later
 * SkinsRestorer with other internals shows its warning again rather than stopping the server.
 */
@Pseudo
@Mixin(targets = "net.skinsrestorer.shared.listeners.OfflineModeWarningService", remap = false)
abstract class SkinsRestorerLauncherWarningMixin {
	@Inject(method = "handleConnect", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void serverutils$hideLauncherWarning(CallbackInfo ci) {
		if (Config.SR_HIDE_LAUNCHER_WARNING.get()) {
			ci.cancel();
		}
	}
}
