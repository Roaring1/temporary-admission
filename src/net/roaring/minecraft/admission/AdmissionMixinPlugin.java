package net.roaring.minecraft.admission;

import java.util.List;
import java.util.Set;
import org.spongepowered.asm.lib.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Verifies that the server login-gate mixin was actually applied. */
public final class AdmissionMixinPlugin implements IMixinConfigPlugin {
    private static final String TARGET =
        "net.minecraft.server.management.ServerConfigurationManager";
    private static final String MIXIN =
        "net.roaring.minecraft.admission.mixin.AdmissionLoginMixin";

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return TARGET.equals(targetClassName) && MIXIN.equals(mixinClassName);
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(
        String targetClassName,
        ClassNode targetClass,
        String mixinClassName,
        IMixinInfo mixinInfo
    ) {
    }

    @Override
    public void postApply(
        String targetClassName,
        ClassNode targetClass,
        String mixinClassName,
        IMixinInfo mixinInfo
    ) {
        if (TARGET.equals(targetClassName) && MIXIN.equals(mixinClassName)) {
            System.setProperty("temporaryadmission.mixin.applied", "true");
        }
    }
}
