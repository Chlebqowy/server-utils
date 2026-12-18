package net.skinsrestorer.shared.listeners;

import net.skinsrestorer.shared.subjects.SRPlayer;

/** Test stand-in with the name and method signatures of SkinsRestorer 15.12.6, so the warning mixins apply to it. */
public final class OfflineModeWarningService {
	public int warnings;

	public void handleConnect(SRPlayer player) {
		warnings++;
	}
}
