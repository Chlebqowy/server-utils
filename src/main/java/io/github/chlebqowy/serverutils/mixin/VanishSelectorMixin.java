package io.github.chlebqowy.serverutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chlebqowy.serverutils.Vanish;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Commands like {@code /msg} answer players about a vanished players as if nobody by that name were online. */
@Mixin(EntitySelector.class)
abstract class VanishSelectorMixin {
	@ModifyReturnValue(method = "findPlayers", at = @At("RETURN"))
	private List<ServerPlayer> serverutils$hideViewers(List<ServerPlayer> found, CommandSourceStack source) {
		return Vanish.visibleTo(source, found);
	}

	@ModifyReturnValue(method = "findEntities", at = @At("RETURN"))
	private List<? extends Entity> serverutils$hideViewerEntities(List<? extends Entity> found, CommandSourceStack source) {
		return Vanish.visibleTo(source, found);
	}
}
