package io.github.chlebqowy.serverutils;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ServerUtils implements DedicatedServerModInitializer {
	public static final String ID = "serverutils";
	public static final String NAME = "Chlebqowy Server Utils";
	public static final Logger LOGGER = LoggerFactory.getLogger(NAME);

	@Override
	public void onInitializeServer() {
		Config.load();
		ChunkloadManager.registerTicketType();
		ViewPlayer.init();
		Vanish.init();

		CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) -> {
			ConfigCommand.register(dispatcher);
			CommandList.register(dispatcher);
			ChunkloadCommand.register(dispatcher);
			NameColors.register(dispatcher, context);
			SmallCaps.register(dispatcher);
			PermEffectCommand.register(dispatcher, context);
			Afk.register(dispatcher);
			Playtime.register(dispatcher);
			InvSee.register(dispatcher);
			Dummies.register(dispatcher, context);
			Votes.register(dispatcher);
			ViewPlayer.register(dispatcher);
			Duel.register(dispatcher);
			Vanish.register(dispatcher);
			Boatmobile.register(dispatcher);
		});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			Changelog.onServerStart(server);
			ChunkloadManager.start(server);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			ChunkloadManager.stop();
			Afk.clear();
			Dummies.clear();
			Votes.clear();
			ViewPlayer.clear();
			Duel.clear();
			Vanish.clear();
			Boatmobile.clear();
		});
		ServerPlayerEvents.LEAVE.register(Afk::leave);
		ServerPlayerEvents.LEAVE.register(ViewPlayer::leave);
		ServerPlayerEvents.LEAVE.register(Duel::leave);
		ServerPlayerEvents.LEAVE.register(Vanish::leave);
		ServerPlayerEvents.LEAVE.register(Boatmobile::leave);
		EntityTrackingEvents.START_TRACKING.register(ViewPlayer::startTracking);
		ServerEntityEvents.ENTITY_LOAD.register(Dummies::onLoad);
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> Dummies.onUnload(entity));
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> Dummies.allowDamage(entity, source));
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> Duel.allowDamage(entity, source));
		ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> Duel.allowDeath(entity, source));
		ServerLivingEntityEvents.AFTER_DEATH.register(Dummies::afterDeath);
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			ChunkloadManager.ifRunning(ChunkloadManager::tick);
			StringDupeLog.tick();
			PermEffects.tick(server);
			Afk.tick(server);
			Playtime.tick(server);
			Dummies.tick(server);
			Votes.tick(server);
			ViewPlayer.tick(server);
			Duel.tick(server);
			Vanish.tick(server);
		});
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> ChunkloadManager.ifRunning(manager -> manager.onChunkUnload(level, chunk)));
		ServerChunkEvents.CHUNK_UNLOAD.register(Boatmobile::onChunkUnload);
		ServerPlayerEvents.JOIN.register(player -> {
			InvSee.join(player);
			ViewPlayer.join(player);
			Vanish.join(player);
			PermEffects.apply(player);
			PlayerData.deliverNotices(player);
			Changelog.onJoin(player);
			Votes.join(player);
		});
		// Death clears every effect, so the new player object gets them back straight away.
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> PermEffects.apply(newPlayer));
	}

	/** Called after /server-utils changed a setting, so it applies without a restart. */
	static void applyConfig(MinecraftServer server) {
		ChunkloadManager.ifRunning(manager -> {
			manager.checkChests();
			manager.refresh();
		});
		PermEffects.applyAll(server);
		ModCommands.resendCommands(server);
	}
}
