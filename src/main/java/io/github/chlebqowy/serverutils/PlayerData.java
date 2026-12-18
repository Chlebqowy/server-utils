package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Per player: a chunk limit that replaces {@code max-chunks-player}, and notices waiting for the next join.
 * Saved in {@code data/serverutils/players.dat}. Server thread only.
 */
public final class PlayerData extends SavedData {
	private static final int MAX_NOTICES = 20;

	public record Entry(UUID id, String name, Optional<Integer> chunkLimit, List<String> notices) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(Entry::id),
			Codec.STRING.fieldOf("name").forGetter(Entry::name),
			Codec.INT.optionalFieldOf("chunk_limit").forGetter(Entry::chunkLimit),
			Codec.STRING.listOf().optionalFieldOf("notices", List.of()).forGetter(Entry::notices)
		).apply(i, Entry::new));

		public Entry {
			notices = List.copyOf(notices);
		}
	}

	private static final Codec<PlayerData> CODEC = Entry.CODEC.listOf().fieldOf("players").codec()
		.xmap(PlayerData::new, data -> List.copyOf(data.byId.values()));
	public static final SavedDataType<PlayerData> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "players"), () -> new PlayerData(List.of()), CODEC, null
	);

	private final Map<UUID, Entry> byId = new LinkedHashMap<>();

	private PlayerData(List<Entry> entries) {
		entries.forEach(entry -> byId.put(entry.id(), entry));
	}

	public static PlayerData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public Optional<Integer> chunkLimit(UUID player) {
		Entry entry = byId.get(player);
		return entry == null ? Optional.empty() : entry.chunkLimit();
	}

	public void setChunkLimit(UUID player, String name, Optional<Integer> limit) {
		Entry entry = byId.get(player);
		put(new Entry(player, name, limit, entry == null ? List.of() : entry.notices()));
	}

	/** Tells the player now if they are online, else when they next join. */
	public static void tell(MinecraftServer server, UUID player, String name, String message) {
		ServerPlayer online = server.getPlayerList().getPlayer(player);
		if (online != null) {
			online.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.YELLOW));
			return;
		}
		PlayerData data = get(server);
		Entry entry = data.byId.get(player);
		List<String> notices = new ArrayList<>(entry == null ? List.of() : entry.notices());
		notices.add(message);
		data.put(new Entry(player, name, entry == null ? Optional.empty() : entry.chunkLimit(),
			notices.subList(Math.max(0, notices.size() - MAX_NOTICES), notices.size())));
	}

	public List<String> notices(UUID player) {
		Entry entry = byId.get(player);
		return entry == null ? List.of() : entry.notices();
	}

	public static void deliverNotices(ServerPlayer player) {
		PlayerData data = get(player.level().getServer());
		Entry entry = data.byId.get(player.getUUID());
		if (entry == null || entry.notices().isEmpty()) {
			return;
		}
		MutableComponent message = ModCommands.title("While you were away:");
		entry.notices().forEach(notice -> message.append("\n").append(Component.literal(notice).withStyle(ChatFormatting.YELLOW)));
		player.sendSystemMessage(message);
		data.put(new Entry(entry.id(), player.getGameProfile().name(), entry.chunkLimit(), List.of()));
	}

	private void put(Entry entry) {
		if (entry.chunkLimit().isEmpty() && entry.notices().isEmpty()) {
			byId.remove(entry.id());
		} else {
			byId.put(entry.id(), entry);
		}
		setDirty();
	}
}
