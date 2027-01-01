package net.roaring.minecraft.admission;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class AdmissionTransformer implements IClassTransformer {
 private static final String OBF="oi",DEOBF="net.minecraft.server.management.ServerConfigurationManager";
 private static final String DESC="(Ljava/net/SocketAddress;Lcom/mojang/authlib/GameProfile;)Ljava/lang/String;";
 private static final String WHITELIST_OWNER="oi",WHITELIST_NAME="e";
 private static final String WHITELIST_DESC="(Lcom/mojang/authlib/GameProfile;)Z";
 private static final String OWNER="net/roaring/minecraft/admission/AdmissionHook";
 private static final String HOOK_DESC="(Ljava/lang/Object;Lcom/mojang/authlib/GameProfile;Ljava/net/SocketAddress;)Ljava/lang/String;";

 @Override public byte[] transform(String name,String transformedName,byte[] bytes){
  if(bytes==null)return null;
  if(!(OBF.equals(name)||OBF.equals(transformedName)||DEOBF.equals(name)||DEOBF.equals(transformedName)))return bytes;
  ClassNode node=new ClassNode(Opcodes.ASM5);new ClassReader(bytes).accept(node,0);int targetMethods=0,hookSites=0;
  for(Object item:node.methods){
   MethodNode method=(MethodNode)item;
   if(!DESC.equals(method.desc)||!("a".equals(method.name)||"allowUserToConnect".equals(method.name)||"func_148542_a".equals(method.name)))continue;
   targetMethods++;
   if(alreadyPatched(method))return bytes;
   MethodInsnNode whitelistCall=null;
   for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()){
    if(insn instanceof MethodInsnNode){
     MethodInsnNode call=(MethodInsnNode)insn;
     if((WHITELIST_OWNER.equals(call.owner)||node.name.equals(call.owner))&&(WHITELIST_NAME.equals(call.name)||"func_152607_e".equals(call.name)||"isWhitelisted".equals(call.name))&&WHITELIST_DESC.equals(call.desc)){
      if(whitelistCall!=null)throw new IllegalStateException("Multiple whitelist checks found in login gate");
      whitelistCall=call;
     }
    }
   }
   if(whitelistCall==null)throw new IllegalStateException("Vanilla whitelist decision not found in login gate");
   AbstractInsnNode profileLoad=previousCode(whitelistCall);
   AbstractInsnNode managerLoad=previousCode(profileLoad);
   if(!(profileLoad instanceof VarInsnNode)||((VarInsnNode)profileLoad).getOpcode()!=Opcodes.ALOAD||
      ((VarInsnNode)profileLoad).var!=2||
      !(managerLoad instanceof VarInsnNode)||((VarInsnNode)managerLoad).getOpcode()!=Opcodes.ALOAD||
      ((VarInsnNode)managerLoad).var!=0)
    throw new IllegalStateException("Unexpected bytecode around whitelist decision; refusing patch");

   // Inject before ALOAD 0 / ALOAD 2 for oi.e(profile), after the vanilla
   // player-ban branch. This prevents a banned player from being auto-whitelisted.
   InsnList hook=new InsnList();LabelNode vanilla=new LabelNode();
   hook.add(new VarInsnNode(Opcodes.ALOAD,0));
   hook.add(new VarInsnNode(Opcodes.ALOAD,2));
   hook.add(new VarInsnNode(Opcodes.ALOAD,1));
   hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,OWNER,"beforeWhitelist",HOOK_DESC,false));
   hook.add(new VarInsnNode(Opcodes.ASTORE,3));
   hook.add(new VarInsnNode(Opcodes.ALOAD,3));
   hook.add(new JumpInsnNode(Opcodes.IFNULL,vanilla));
   hook.add(new VarInsnNode(Opcodes.ALOAD,3));
   hook.add(new InsnNode(Opcodes.ARETURN));
   hook.add(vanilla);
   method.instructions.insertBefore(managerLoad,hook);hookSites++;
  }
  if(targetMethods!=1||hookSites!=1)
   throw new IllegalStateException("Expected exactly one login whitelist gate and hook site; found "+targetMethods+"/"+hookSites);
  ClassWriter writer=new SafeWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
  node.accept(writer);
  byte[] transformed=writer.toByteArray();
  System.setProperty("temporaryadmission.transformer.patched","true");
  return transformed;
 }
 private static AbstractInsnNode previousCode(AbstractInsnNode node){
  AbstractInsnNode p=node.getPrevious();
  while(p!=null&&p.getOpcode()<0)p=p.getPrevious();
  return p;
 }
 private static boolean alreadyPatched(MethodNode method){
  for(AbstractInsnNode i=method.instructions.getFirst();i!=null;i=i.getNext())
   if(i instanceof MethodInsnNode){MethodInsnNode c=(MethodInsnNode)i;if(OWNER.equals(c.owner)&&"beforeWhitelist".equals(c.name))return true;}
  return false;
 }
 private static final class SafeWriter extends ClassWriter{
  SafeWriter(int flags){super(flags);}
  @Override protected String getCommonSuperClass(String a,String b){return "java/lang/Object";}
 }
}
