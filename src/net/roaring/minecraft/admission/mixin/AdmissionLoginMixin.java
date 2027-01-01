package net.roaring.minecraft.admission.mixin;

import com.mojang.authlib.GameProfile;
import java.net.SocketAddress;
import net.roaring.minecraft.admission.AdmissionHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Server-only pre-whitelist admission hook.
 *
 * Priority 2000 deliberately places this injection after other modpack mixins which also target ServerConfigurationManager.
 */
@Mixin(
    targets = "net.minecraft.server.management.ServerConfigurationManager",
    priority = 2000,
    remap = false
)
public abstract class AdmissionLoginMixin {
    @Inject(
        method = "func_148542_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/ServerConfigurationManager;func_152607_e(Lcom/mojang/authlib/GameProfile;)Z",
            shift = At.Shift.BEFORE,
            remap = false
        ),
        cancellable = true,
        require = 1,
        remap = false
    )
    private void admission$beforeWhitelist(
        SocketAddress remote,
        GameProfile profile,
        CallbackInfoReturnable<String> callback
    ) {
        String denial = AdmissionHook.beforeWhitelist(this, profile, remote);
        if (denial != null) {
            callback.setReturnValue(denial);
        }
    }
}
