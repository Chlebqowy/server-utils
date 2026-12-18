package io.github.chlebqowy.serverutils.test.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.authlib.GameProfile;
import io.github.chlebqowy.serverutils.test.SkinsRestorerTests;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Does what SkinsRestorer 15.12.6 does to the login, and stops before the packet so no connection is needed. */
@Mixin(ServerLoginPacketListenerImpl.class)
abstract class SkinsRestorerStandInMixin {
	@WrapMethod(method = "finishLoginAndWaitForClient")
	private void serverutilsTest$swapProfile(GameProfile profile, Operation<Void> original) {
		original.call(SkinsRestorerTests.selected == null ? profile : SkinsRestorerTests.selected);
	}

	@Inject(
		method = "finishLoginAndWaitForClient",
		at = @At(value = "NEW", target = "net/minecraft/network/protocol/login/ClientboundLoginFinishedPacket"),
		cancellable = true
	)
	private void serverutilsTest$stop(GameProfile profile, CallbackInfo ci) {
		SkinsRestorerTests.packet = profile;
		ci.cancel();
	}
}
