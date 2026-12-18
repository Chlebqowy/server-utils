package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * All chunkloads of the world by name, ignoring case. Saved in {@code data/chunkload/chunkloads.dat}, where the
 * Chunkload mod kept them, so existing worlds keep their chunkloads.
 */
public final class ChunkloadStorage extends SavedData {
	private static final Codec<ChunkloadStorage> CODEC = Chunkload.CODEC.listOf().fieldOf("chunkloads").codec()
		.xmap(ChunkloadStorage::new, storage -> List.copyOf(storage.all()));
	public static final SavedDataType<ChunkloadStorage> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath("chunkload", "chunkloads"), () -> new ChunkloadStorage(List.of()), CODEC, null
	);

	private final Map<String, Chunkload> byName = new LinkedHashMap<>();

	private ChunkloadStorage(List<Chunkload> chunkloads) {
		chunkloads.forEach(chunkload -> byName.put(key(chunkload.name()), chunkload));
	}

	public Collection<Chunkload> all() {
		return byName.values();
	}

	public @Nullable Chunkload get(String name) {
		return byName.get(key(name));
	}

	public void put(Chunkload chunkload) {
		byName.put(key(chunkload.name()), chunkload);
		setDirty();
	}

	public void remove(String name) {
		byName.remove(key(name));
		setDirty();
	}

	private static String key(String name) {
		return name.toLowerCase(Locale.ROOT);
	}
}
