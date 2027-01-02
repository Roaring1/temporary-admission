package net.roaring.minecraft.admission;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import java.io.*;
import java.lang.reflect.Method;
import java.lang.management.ManagementFactory;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

public final class AdmissionHook {
 private static final Gson GSON=new GsonBuilder().setPrettyPrinting().create();
 private static final Gson JSONL_GSON=new GsonBuilder().create();
 private static final String DENY="Temporary admission unavailable or closed. Please try again later.";
 private static final long HEARTBEAT_MAX_AGE_SECONDS=5L, CIDR_MAX_AGE_DAYS=30L;
 private static final Pattern USERNAME=Pattern.compile("[A-Za-z0-9_]{1,16}");
 private AdmissionHook(){}

 // Called at the beginning of oi.a(SocketAddress, GameProfile), after online
 // authentication and before the vanilla whitelist check. Null continues vanilla.
 public static synchronized String beforeWhitelist(Object manager,GameProfile profile,SocketAddress remote){
  Path root;
  try{root=Paths.get(System.getProperty("user.dir",".")).toRealPath();}
  catch(Exception e){return null;}
  Path configPath=root.resolve("listen-server.json");
  if(!Files.exists(configPath))return null; // no effect on other instances
  try{
   JsonObject config=readObject(configPath);
   String serverId=configuredServerId(config,root,true);
   if(serverId==null)return null;
   if(profile==null||profile.getId()==null||profile.getName()==null||
      !USERNAME.matcher(profile.getName()).matches())return DENY;
   String result=process(manager,profile,remote,root,serverId);
   return result;
  }catch(Throwable failure){
   safeLog(root,"hook_error","Pre-whitelist hook failed closed: "+failure.getClass().getSimpleName());
   return DENY;
  }
 }


 public static boolean validateRuntime(Object manager)throws Exception{
  Path root=Paths.get(System.getProperty("user.dir",".")).toRealPath();
  Path configPath=root.resolve("listen-server.json");
  if(!Files.exists(configPath))return false;
  JsonObject config=readObject(configPath);
  if(configuredServerId(config,root,true)==null)return false;
  if(!securityEnabled(root))throw new IOException("online-mode and white-list must both be true");
  Object whitelist=call(manager,"k");
  whitelistFile(whitelist,root);
  GameProfile probe=new GameProfile(new UUID(0L,0L),"AdmissionProbe");
  if(!(call(whitelist,"a",GameProfile.class,probe) instanceof Boolean))
   throw new IOException("whitelist membership API mismatch");
  if(!(call(manager,"g",GameProfile.class,probe) instanceof Boolean))
   throw new IOException("operator membership API mismatch");
  Object ipBans=call(manager,"i");
  if(!(call(ipBans,"a",SocketAddress.class,new InetSocketAddress("127.0.0.1",25565)) instanceof Boolean))
   throw new IOException("IP ban API mismatch");
  if(!(call(manager,"o") instanceof Number)||!(call(manager,"p") instanceof Number))
   throw new IOException("online/max player count API mismatch");
  return true;
 }

 public static void writeRuntimeReady(Object manager)throws Exception{
  Path root=Paths.get(System.getProperty("user.dir",".")).toRealPath();
  JsonObject config=readObject(root.resolve("listen-server.json"));
  String serverId=configuredServerId(config,root,true);
  if(serverId==null)return;
  if(!securityEnabled(root))throw new IOException("online-mode and white-list must both be true");
  if(!"true".equals(System.getProperty("temporaryadmission.mixin.applied")))
   throw new IOException("required server login-gate Mixin was not applied");
  String runtimeName=ManagementFactory.getRuntimeMXBean().getName();
  String pidText=runtimeName.split("@",2)[0];
  long pid;
  try{pid=Long.parseLong(pidText);}catch(NumberFormatException bad){throw new IOException("could not identify the running JVM PID",bad);}
  if(pid<=1)throw new IOException("invalid running JVM PID");
  Path dir=stateDirectory(root);
  Files.createDirectories(dir);restrictDir(dir);
  JsonObject marker=new JsonObject();
  marker.addProperty("schema_version",1);
  marker.addProperty("server_id",serverId);
  marker.addProperty("server_root",root.toString());
  marker.addProperty("pid",pid);
  marker.addProperty("jvm_started_at_ms",ManagementFactory.getRuntimeMXBean().getStartTime());
  marker.addProperty("started_at",Instant.now().toString());
  marker.addProperty("mixin_applied",true);
  marker.addProperty("security_verified",true);
  marker.addProperty("recovery_completed",true);
  writeAtomicJson(dir.resolve("runtime.json"),marker);
 }

 private static String process(Object manager,GameProfile profile,SocketAddress remote,Path root,String serverId)throws Exception{
  Path dir=stateDirectory(root);
  Path stateFile=dir.resolve("session.json");
  if(!Files.exists(stateFile))return null;
  Files.createDirectories(dir); restrictDir(dir);
  Path lockPath=dir.resolve("admission.lock");
  try(FileChannel lockChannel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);
      FileLock ignored=lockChannel.lock()){
   restrictFile(lockPath);
   JsonObject state;
   try{state=readObject(stateFile);}catch(Exception bad){return DENY;}
   if(!serverId.equals(str(state,"target_server"))||!root.toString().equals(str(state,"server_root")))return null;
   if(array(state,"reservations").size()>0){recoverPendingLocked(manager,state,stateFile,dir,root);return null;}
   Object whitelist=call(manager,"k");
   if(Boolean.TRUE.equals(call(whitelist,"a",GameProfile.class,profile)))return null;
   if(Boolean.TRUE.equals(call(manager,"g",GameProfile.class,profile)))return null;
   if(!"active".equals(str(state,"status")))return null;
   long now=System.currentTimeMillis(),deadline=epoch(state,"deadline"),heartbeat=epoch(state,"heartbeat_at");
   if(deadline<=now){close(state,stateFile,dir,"timeout");return DENY;}
   if(heartbeat<=0||now-heartbeat>HEARTBEAT_MAX_AGE_SECONDS*1000L){close(state,stateFile,dir,"timer_worker_lost");return DENY;}
   if(!securityEnabled(root)){close(state,stateFile,dir,"server_security_configuration_changed");return DENY;}

   Object ipBans=call(manager,"i");
   if(Boolean.TRUE.equals(call(ipBans,"a",SocketAddress.class,remote)))return null;
   int online=((Number)call(manager,"o")).intValue();
   int maximum=((Number)call(manager,"p")).intValue();
   if(online>=maximum)return "The server is full!";
   JsonArray admissions=array(state,"admissions"),reservations=array(state,"reservations");
   String uuid=profile.getId().toString();
   for(JsonElement item:admissions)if(item.isJsonObject()&&uuid.equals(str(item.getAsJsonObject(),"uuid")))return null;
   for(JsonElement item:reservations)if(item.isJsonObject()&&uuid.equals(str(item.getAsJsonObject(),"uuid")))return DENY;
   int requested=integer(state,"requested_count");
   if(requested<1||requested>50)return DENY;
   if(admissions.size()+reservations.size()>=requested){close(state,stateFile,dir,"admission_limit_reached");return DENY;}

   JsonObject reservation=new JsonObject();
   reservation.addProperty("uuid",uuid);reservation.addProperty("username",profile.getName());
   reservation.addProperty("reserved_at",Instant.ofEpochMilli(now).toString());
   reservations.add(reservation);state.add("reservations",reservations);
   writeAtomicJson(stateFile,state); // reserve the unique slot before file mutation

   Source source=source(remote,dir.resolve("trusted-proxy-cidrs.json"));
   Path whitelistFile=whitelistFile(whitelist,root);
   Path backup=null;
   try{
    backup=createWhitelistBackup(whitelistFile);
    JsonObject backedUpState=readObject(stateFile);
    setReservationBackup(backedUpState,uuid,backup.toString());
    writeAtomicJson(stateFile,backedUpState); // durable recovery pointer before whitelist mutation
    atomicWhitelistAdd(whitelistFile,profile);
    long afterWrite=System.currentTimeMillis();
    if(epoch(backedUpState,"deadline")<=afterWrite||
       afterWrite-epoch(backedUpState,"heartbeat_at")>HEARTBEAT_MAX_AGE_SECONDS*1000L||
       !securityEnabled(root))
     throw new IOException("admission window expired or its timer/security guard became stale during whitelist update");
    call(whitelist,"g"); // reload manager from the atomically replaced file
    if(!Boolean.TRUE.equals(call(whitelist,"a",GameProfile.class,profile)))
     throw new IOException("whitelist manager did not reload the authenticated profile");

    // The session file itself is the authoritative durable record. If its
    // commit fails, roll back the whitelist before returning a denial.
    JsonObject committed=readObject(stateFile);
    JsonArray committedAdmissions=array(committed,"admissions");
    JsonObject admitted=admissionRecord(committed,profile,source,now);
    committedAdmissions.add(admitted);committed.add("admissions",committedAdmissions);
    removeReservation(committed,uuid);
    if(committedAdmissions.size()>=requested){
     committed.addProperty("status","closed");
     committed.addProperty("closed_at",Instant.ofEpochMilli(now).toString());
     committed.addProperty("close_reason","admission_limit_reached");
    }
    writeAtomicJson(stateFile,committed);
    try{Files.deleteIfExists(backup);}catch(Exception cleanupFailure){
     safeLog(root,"backup_cleanup_error","Committed whitelist backup could not be removed; inspect the server-root backup files.");
    }
    try{appendRecord(dir,admitted);}catch(Exception recordMirrorFailure){
     safeLog(root,"record_mirror_error","Admission is durable in session.json; JSONL mirror failed.");
    }
    if("closed".equals(str(committed,"status"))){
     try{appendRecord(dir,closeRecord(committed,"admission_limit_reached"));}catch(Exception ignoredMirror){}
    }
    return null; // vanilla continues and its whitelist check now succeeds
   }catch(Throwable failure){
    boolean rollbackVerified=backup==null;
    if(backup!=null){
     try{
      restoreBackup(backup,whitelistFile);call(whitelist,"g");
      if(Boolean.TRUE.equals(call(whitelist,"a",GameProfile.class,profile)))
       throw new IOException("authenticated profile remains in whitelist after rollback");
      rollbackVerified=true;
      try{Files.deleteIfExists(backup);}catch(Exception ignoredCleanup){}
     }catch(Throwable rollback){safeLog(root,"rollback_error",rollback.getClass().getSimpleName());}
    }
    try{
     JsonObject failed=readObject(stateFile);
     if(rollbackVerified){
      removeReservation(failed,uuid);
      appendRecord(dir,failureRecord(failed,profile,source,"failed","whitelist_or_session_commit_failed"));
     }else{
      // Keep the durable reservation and backup pointer so the next login or
      // startup must retry recovery; never forget an uncertain whitelist write.
      failed.addProperty("status","closed");
      failed.addProperty("closed_at",Instant.now().toString());
      failed.addProperty("close_reason","rollback_requires_recovery");
     }
     writeAtomicJson(stateFile,failed);
    }catch(Throwable stateFailure){safeLog(root,"state_rollback_error",stateFailure.getClass().getSimpleName());}
    return DENY;
   }
  }
 }

 private static final class Source{
  String classification="unknown",sourceIp,proxyIp,endpoint;
 }
 private static Source source(SocketAddress remote,Path cidrFile){
  Source s=new Source();
  if(!(remote instanceof InetSocketAddress))return s;
  InetSocketAddress socket=(InetSocketAddress)remote;InetAddress address=socket.getAddress();
  if(address==null)return s;
  String ip=address.getHostAddress();s.endpoint=ip+":"+socket.getPort();
  CidrResult result=classify(cidrFile,address);
  if(result.proxy){s.classification="trusted_proxy_observed";s.proxyIp=ip;}
  else if(result.verified){s.classification="direct";s.sourceIp=ip;}
  return s;
 }
 private static JsonObject admissionRecord(JsonObject state,GameProfile profile,Source source,long now){
  JsonObject r=new JsonObject();r.addProperty("username",profile.getName());r.addProperty("uuid",profile.getId().toString());
  r.addProperty("timestamp",Instant.ofEpochMilli(now).toString());r.addProperty("target_server",str(state,"target_server"));
  r.addProperty("session_id",str(state,"session_id"));r.addProperty("source_classification",source.classification);
  if(source.sourceIp!=null)r.addProperty("source_ip",source.sourceIp);
  if(source.proxyIp!=null)r.addProperty("proxy_observed_peer_ip_not_client_ip",source.proxyIp);
  if(source.endpoint!=null)r.addProperty("observed_endpoint",source.endpoint);
  r.addProperty("admission_result","admitted");
  r.addProperty("source_ip_reviewed_and_approved_for_direct_firewall_access",false);
  return r;
 }
 private static JsonObject failureRecord(JsonObject state,GameProfile p,Source s,String result,String detail){
  JsonObject r=new JsonObject();r.addProperty("username",p.getName());r.addProperty("uuid",p.getId().toString());
  r.addProperty("timestamp",Instant.now().toString());r.addProperty("target_server",str(state,"target_server"));
  r.addProperty("session_id",str(state,"session_id"));r.addProperty("source_classification",s.classification);
  if(s.sourceIp!=null)r.addProperty("source_ip",s.sourceIp);
  if(s.proxyIp!=null)r.addProperty("proxy_observed_peer_ip_not_client_ip",s.proxyIp);
  r.addProperty("admission_result",result);r.addProperty("detail",detail);
  r.addProperty("source_ip_reviewed_and_approved_for_direct_firewall_access",false);return r;
 }
 private static void removeReservation(JsonObject state,String uuid)throws IOException{
  JsonArray next=new JsonArray();for(JsonElement item:array(state,"reservations"))
   if(!item.isJsonObject()||!uuid.equals(str(item.getAsJsonObject(),"uuid")))next.add(item);
  state.add("reservations",next);
 }
 private static Path whitelistFile(Object whitelist,Path root)throws Exception{
  Object value=call(whitelist,"c");if(!(value instanceof File))throw new IOException("whitelist file accessor failed");
  Path p=((File)value).toPath().toRealPath();
  if(!root.equals(p.getParent())||!"whitelist.json".equals(p.getFileName().toString()))
   throw new IOException("whitelist path must be the server-root whitelist.json file");
  return p;
 }
 public static void recoverPendingAtStartup(Object manager)throws Exception{
  // Recovery is independent of the optional admission-enable config. A config
  // may have been disabled or removed after a crash, but a pending whitelist
  // transaction must still be repaired before this server accepts connections.
  Path root=Paths.get(System.getProperty("user.dir",".")).toRealPath();
  Path dir=stateDirectory(root);
  Path stateFile=dir.resolve("session.json");
  if(!Files.exists(stateFile))return;
  Files.createDirectories(dir);restrictDir(dir);
  Path lockPath=dir.resolve("admission.lock");
  try(FileChannel channel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);
      FileLock ignored=channel.lock()){
   restrictFile(lockPath);
   JsonObject state=readObject(stateFile);
   if(!root.toString().equals(str(state,"server_root")))return;
   if(array(state,"reservations").size()>0)recoverPendingLocked(manager,state,stateFile,dir,root);
  }
 }

 private static void recoverPendingLocked(Object manager,JsonObject state,Path stateFile,Path dir,Path root)throws Exception{
  JsonArray pending=array(state,"reservations");
  if(pending.size()==0)return;
  if(pending.size()!=1)throw new IOException("multiple interrupted reservations; refusing automatic recovery");
  JsonObject reservation=pending.get(0).getAsJsonObject();
  String uuid=str(reservation,"uuid"),username=str(reservation,"username"),backupPath=str(reservation,"backup_path");
  if(uuid==null||username==null)throw new IOException("interrupted reservation lacks authenticated identity");
  Object whitelist=call(manager,"k");
  Path file=whitelistFile(whitelist,root);
  Path backup=null;
  if(backupPath!=null){
   Path candidate=Paths.get(backupPath);
   if(!candidate.isAbsolute()||!root.equals(candidate.normalize().getParent())||
      !candidate.getFileName().toString().startsWith("whitelist.json.bak-listen-"))
    throw new IOException("pending reservation backup path is outside the Minecraft whitelist directory");
   if(Files.exists(candidate)){
    backup=candidate.toRealPath();
    if(!root.equals(backup.getParent())||
       !backup.getFileName().toString().startsWith("whitelist.json.bak-listen-"))
     throw new IOException("pending backup resolves outside the Minecraft whitelist directory");
   }
  }
  // Recovery must be surgical: a crash may be followed by legitimate offline
  // whitelist edits. Restoring the entire pre-admission snapshot would erase
  // those edits. Remove only the interrupted UUID from the current whitelist.
  atomicWhitelistRemove(file,uuid);
  call(whitelist,"g");
  GameProfile pendingProfile=new GameProfile(UUID.fromString(uuid),username);
  if(Boolean.TRUE.equals(call(whitelist,"a",GameProfile.class,pendingProfile)))
   throw new IOException("interrupted account remains whitelisted after recovery");
  if(backup!=null){
   try{Files.deleteIfExists(backup);}catch(Exception cleanupFailure){
    safeLog(root,"recovery_backup_cleanup_error","Verified recovery backup could not be removed; inspect server-root backup files.");
   }
  }
  JsonObject failed=failureRecord(state,pendingProfile,new Source(),"failed","recovered_interrupted_whitelist_transaction");
  JsonArray failures=state.has("failed_admissions")&&state.get("failed_admissions").isJsonArray()
    ?state.getAsJsonArray("failed_admissions"):new JsonArray();
  failures.add(failed);state.add("failed_admissions",failures);
  state.add("reservations",new JsonArray());
  state.addProperty("status","closed");
  state.addProperty("closed_at",Instant.now().toString());
  state.addProperty("close_reason","recovered_interrupted_admission");
  writeAtomicJson(stateFile,state);
  try{appendRecord(dir,failed);appendRecord(dir,closeRecord(state,"recovered_interrupted_admission"));}catch(Exception ignored){}
 }

 private static Path createWhitelistBackup(Path path)throws Exception{
  String stamp=Instant.now().toString().replace(":","").replace(".","")+"-"+UUID.randomUUID().toString().substring(0,8);
  Path backup=path.resolveSibling("whitelist.json.bak-listen-"+stamp);
  Files.copy(path,backup,StandardCopyOption.COPY_ATTRIBUTES);
  copyPermissions(path,backup);
  forceFile(backup);
  forceDirectory(path.getParent()); // persist the rollback copy before its path is committed to session.json
  return backup;
 }

 private static void setReservationBackup(JsonObject state,String uuid,String backupPath)throws IOException{
  JsonArray next=new JsonArray();boolean found=false;
  for(JsonElement item:array(state,"reservations")){
   if(item.isJsonObject()&&uuid.equals(str(item.getAsJsonObject(),"uuid"))){
    JsonObject copy=item.getAsJsonObject();copy.addProperty("backup_path",backupPath);found=true;
   }
   next.add(item);
  }
  if(!found)throw new IOException("admission reservation disappeared before whitelist write");
  state.add("reservations",next);
 }

 private static void atomicWhitelistAdd(Path path,GameProfile profile)throws Exception{
  JsonArray list=readArray(path);String uuid=profile.getId().toString();
  for(JsonElement item:list){
   if(!item.isJsonObject())throw new IOException("whitelist contains non-object");
   JsonObject o=item.getAsJsonObject();String oldUuid=str(o,"uuid"),oldName=str(o,"name");
   if(uuid.equals(oldUuid))return;
   if(oldName!=null&&oldName.equalsIgnoreCase(profile.getName()))
    throw new IOException("username already exists with a different UUID");
  }
  JsonObject entry=new JsonObject();entry.addProperty("uuid",uuid);entry.addProperty("name",profile.getName());list.add(entry);
  writeAtomicArray(path,list,".whitelist-listen-");
 }

 private static void atomicWhitelistRemove(Path path,String uuid)throws Exception{
  JsonArray list=readArray(path),next=new JsonArray();boolean removed=false;
  for(JsonElement item:list){
   if(!item.isJsonObject())throw new IOException("whitelist contains non-object");
   if(uuid.equals(str(item.getAsJsonObject(),"uuid"))){removed=true;continue;}
   next.add(item);
  }
  if(removed){
   Path backup=createWhitelistBackup(path);
   try{writeAtomicArray(path,next,".whitelist-recovery-");Files.deleteIfExists(backup);}
   catch(Exception failure){throw failure;}
  }
 }

 private static void writeAtomicArray(Path path,JsonArray data,String prefix)throws Exception{
  Path tmp=Files.createTempFile(path.getParent(),prefix,".tmp");
  try{copyPermissions(path,tmp);writeAndSync(tmp,GSON.toJson(data));readArray(tmp);atomicMove(tmp,path);}
  catch(Throwable e){Files.deleteIfExists(tmp);throw e;}
  finally{Files.deleteIfExists(tmp);}
 }

 private static void restoreBackup(Path backup,Path destination)throws Exception{
  Path tmp=Files.createTempFile(destination.getParent(),".whitelist-rollback-",".tmp");
  try{Files.copy(backup,tmp,StandardCopyOption.REPLACE_EXISTING);copyPermissions(backup,tmp);readArray(tmp);forceFile(tmp);atomicMove(tmp,destination);}
  finally{Files.deleteIfExists(tmp);}
 }
 private static void writeAtomicJson(Path path,JsonObject data)throws Exception{
  Path tmp=Files.createTempFile(path.getParent(),".listen-state-",".tmp");
  try{restrictFile(tmp);writeAndSync(tmp,GSON.toJson(data));readObject(tmp);atomicMove(tmp,path);restrictFile(path);}
  finally{Files.deleteIfExists(tmp);}
 }
 private static void writeAndSync(Path path,String content)throws Exception{
  byte[] bytes=content.getBytes(StandardCharsets.UTF_8);
  try(FileChannel c=FileChannel.open(path,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING)){
   ByteBuffer b=ByteBuffer.wrap(bytes);while(b.hasRemaining())c.write(b);c.force(true);
  }
 }
 private static void forceFile(Path path)throws IOException{
  try(FileChannel channel=FileChannel.open(path,StandardOpenOption.WRITE)){channel.force(true);}
 }
 private static void forceDirectory(Path directory)throws IOException{
  if(System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win"))return;
  try(FileChannel channel=FileChannel.open(directory,StandardOpenOption.READ)){channel.force(true);}
  catch(UnsupportedOperationException ignored){}
 }
 private static void atomicMove(Path from,Path to)throws Exception{
  try{
   Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
   if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win")){
    try(FileChannel dir=FileChannel.open(to.getParent(),StandardOpenOption.READ)){dir.force(true);}
    catch(UnsupportedOperationException ignored){}
   }
  }catch(AtomicMoveNotSupportedException e){throw new IOException("atomic replacement unsupported; refusing non-atomic write",e);}
 }
 private static void copyPermissions(Path from,Path to){
  try{Files.setPosixFilePermissions(to,Files.getPosixFilePermissions(from));}catch(Exception ignored){}
 }
 private static void restrictDir(Path p){
  try{Files.setPosixFilePermissions(p,EnumSet.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));}catch(Exception ignored){}
 }
 private static void restrictFile(Path p){
  try{Files.setPosixFilePermissions(p,EnumSet.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE));}catch(Exception ignored){}
 }
 private static JsonObject readObject(Path p)throws Exception{
  JsonElement e=new JsonParser().parse(new String(Files.readAllBytes(p),StandardCharsets.UTF_8));
  if(e==null||!e.isJsonObject())throw new IOException("expected JSON object");return e.getAsJsonObject();
 }
 private static JsonArray readArray(Path p)throws Exception{
  JsonElement e=new JsonParser().parse(new String(Files.readAllBytes(p),StandardCharsets.UTF_8));
  if(e==null||!e.isJsonArray())throw new IOException("expected JSON array");return e.getAsJsonArray();
 }
 private static JsonArray array(JsonObject o,String k)throws IOException{
  JsonElement e=o.get(k);if(e==null||!e.isJsonArray())throw new IOException("invalid array "+k);return e.getAsJsonArray();
 }
 private static String str(JsonObject o,String k){
  JsonElement e=o.get(k);return e==null||e.isJsonNull()?null:e.getAsString();
 }
 private static int integer(JsonObject o,String k){JsonElement e=o.get(k);return e==null?-1:e.getAsInt();}
 private static long epoch(JsonObject o,String k)throws Exception{
  String v=str(o,k);if(v==null)throw new IOException("missing timer "+k);return Instant.parse(v).toEpochMilli();
 }
 private static boolean securityEnabled(Path root)throws Exception{
  Properties p=new Properties();try(InputStream in=Files.newInputStream(root.resolve("server.properties"))){p.load(in);}
  return "true".equalsIgnoreCase(p.getProperty("online-mode"))&&"true".equalsIgnoreCase(p.getProperty("white-list"));
 }
 private static Object call(Object target,String method)throws Exception{
  return resolveMethod(target,method).invoke(target);
 }
 private static Object call(Object target,String method,Class<?> type,Object arg)throws Exception{
  return resolveMethod(target,method,type).invoke(target,arg);
 }
 private static Method resolveMethod(Object target,String method,Class<?>... types)throws Exception{
  try{return target.getClass().getMethod(method,types);}catch(NoSuchMethodException rawNameMissing){
   String mapped=null;
   if("k".equals(method)&&types.length==0)mapped="func_152599_k";
   else if("g".equals(method)&&types.length==0)mapped="func_152679_g";
   else if("g".equals(method)&&types.length==1&&types[0]==GameProfile.class)mapped="func_152607_e";
   else if("i".equals(method)&&types.length==0)mapped="func_72363_f";
   else if("o".equals(method)&&types.length==0)mapped="func_72394_k";
   else if("p".equals(method)&&types.length==0)mapped="func_72352_l";
   else if("a".equals(method)&&types.length==1&&types[0]==GameProfile.class)mapped="func_152705_a";
   else if("a".equals(method)&&types.length==1&&types[0]==SocketAddress.class)mapped="func_152708_a";
   else if("c".equals(method)&&types.length==0)mapped="func_152691_c";
   if(mapped!=null){
    try{return target.getClass().getMethod(mapped,types);}catch(NoSuchMethodException srgNameMissing){
     String mcp=null;
     if("k".equals(method))mcp="getWhitelistedPlayers";
     else if("g".equals(method)&&types.length==0)mcp="readSavedFile";
     else if("g".equals(method))mcp="canSendCommands";
     else if("i".equals(method))mcp="getBannedIPs";
     else if("o".equals(method))mcp="getCurrentPlayerCount";
     else if("p".equals(method))mcp="getMaxPlayers";
     else if("a".equals(method)&&types.length==1&&types[0]==GameProfile.class)mcp="isWhitelisted";
     else if("a".equals(method))mcp="isBanned";
     else if("c".equals(method))mcp="getSaveFile";
     if(mcp!=null)return target.getClass().getMethod(mcp,types);
     throw rawNameMissing;
    }
   }
   throw rawNameMissing;
  }
 }
 private static final class CidrResult{final boolean proxy,verified;CidrResult(boolean p,boolean v){proxy=p;verified=v;}}
 private static CidrResult classify(Path path,InetAddress address){
  if(!Files.exists(path))return new CidrResult(false,false);
  try{
   JsonObject o=readObject(path);LocalDate date=LocalDate.parse(str(o,"verified_on"));
   long age=ChronoUnit.DAYS.between(date,LocalDate.now());
   if(age<0||age>CIDR_MAX_AGE_DAYS)return new CidrResult(false,false);
   JsonElement ranges=o.get("ranges");if(ranges==null||!ranges.isJsonArray()||ranges.getAsJsonArray().size()==0||address.getAddress().length!=4)return new CidrResult(false,false);
   for(JsonElement item:ranges.getAsJsonArray())if(item.isJsonPrimitive()&&contains(item.getAsString(),address))return new CidrResult(true,true);
   return new CidrResult(false,true);
  }catch(Exception e){return new CidrResult(false,false);}
 }
 private static boolean contains(String cidr,InetAddress address)throws Exception{
  String[] parts=cidr.split("/",2);InetAddress netAddr=InetAddress.getByName(parts[0]);
  int prefix=parts.length==2?Integer.parseInt(parts[1]):netAddr.getAddress().length*8;
  byte[] net=netAddr.getAddress(),ip=address.getAddress();if(net.length!=ip.length||prefix<0||prefix>net.length*8)return false;
  int full=prefix/8,bits=prefix%8;for(int i=0;i<full;i++)if(net[i]!=ip[i])return false;
  if(bits>0){int mask=0xff<<(8-bits);if((net[full]&mask)!=(ip[full]&mask))return false;}return true;
 }
 private static void close(JsonObject state,Path file,Path dir,String reason)throws Exception{
  state.addProperty("status","closed");state.addProperty("closed_at",Instant.now().toString());state.addProperty("close_reason",reason);
  writeAtomicJson(file,state);try{appendRecord(dir,closeRecord(state,reason));}catch(Exception ignored){}
 }
 private static JsonObject closeRecord(JsonObject state,String reason)throws IOException{
  JsonObject e=new JsonObject();e.addProperty("event","window_closed");e.addProperty("session_id",str(state,"session_id"));
  e.addProperty("target_server",str(state,"target_server"));e.addProperty("timestamp",Instant.now().toString());e.addProperty("reason",reason);
  e.addProperty("admitted_count",array(state,"admissions").size());e.addProperty("requested_count",integer(state,"requested_count"));return e;
 }
 private static void appendRecord(Path dir,JsonObject event)throws Exception{
  Path file=dir.resolve("records.jsonl");byte[] bytes=(JSONL_GSON.toJson(event)+"\n").getBytes(StandardCharsets.UTF_8);
  try(FileChannel c=FileChannel.open(file,StandardOpenOption.CREATE,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
   restrictFile(file);ByteBuffer b=ByteBuffer.wrap(bytes);while(b.hasRemaining())c.write(b);c.force(true);
  }
 }
 private static Path stateDirectory(Path root){
  String configured=System.getProperty("temporaryadmission.stateDir");
  Path dir=configured==null||configured.trim().isEmpty()?root.resolve(".temporary-admission"):Paths.get(configured);
  if(!dir.isAbsolute())dir=root.resolve(dir);
  return dir.toAbsolutePath().normalize();
 }
 private static String configuredServerId(JsonObject config,Path root,boolean requireEnabled)throws IOException{
  String id=str(config,"server_id"),configuredRoot=str(config,"server_root");
  if(id==null||!id.matches("[A-Za-z0-9._-]{1,64}")||configuredRoot==null||configuredRoot.trim().isEmpty())
   throw new IOException("listen-server.json requires a valid server_id and server_root");
  Path declared=Paths.get(configuredRoot);
  if(!declared.isAbsolute())declared=root.resolve(declared);
  if(!root.equals(declared.toAbsolutePath().normalize()))
   throw new IOException("listen-server.json server_root does not match the running server directory");
  if(requireEnabled&&(config.get("enabled")==null||!config.get("enabled").isJsonPrimitive()||!config.get("enabled").getAsBoolean()))return null;
  return id;
 }
 private static void safeLog(Path root,String event,String detail){
  try{
   Path dir=stateDirectory(root);
   Files.createDirectories(dir);restrictDir(dir);JsonObject o=new JsonObject();o.addProperty("event",event);
   o.addProperty("timestamp",Instant.now().toString());o.addProperty("detail",detail);appendRecord(dir,o);
  }catch(Throwable ignored){}
 }
}
