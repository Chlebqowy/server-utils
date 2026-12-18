package net.skinsrestorer.shared.listeners;

import net.skinsrestorer.shared.plugin.SRPlugin;
import net.skinsrestorer.shared.subjects.SRPlayer;

/**
 * Test stand-in for SkinsRestorer 15.12.6. The real handleConnect runs this check in its first lambda, compiled to
 * lambda$handleConnect$0, which is written out by hand here.
 */
public final class AdminInfoListenerAdapter {
	private final SRPlugin plugin = new SRPlugin();
	public int outdatedMessages;

	public void handleConnect(SRPlayer player) {
		lambda$handleConnect$0(player);
	}

	private void lambda$handleConnect$0(SRPlayer player) {
		if (plugin.isOutdated()) {
			outdatedMessages++;
		}
	}
}
