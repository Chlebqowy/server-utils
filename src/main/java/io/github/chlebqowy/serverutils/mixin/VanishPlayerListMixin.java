package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clients of others never hear of vanished players, and names of online players leave them out. */
@Mixin(PlayerList.class)
abstract class VanishPlayerListMixin {
	@ModifyArg(
		method = "placeNewPlayer",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;createPlayerInitializing(Ljava/util/Collection;)Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;",
			ordinal = 0
		)
	)
	private Collection<ServerPlayer> serverutils$hideFromJoining(Collection<ServerPlayer> players) {
		return Vanish.visible(List.copyOf(players));
	}

	/** Whoever vanished before they left comes back without a word. */
	@Inject(method = "placeNewPlayer", at = @At("HEAD"))
	private void serverutils$stillVanished(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
		Vanish.joining(player);
	}

	@WrapWithCondition(
		method = "placeNewPlayer",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V")
	)
	private boolean serverutils$noJoinMessage(PlayerList players, Component message, boolean overlay, @Local(argsOnly = true) ServerPlayer player) {
		return !Vanish.isVanished(player);
	}

	@Inject(method = "broadcastAll(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
	private void serverutils$keepSecret(Packet<?> packet, CallbackInfo ci) {
		if (Vanish.keepSecret((PlayerList) (Object) this, packet)) {
			ci.cancel();
		}
	}

	/** The regular ping update. */
	@ModifyExpressionValue(
		method = "tick",
		at = @At(value = "FIELD", target = "Lnet/minecraft/server/players/PlayerList;players:Ljava/util/List;")
	)
	private List<ServerPlayer> serverutils$noPing(List<ServerPlayer> players) {
		return Vanish.visible(players);
	}

	/** Name suggestions and the query protocol. */
	@ModifyReturnValue(method = "getPlayerNamesArray", at = @At("RETURN"))
	private String[] serverutils$hideNames(String[] names) {
		List<String> hidden = Vanish.names();
		return hidden.isEmpty() ? names : Arrays.stream(names).filter(name -> !hidden.contains(name)).toArray(String[]::new);
	}
}
