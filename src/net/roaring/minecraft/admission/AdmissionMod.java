package net.roaring.minecraft.admission;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLServerAboutToStartEvent;

@Mod(modid="temporaryadmission",name="Temporary Admission",version="0.2.0",acceptableRemoteVersions="*")
public final class AdmissionMod {
    @Mod.EventHandler
    public void serverAboutToStart(FMLServerAboutToStartEvent event) {
        try {
            Object server = event.getServer();
            Object manager = configurationManager(server);
            boolean enabled = AdmissionHook.validateRuntime(manager);
            if (enabled && !"true".equals(System.getProperty("temporaryadmission.mixin.applied"))) {
                throw new IllegalStateException("Required server login-gate Mixin was not applied.");
            }
            AdmissionHook.recoverPendingAtStartup(manager);
            if (enabled) {
                AdmissionHook.writeRuntimeReady(manager);
            }
        } catch (Throwable failure) {
            throw new RuntimeException(
                "Temporary admission startup validation/recovery failed; refusing server startup.",
                failure
            );
        }
    }

    private static Object configurationManager(Object server) throws Exception {
        String[] names = {"ah", "func_71203_ab", "getConfigurationManager"};
        for (String name : names) {
            try {
                return server.getClass().getMethod(name).invoke(server);
            } catch (NoSuchMethodException ignored) {
                // Try the name used by the next Minecraft mapping layer.
            }
        }
        throw new NoSuchMethodException("No public MinecraftServer configuration-manager accessor found");
    }
}
