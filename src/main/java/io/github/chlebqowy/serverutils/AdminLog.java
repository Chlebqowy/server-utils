package io.github.chlebqowy.serverutils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;

/**
 * {@code logs/server-utils-admin.log}: who changed the config, permanent effects, name colors of others, or other
 * players' chunkloads, and when. Read in game with {@code /server-utils log [lines]}. Over 5 MB it moves to
 * {@code server-utils-admin.1.log}, replacing the previous one.
 */
public final class AdminLog {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	private static final long MAX_BYTES = 5L << 20;

	private AdminLog() {
	}

	public static Path path() {
		return FabricLoader.getInstance().getGameDir().resolve("logs").resolve("server-utils-admin.log");
	}

	public static void log(CommandSourceStack source, String action) {
		log(source.getTextName(), action);
	}

	public static synchronized void log(String who, String action) {
		if (!Config.ADMIN_LOG.get()) {
			return;
		}
		String line = LocalDateTime.now().format(TIME) + " " + who + ": " + action.replace('\n', ' ') + "\n";
		try {
			Path path = path();
			Files.createDirectories(path.getParent());
			if (Files.exists(path) && Files.size(path) > MAX_BYTES) {
				Files.move(path, path.resolveSibling("server-utils-admin.1.log"), StandardCopyOption.REPLACE_EXISTING);
			}
			Files.writeString(path, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			ServerUtils.LOGGER.error("Could not write to the admin log: {}", e.getMessage());
		}
	}

	/** The last lines, oldest first. */
	public static synchronized List<String> tail(int lines) throws IOException {
		if (!Files.exists(path())) {
			return List.of();
		}
		List<String> all = Files.readAllLines(path(), StandardCharsets.UTF_8);
		return all.subList(Math.max(0, all.size() - lines), all.size());
	}
}
