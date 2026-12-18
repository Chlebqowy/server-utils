package io.github.chlebqowy.serverutils.mixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fix for SkinsRestorer 15.12.6 on 26.3 (https://github.com/SkinsRestorer/SkinsRestorer/issues/2162). SkinsRestorer
 * wraps this method and passes it the profile with the chosen skin, but the player is later built from
 * {@code authenticatedProfile}, so the skin was lost. Only applied when SkinsRestorer is installed, see
 * {@link io.github.chlebqowy.serverutils.MixinPlugin}.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
abstract class SkinsRestorerLoginMixin {
	@Shadow
	private GameProfile authenticatedProfile;

	// Runs inside SkinsRestorer's WrapMethod, after it picked the profile.
	@Inject(method = "finishLoginAndWaitForClient(Lcom/mojang/authlib/GameProfile;)V", at = @At("HEAD"))
	private void serverutils$keepSkinsRestorerProfile(GameProfile profile, CallbackInfo ci) {
		this.authenticatedProfile = profile;
	}
}
