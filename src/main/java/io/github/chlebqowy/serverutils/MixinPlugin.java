package io.github.chlebqowy.serverutils;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Leaves out the SkinsRestorer login fix unless SkinsRestorer is installed. The system property
 * {@code serverutils.skinsrestorer-patch=true} forces it on, which the game tests use.
 */
public final class MixinPlugin implements IMixinConfigPlugin {

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		// The login fix and the warning switches: only with SkinsRestorer, or its stand-ins in the game tests.
		if (mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1).startsWith("SkinsRestorer")) {
			return FabricLoader.getInstance().isModLoaded("skinsrestorer") || Boolean.getBoolean("serverutils.skinsrestorer-patch");
		}
		return true;
	}

	@Override
	public void onLoad(String mixinPackage) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
