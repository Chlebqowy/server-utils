package io.github.chlebqowy.serverutils.mixin;

import com.mojang.authlib.GameProfile;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.RemoteChatSession;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Should a client still be told about a vanished player, like by another mod, they aren't listed. */
@Mixin(targets = "net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry")
abstract class VanishTabListMixin {
	@ModifyArg(
		method = "<init>(Lnet/minecraft/server/level/ServerPlayer;)V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket$Entry;<init>(Ljava/util/UUID;Lcom/mojang/authlib/GameProfile;ZILnet/minecraft/world/level/GameType;Lnet/minecraft/network/chat/Component;ZILnet/minecraft/network/chat/RemoteChatSession$Data;)V"
		),
		index = 2
	)
	private static boolean serverutils$hideViewer(
		UUID id, GameProfile profile, boolean listed, int latency, GameType mode, Component name, boolean hat, int order, RemoteChatSession.Data chat
	) {
		return listed && !Vanish.isVanished(id);
	}
}
