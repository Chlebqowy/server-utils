package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** A vanished players already seemed to leave, so really leaving says nothing. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class VanishLeaveMessageMixin {
	@Shadow
	public ServerPlayer player;

	@WrapWithCondition(
		method = "removePlayerFromWorld",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V")
	)
	private boolean serverutils$alreadyLeft(PlayerList players, Component message, boolean overlay) {
		return !Vanish.isVanished(player);
	}
}
