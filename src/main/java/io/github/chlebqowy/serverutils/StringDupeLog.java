package io.github.chlebqowy.serverutils;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.level.Level;

/** One line the first time a farm dupes, then at most one summary per minute. Server thread only. */
public final class StringDupeLog {
	private static final int SUMMARY_TICKS = 20 * 60;
	private static final int MAX_ANNOUNCED = 1024;

	private static final Set<GlobalPos> announced = new HashSet<>();
	private static final Set<GlobalPos> activeHooks = new HashSet<>();
	private static int restoredCount;
	private static int ticks;

	private StringDupeLog() {
	}

	public static void restored(Level level, BlockPos hookPos) {
		if (!Config.STRING_DUPE_LOG.get()) {
			return;
		}
		GlobalPos hook = GlobalPos.of(level.dimension(), hookPos.immutable());
		restoredCount++;
		activeHooks.add(hook);
		if (announced.size() < MAX_ANNOUNCED && announced.add(hook)) {
			ServerUtils.LOGGER.info("String dupe working: hook at {} in {}",
				hookPos.toShortString(), level.dimension().identifier());
		}
	}

	static void tick() {
		if (++ticks < SUMMARY_TICKS) {
			return;
		}
		ticks = 0;
		if (restoredCount > 0) {
			ServerUtils.LOGGER.info("Last minute: {} string duped by {} tripwire line(s)",
				restoredCount, activeHooks.size());
			restoredCount = 0;
			activeHooks.clear();
		}
	}
}
