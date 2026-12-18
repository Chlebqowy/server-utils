package io.github.chlebqowy.serverutils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Effects given with {@code /perm-effect}, by player. Saved in {@code data/serverutils/perm_effects.dat}. They are given
 * as infinite effects and given back after death, milk, totems and {@code /effect clear}. Server thread only.
 */
public final class PermEffects extends SavedData {
	/** @param amplifier strength minus one, as Minecraft counts it */
	public record Effect(Holder<MobEffect> effect, int amplifier) {
		static final Codec<Effect> CODEC = RecordCodecBuilder.create(i -> i.group(
			MobEffect.CODEC.fieldOf("effect").forGetter(Effect::effect),
			Codec.intRange(0, 255).fieldOf("amplifier").forGetter(Effect::amplifier)
		).apply(i, Effect::new));

		public int strength() {
			return amplifier + 1;
		}
	}

	public record Entry(UUID id, String name, List<Effect> effects) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(Entry::id),
			Codec.STRING.fieldOf("name").forGetter(Entry::name),
			Effect.CODEC.listOf().fieldOf("effects").forGetter(Entry::effects)
		).apply(i, Entry::new));

		public Entry {
			effects = List.copyOf(effects);
		}
	}

	private static final Codec<PermEffects> CODEC = Entry.CODEC.listOf().fieldOf("players").codec()
		.xmap(PermEffects::new, storage -> List.copyOf(storage.byId.values()));
	public static final SavedDataType<PermEffects> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ServerUtils.ID, "perm_effects"), () -> new PermEffects(List.of()), CODEC, null
	);

	private static int ticks;

	private final Map<UUID, Entry> byId = new LinkedHashMap<>();

	private PermEffects(List<Entry> entries) {
		entries.forEach(entry -> byId.put(entry.id(), entry));
	}

	public static PermEffects get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public Collection<Entry> all() {
		return byId.values();
	}

	public List<Effect> of(UUID player) {
		Entry entry = byId.get(player);
		return entry == null ? List.of() : entry.effects();
	}

	public @Nullable Effect find(UUID player, Holder<MobEffect> effect) {
		return of(player).stream().filter(e -> e.effect().equals(effect)).findFirst().orElse(null);
	}

	/** Adds the effect, or changes its strength. Returns the one it replaced. */
	public @Nullable Effect put(UUID player, String name, Effect effect) {
		Effect previous = find(player, effect.effect());
		List<Effect> effects = new ArrayList<>(of(player));
		effects.removeIf(e -> e.effect().equals(effect.effect()));
		effects.add(effect);
		byId.put(player, new Entry(player, name, effects));
		setDirty();
		return previous;
	}

	public @Nullable Effect remove(UUID player, Holder<MobEffect> effect) {
		Effect previous = find(player, effect);
		if (previous != null) {
			List<Effect> effects = new ArrayList<>(of(player));
			effects.remove(previous);
			if (effects.isEmpty()) {
				byId.remove(player);
			} else {
				byId.put(player, new Entry(player, byId.get(player).name(), effects));
			}
			setDirty();
		}
		return previous;
	}

	static void tick(MinecraftServer server) {
		if (++ticks >= Config.PERM_CHECK_TICKS.get()) {
			ticks = 0;
			applyAll(server);
		}
	}

	static void applyAll(MinecraftServer server) {
		server.getPlayerList().getPlayers().forEach(PermEffects::apply);
	}

	/** Gives the player any of their permanent effects that are missing, weaker or styled differently. */
	public static void apply(ServerPlayer player) {
		for (Effect effect : get(player.level().getServer()).of(player.getUUID())) {
			if (!Config.PERM_EFFECTS.get()) {
				takeAway(player, effect);
				continue;
			}
			boolean particles = Config.PERM_PARTICLES.get();
			boolean icon = Config.PERM_ICON.get();
			MobEffectInstance current = player.getEffect(effect.effect());
			// A stronger effect from a potion or beacon is left alone. Ours comes back when it runs out.
			if (current == null || current.getAmplifier() < effect.amplifier() || current.getAmplifier() == effect.amplifier()
				&& (!current.isInfiniteDuration() || current.isVisible() != particles || current.showIcon() != icon)) {
				player.addEffect(new MobEffectInstance(effect.effect(), MobEffectInstance.INFINITE_DURATION, effect.amplifier(), false, particles, icon));
			}
		}
	}

	/** Removes the effect from the player if it is the infinite one this gave, and leaves potions and beacons alone. */
	public static void takeAway(ServerPlayer player, Effect effect) {
		MobEffectInstance current = player.getEffect(effect.effect());
		if (current != null && current.isInfiniteDuration() && current.getAmplifier() == effect.amplifier()) {
			player.removeEffect(effect.effect());
		}
	}
}
