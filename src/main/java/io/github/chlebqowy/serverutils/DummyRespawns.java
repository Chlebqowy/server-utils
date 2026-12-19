package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Target dummies that died and are waiting to come back, at most one per owner. Saved in
 * {@code data/serverutils/dummy_respawns.dat}, so they also come back after a restart. Server thread only.
 */
public final class DummyRespawns extends SavedData {
	/** {@code at} is the game time from which it may come back, once its chunk is loaded. */
	public record Respawn(ResourceKey<Level> level, Vec3 pos, float yRot, UUID owner, Component name,
				   Map<EquipmentSlot, ItemStack> armor, ResolvableProfile skin, long at) {
		static final Codec<Respawn> CODEC = RecordCodecBuilder.create(i -> i.group(
			ResourceKey.codec(Registries.DIMENSION).fieldOf("level").forGetter(Respawn::level),
			Vec3.CODEC.fieldOf("pos").forGetter(Respawn::pos),
			Codec.FLOAT.fieldOf("y_rot").forGetter(Respawn::yRot),
			UUIDUtil.CODEC.fieldOf("owner").forGetter(Respawn::owner),
			ComponentSerialization.CODEC.fieldOf("name").forGetter(Respawn::name),
			Codec.unboundedMap(EquipmentSlot.CODEC, ItemStack.CODEC).fieldOf("armor").forGetter(Respawn::armor),
			ResolvableProfile.CODEC.fieldOf("skin").forGetter(Respawn::skin),
			Codec.LONG.fieldOf("at").forGetter(Respawn::at)
		).apply(i, Respawn::new));

		public Respawn {
			// Empty stacks can't be saved.
			armor = armor.entrySet().stream().filter(piece -> !piece.getValue().isEmpty())
				.collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
		}
	}

	private static final Codec<DummyRespawns> CODEC = Respawn.CODEC.listOf().fieldOf("respawns").codec()
		.xmap(DummyRespawns::new, data -> data.all());
	public static final SavedDataType<DummyRespawns> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "dummy_respawns"), () -> new DummyRespawns(List.of()), CODEC, null
	);

	private final Map<UUID, Respawn> byOwner = new LinkedHashMap<>();

	private DummyRespawns(List<Respawn> respawns) {
		respawns.forEach(respawn -> byOwner.put(respawn.owner(), respawn));
	}

	public static DummyRespawns get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	List<Respawn> all() {
		return List.copyOf(byOwner.values());
	}

	public @Nullable Respawn of(UUID owner) {
		return byOwner.get(owner);
	}

	void put(Respawn respawn) {
		byOwner.put(respawn.owner(), respawn);
		setDirty();
	}

	boolean remove(UUID owner) {
		boolean removed = byOwner.remove(owner) != null;
		if (removed) {
			setDirty();
		}
		return removed;
	}
}
