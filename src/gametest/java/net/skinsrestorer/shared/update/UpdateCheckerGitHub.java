package net.skinsrestorer.shared.update;

/** Test stand-in with the name and method signatures of SkinsRestorer 15.12.6, so the warning mixins apply to it. */
public class UpdateCheckerGitHub {
	public int banners;

	public void printUpdateAvailable(UpdateCause cause, String version, boolean downloaded) {
		banners++;
	}
}
