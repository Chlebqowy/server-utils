package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Afk;
import io.github.chlebqowy.serverutils.Duel;
import io.github.chlebqowy.serverutils.ViewPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	/** Vanilla sends no tab list name, so the client shows the team-formatted name. AFK players get a name with [AFK]. */
	@ModifyReturnValue(method = "getTabListDisplayName", at = @At("RETURN"))
	private @Nullable Component serverutils$afkTag(@Nullable Component name) {
		Component afk = Afk.tabListName((ServerPlayer) (Object) this);
		return afk != null ? afk : name;
	}

	/** Vanilla already hides spectators from everyone but other spectators. */
	@ModifyReturnValue(method = "broadcastToPlayer", at = @At("RETURN"))
	private boolean serverutils$hideViewer(boolean visible, ServerPlayer other) {
		return visible && !ViewPlayer.isViewing(((ServerPlayer) (Object) this).getUUID());
	}

	@ModifyReturnValue(method = "isInvulnerableTo", at = @At("RETURN"))
	private boolean serverutils$afkImmune(boolean invulnerable, ServerLevel level, DamageSource source) {
		return invulnerable || Afk.isImmuneTo((ServerPlayer) (Object) this, source);
	}

	@ModifyReturnValue(method = "canHarmPlayer", at = @At("RETURN"))
	private boolean serverutils$duelWithoutPvp(boolean allowed, Player target) {
		return allowed || Duel.areDueling((ServerPlayer) (Object) this, target);
	}
}
