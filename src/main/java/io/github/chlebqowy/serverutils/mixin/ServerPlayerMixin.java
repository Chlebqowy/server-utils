package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import io.github.chlebqowy.serverutils.Duel;
import io.github.chlebqowy.serverutils.Vanish;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	/** Vanilla sends no tab list name, so the client shows the team-formatted name. AFK players get a name with [AFK]. */
	@ModifyReturnValue(method = "getTabListDisplayName", at = @At("RETURN"))
	private @Nullable Component serverutils$afkTag(@Nullable Component name) {
		Component afk = Afk.tabListName((ServerPlayer) (Object) this);
		return afk != null ? afk : name;
	}

	/** Nobody is sent a vanished player. */
	@ModifyReturnValue(method = "broadcastToPlayer", at = @At("RETURN"))
	private boolean serverutils$hideVanished(boolean visible, ServerPlayer other) {
		return visible && !Vanish.isVanished((ServerPlayer) (Object) this);
	}

	/** A signed message from someone their client doesn't know disconnects it, so others get a vanished player's unsigned. */
	@ModifyVariable(method = "sendChatMessage", at = @At("HEAD"), argsOnly = true)
	private OutgoingChatMessage serverutils$chatFromVanished(OutgoingChatMessage message) {
		return message instanceof OutgoingChatMessage.Player signed && Vanish.isVanished(signed.message().sender())
			&& !signed.message().sender().equals(((ServerPlayer) (Object) this).getUUID()) ? new OutgoingChatMessage.Disguised(signed.content()) : message;
	}

	@ModifyReturnValue(method = "isInvulnerableTo", at = @At("RETURN"))
	private boolean serverutils$immune(boolean invulnerable, ServerLevel level, DamageSource source) {
		return invulnerable || Afk.isImmuneTo((ServerPlayer) (Object) this, source) || Vanish.isImmuneTo((ServerPlayer) (Object) this, source);
	}

	/** No death message for someone who isn't there. */
	@ModifyExpressionValue(
		method = "die",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gamerules/GameRules;get(Lnet/minecraft/world/level/gamerules/GameRule;)Ljava/lang/Object;", ordinal = 0)
	)
	private Object serverutils$dieSilently(Object showDeathMessage) {
		return Vanish.isVanished((ServerPlayer) (Object) this) ? Boolean.FALSE : showDeathMessage;
	}

	@Inject(method = "pushEntities", at = @At("HEAD"), cancellable = true)
	private void serverutils$pushNobody(CallbackInfo ci) {
		if (Vanish.isVanished((ServerPlayer) (Object) this)) {
			ci.cancel();
		}
	}

	@ModifyReturnValue(method = "canHarmPlayer", at = @At("RETURN"))
	private boolean serverutils$duelWithoutPvp(boolean allowed, Player target) {
		return allowed || Duel.areDueling((ServerPlayer) (Object) this, target);
	}
}
