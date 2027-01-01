package net.roaring.minecraft.admission;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixins;
@IFMLLoadingPlugin.Name("TemporaryAdmission")
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(10000)
public final class AdmissionLoadingPlugin implements IFMLLoadingPlugin {
 @Override public String[] getASMTransformerClass(){return new String[0];}
 @Override public String getModContainerClass(){return null;}
 @Override public String getSetupClass(){return null;}
 @Override public void injectData(Map<String,Object> data){Mixins.addConfiguration("mixins.temporaryadmission.json");}
 @Override public String getAccessTransformerClass(){return null;}
}
