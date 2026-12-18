package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chlebqowy.serverutils.Config;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SkinsRestorer tells admins on every join that it is outdated when a newer release exists, even one for a newer
 * Minecraft version that this server can't run. The join check (a lambda in {@code handleConnect}) sees "not outdated"
 * while {@code skinsrestorer hide-update-warning} is on; the rest of SkinsRestorer still knows.
 */
@Pseudo
@Mixin(targets = "net.skinsrestorer.shared.listeners.AdminInfoListenerAdapter", remap = false)
abstract class SkinsRestorerOutdatedWarningMixin {
	@ModifyExpressionValue(method = "lambda$handleConnect$0", require = 0, remap = false,
		at = @At(value = "INVOKE", target = "Lnet/skinsrestorer/shared/plugin/SRPlugin;isOutdated()Z", remap = false))
	private boolean serverutils$hideOutdated(boolean outdated) {
		return outdated && !Config.SR_HIDE_UPDATE_WARNING.get();
	}
}
