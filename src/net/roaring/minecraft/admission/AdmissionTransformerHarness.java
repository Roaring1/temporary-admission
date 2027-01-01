package net.roaring.minecraft.admission;
import java.io.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class AdmissionTransformerHarness {
 private static final String DESC="(Ljava/net/SocketAddress;Lcom/mojang/authlib/GameProfile;)Ljava/lang/String;";
 private static final String PROFILE_DESC="(Lcom/mojang/authlib/GameProfile;)Z";
 private static final String DEOBF="net.minecraft.server.management.ServerConfigurationManager";
 private static final String DEOBF_OWNER="net/minecraft/server/management/ServerConfigurationManager";

 public static void main(String[] args)throws Exception{
  if(args.length!=2)throw new IllegalArgumentException("usage: harness <server.jar> <output.class>");
  byte[] original;
  try(JarFile jar=new JarFile(args[0]);InputStream in=jar.getInputStream(new JarEntry("oi.class"))){original=readAll(in);}
  AdmissionTransformer transformer=new AdmissionTransformer();

  byte[] rawPatched=transformer.transform("oi",DEOBF,original);
  verify(rawPatched,"oi","e","op","a");
  if(transformer.transform("oi",DEOBF,rawPatched)!=rawPatched)throw new AssertionError("raw transformer is not idempotent");

  byte[] srgInput=remapForSrgTest(original);
  System.clearProperty("temporaryadmission.transformer.patched");
  byte[] srgPatched=transformer.transform(DEOBF,DEOBF,srgInput);
  verify(srgPatched,DEOBF_OWNER,"func_152607_e","net/minecraft/server/management/UserListBans","func_152702_a");
  if(transformer.transform(DEOBF,DEOBF,srgPatched)!=srgPatched)throw new AssertionError("SRG transformer is not idempotent");

  File out=new File(args[1]);try(FileOutputStream stream=new FileOutputStream(out)){stream.write(rawPatched);}
  System.out.println("PASS: raw obfuscated oi.a/oi.e pre-whitelist hook; idempotent.");
  System.out.println("PASS: SRG func_148542_a/func_152607_e pre-whitelist hook; idempotent.");
  System.out.println("Output: "+out.getCanonicalPath()+" ("+rawPatched.length+" bytes)");
 }

 private static byte[] remapForSrgTest(byte[] raw)throws Exception{
  ClassNode node=new ClassNode(Opcodes.ASM5);new ClassReader(raw).accept(node,0);
  node.name=DEOBF_OWNER;
  for(Object item:node.methods){
   MethodNode method=(MethodNode)item;
   if("a".equals(method.name)&&DESC.equals(method.desc))method.name="func_148542_a";
   for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()){
    if(!(insn instanceof MethodInsnNode))continue;
    MethodInsnNode call=(MethodInsnNode)insn;
    if("oi".equals(call.owner)&&"e".equals(call.name)&&PROFILE_DESC.equals(call.desc)){
     call.owner=DEOBF_OWNER;call.name="func_152607_e";
    }else if("op".equals(call.owner)&&"a".equals(call.name)&&PROFILE_DESC.equals(call.desc)){
     call.owner="net/minecraft/server/management/UserListBans";call.name="func_152702_a";
    }
   }
  }
  ClassWriter writer=new ClassWriter(0);node.accept(writer);return writer.toByteArray();
 }

 private static void verify(byte[] patched,String whitelistOwner,String whitelistName,String banOwner,String banName)throws Exception{
  ClassNode node=new ClassNode();new ClassReader(patched).accept(node,0);
  int calls=0,banIndex=-1,hookIndex=-1,whitelistIndex=-1;
  for(Object item:node.methods){
   MethodNode method=(MethodNode)item;
   if(!DESC.equals(method.desc))continue;
   int index=0;
   for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext(),index++){
    if(!(insn instanceof MethodInsnNode))continue;
    MethodInsnNode call=(MethodInsnNode)insn;
    if(banOwner.equals(call.owner)&&banName.equals(call.name)&&PROFILE_DESC.equals(call.desc))banIndex=index;
    if("net/roaring/minecraft/admission/AdmissionHook".equals(call.owner)&&"beforeWhitelist".equals(call.name)){calls++;hookIndex=index;}
    if(whitelistOwner.equals(call.owner)&&whitelistName.equals(call.name)&&PROFILE_DESC.equals(call.desc))whitelistIndex=index;
   }
  }
  if(calls!=1)throw new AssertionError("expected one hook call; got "+calls);
  if(!(banIndex>=0&&banIndex<hookIndex&&hookIndex<whitelistIndex))
   throw new AssertionError("hook must run after player-ban check and before whitelist decision: "+banIndex+"/"+hookIndex+"/"+whitelistIndex);
  if(!"true".equals(System.getProperty("temporaryadmission.transformer.patched")))throw new AssertionError("transformer activation marker missing");
 }

 private static byte[] readAll(InputStream in)throws Exception{
  byte[] buffer=new byte[8192];ByteArrayOutputStream out=new ByteArrayOutputStream();int n;
  while((n=in.read(buffer))>=0)out.write(buffer,0,n);return out.toByteArray();
 }
}
