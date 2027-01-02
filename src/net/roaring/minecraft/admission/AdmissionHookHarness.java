package net.roaring.minecraft.admission;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import java.io.File;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

public final class AdmissionHookHarness {
 public static final class FakeManager {
  private final FakeWhitelist whitelist;
  private final FakeOps ops=new FakeOps();
  private final FakeIpBans ipBans=new FakeIpBans();
  public int onlinePlayers=0,maximumPlayers=20;
  public FakeManager(File file){whitelist=new FakeWhitelist(file);}
  public FakeWhitelist k(){return whitelist;}
  public FakeOps m(){return ops;}
  public boolean g(GameProfile p){return ops.d(p);}
  public FakeIpBans i(){return ipBans;}
  public int o(){return onlinePlayers;}
  public int p(){return maximumPlayers;}
 }
 public static final class FakeOps {
  private final Set<UUID> ids=new HashSet<UUID>();
  public boolean d(Object value){return value instanceof GameProfile&&ids.contains(((GameProfile)value).getId());}
 }
 public static final class FakeIpBans {
  public boolean blocked;
  public boolean a(java.net.SocketAddress remote){return blocked;}
 }
 public static final class FakeWhitelist {
  private final File file;
  private final Set<UUID> ids=Collections.synchronizedSet(new HashSet<UUID>());
  public volatile boolean failReload,failReloadAlways;
  public FakeWhitelist(File file){this.file=file;try{g();}catch(Exception e){throw new RuntimeException(e);}}
  public synchronized boolean a(GameProfile p){return ids.contains(p.getId());}
  public File c(){return file;}
  public synchronized void g()throws Exception{
   if(failReloadAlways)throw new java.io.IOException("injected persistent reload failure");
   if(failReload){failReload=false;throw new java.io.IOException("injected one-time reload failure");}
   ids.clear();
   JsonArray a=new JsonParser().parse(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8)).getAsJsonArray();
   for(JsonElement e:a)ids.add(UUID.fromString(e.getAsJsonObject().get("uuid").getAsString()));
  }
 }
 private static final class Env {
  Path root,dir,whitelist,state;
  FakeManager manager;
 }
 public static void main(String[]args)throws Exception{
  testRuntimeApiValidation();
  testPidBoundRuntimeReadyMarker();
  testNewAccountAdmissionAndAudit();
  testJsonlRecordFormatting();
  testHookErrorLogsToConfiguredStateDir();
  testExistingWhitelistAccountDoesNotConsumeSlot();
  testStaleHeartbeatFailsClosed();
  testStaleWindowStillAllowsExistingWhitelistAccount();
  testClosedWindowStillAllowsExistingWhitelistAccount();
  testSecurityFlagMismatchFailsClosed();
  testWhitelistReloadFailureRollsBack();
  testUnverifiedRollbackKeepsRecoveryReservation();
  testOperatorDoesNotConsumeAdmissionSlot();
  testIpBannedAddressIsNotWhitelisted();
  testFullServerDoesNotConsumeAdmissionSlot();
  testVerifiedProxyAddressIsNotClientIp();
  testDirectIpNeedsFreshProviderRangesAndIsNotFirewallApproved();
  testConcurrentAdmissionsRespectCount();
  testStartupRecoveryRestoresPendingWhitelistBackup();
  testStartupRecoveryWorksWhenConfigWasRemoved();
  testStartupRecoveryRemovesPendingUuidWhenBackupMissing();
  System.out.println("PASS: 21 AdmissionHook runtime harness scenarios.");
 }
 private static Env env(int count)throws Exception{
  Env e=new Env();e.root=Files.createTempDirectory("temporary-admission-server-");e.dir=Files.createTempDirectory("temporary-admission-state-");
  System.setProperty("user.dir",e.root.toString());System.setProperty("user.home",e.root.toString());
  System.setProperty("temporaryadmission.stateDir",e.dir.toString());
  Files.write(e.root.resolve("listen-server.json"),("{\"server_id\":\"test-server\",\"server_root\":\""+
    e.root.toString().replace("\\","\\\\")+"\",\"enabled\":true}").getBytes(StandardCharsets.UTF_8));
  Files.write(e.root.resolve("server.properties"),"online-mode=true\nwhite-list=true\nenable-rcon=false\n".getBytes(StandardCharsets.UTF_8));
  e.whitelist=e.root.resolve("whitelist.json");Files.write(e.whitelist,"[]\n".getBytes(StandardCharsets.UTF_8));
  JsonObject s=new JsonObject();s.addProperty("schema_version",1);s.addProperty("status","active");
  s.addProperty("session_id",UUID.randomUUID().toString());s.addProperty("target_server","test-server");
  s.addProperty("server_root",e.root.toRealPath().toString());s.addProperty("started_at",Instant.now().toString());
  s.addProperty("deadline",Instant.now().plusSeconds(60).toString());s.addProperty("heartbeat_at",Instant.now().toString());
  s.addProperty("requested_count",count);s.add("admissions",new JsonArray());s.add("reservations",new JsonArray());
  e.state=e.dir.resolve("session.json");Files.write(e.state,new GsonBuilder().setPrettyPrinting().create().toJson(s).getBytes(StandardCharsets.UTF_8));
  e.manager=new FakeManager(e.whitelist.toFile());return e;
 }
 private static JsonObject readState(Env e)throws Exception{return new JsonParser().parse(new String(Files.readAllBytes(e.state),StandardCharsets.UTF_8)).getAsJsonObject();}
 private static JsonArray readWhitelist(Env e)throws Exception{return new JsonParser().parse(new String(Files.readAllBytes(e.whitelist),StandardCharsets.UTF_8)).getAsJsonArray();}
 private static long backupCount(Env e)throws Exception{
  try(java.util.stream.Stream<Path> files=Files.list(e.root)){
   return files.filter(x->x.getFileName().toString().startsWith("whitelist.json.bak-listen-")).count();
  }
 }
 private static GameProfile profile(String name){return new GameProfile(UUID.randomUUID(),name);}
 private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
 private static void testPidBoundRuntimeReadyMarker()throws Exception{
  Env e=env(1);
  System.setProperty("temporaryadmission.stateDir",e.root.resolve(".temporary-admission").toString());
  System.clearProperty("temporaryadmission.mixin.applied");
  boolean rejected=false;
  try{AdmissionHook.writeRuntimeReady(e.manager);}catch(Exception expected){rejected=true;}
  check(rejected,"runtime marker must refuse to publish without the required Mixin");
  System.setProperty("temporaryadmission.mixin.applied","true");
  AdmissionHook.writeRuntimeReady(e.manager);
  Path marker=e.root.resolve(".temporary-admission/runtime.json");
  check(Files.isRegularFile(marker),"runtime-ready marker was not written");
  JsonObject data=new JsonParser().parse(new String(Files.readAllBytes(marker),StandardCharsets.UTF_8)).getAsJsonObject();
  check("test-server".equals(data.get("server_id").getAsString()),"runtime marker server identity mismatch");
  check(e.root.toRealPath().toString().equals(data.get("server_root").getAsString()),"runtime marker server root mismatch");
  check(data.get("pid").getAsLong()>1,"runtime marker PID is invalid");
  check(data.get("jvm_started_at_ms").getAsLong()==java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime(),
    "runtime marker JVM start timestamp mismatch");
  check(data.get("mixin_applied").getAsBoolean(),"runtime marker did not attest Mixin application");
  check(data.get("security_verified").getAsBoolean(),"runtime marker did not attest authentication security");
  check(data.get("recovery_completed").getAsBoolean(),"runtime marker did not attest recovery completion");
 }
 private static void testRuntimeApiValidation()throws Exception{
  Env e=env(1);
  check(AdmissionHook.validateRuntime(e.manager),"runtime API validation should pass for the exact expected method surface");
  Files.write(e.root.resolve("server.properties"),"online-mode=false\nwhite-list=true\n".getBytes(StandardCharsets.UTF_8));
  boolean rejected=false;
  try{AdmissionHook.validateRuntime(e.manager);}catch(Exception expected){rejected=true;}
  check(rejected,"startup validation must reject online-mode=false");
 }
 private static void testNewAccountAdmissionAndAudit()throws Exception{
  Env e=env(1);GameProfile p=profile("NewOne");
  String result=AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.9",50000));
  check(result==null,"expected vanilla continuation after admission");
  check(e.manager.k().a(p),"manager did not reload whitelist");
  check(readWhitelist(e).size()==1,"whitelist entry missing");
  check(backupCount(e)==0,"successful admission should remove its no-longer-needed rollback backup");
  JsonObject state=readState(e);check("closed".equals(state.get("status").getAsString()),"count-one window not closed");
  JsonObject record=state.getAsJsonArray("admissions").get(0).getAsJsonObject();
  check("NewOne".equals(record.get("username").getAsString()),"username not recorded");
  check("test-server".equals(record.get("target_server").getAsString()),"configured generic server identity not recorded");
  check(p.getId().toString().equals(record.get("uuid").getAsString()),"UUID not recorded");
  check("unknown".equals(record.get("source_classification").getAsString()),"missing CIDR config must mean unknown");
  check(!record.has("source_ip"),"unclassified address must not be recorded as source_ip");
  check(!record.get("source_ip_reviewed_and_approved_for_direct_firewall_access").getAsBoolean(),"firewall approval must remain false");
 }
 private static void testJsonlRecordFormatting()throws Exception{
  Env e=env(1);
  check(AdmissionHook.beforeWhitelist(e.manager,profile("JsonLine"),new InetSocketAddress("198.51.100.10",50001))==null,
    "JSONL fixture admission failed");
  Path file=e.dir.resolve("records.jsonl");
  List<String> lines=Files.readAllLines(file,StandardCharsets.UTF_8);
  check(lines.size()==2,"expected one admission and one close JSONL event");
  for(String line:lines){
   check(!line.contains("\n")&&!line.contains("\r"),"JSONL event must occupy one physical line");
   JsonElement parsed=new JsonParser().parse(line);
   check(parsed.isJsonObject(),"each JSONL line must be one JSON object");
  }
 }
 private static void testHookErrorLogsToConfiguredStateDir()throws Exception{
  Env e=env(1);
  Files.write(e.root.resolve("listen-server.json"),"{broken".getBytes(StandardCharsets.UTF_8));
  String result=AdmissionHook.beforeWhitelist(e.manager,profile("BadConfig"),new InetSocketAddress("127.0.0.1",1));
  check(result!=null,"malformed configuration must fail closed");
  Path configured=e.dir.resolve("records.jsonl");
  Path accidentalDefault=e.root.resolve(".temporary-admission/records.jsonl");
  check(Files.exists(configured),"hook error must be written to configured isolated state directory");
  check(!Files.exists(accidentalDefault),"hook error must not leak into the default user state directory");
  List<String> lines=Files.readAllLines(configured,StandardCharsets.UTF_8);
  check(lines.size()==1,"expected one hook_error JSONL line");
  JsonObject event=new JsonParser().parse(lines.get(0)).getAsJsonObject();
  check("hook_error".equals(event.get("event").getAsString()),"wrong error audit event");
 }
 private static void testExistingWhitelistAccountDoesNotConsumeSlot()throws Exception{
  Env e=env(1);GameProfile p=profile("AlreadyAllowed");
  JsonArray a=new JsonArray();JsonObject item=new JsonObject();item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());a.add(item);
  Files.write(e.whitelist,new Gson().toJson(a).getBytes(StandardCharsets.UTF_8));e.manager.k().g();
  check(AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.1",50000))==null,"existing user should pass vanilla gate");
  JsonObject state=readState(e);check(state.getAsJsonArray("admissions").size()==0,"existing user consumed a slot");
  check("active".equals(state.get("status").getAsString()),"window should remain active");
 }
 private static void testStaleHeartbeatFailsClosed()throws Exception{
  Env e=env(1);JsonObject s=readState(e);s.addProperty("heartbeat_at",Instant.now().minusSeconds(20).toString());
  Files.write(e.state,new Gson().toJson(s).getBytes(StandardCharsets.UTF_8));
  String result=AdmissionHook.beforeWhitelist(e.manager,profile("StaleOne"),new InetSocketAddress("198.51.100.2",1));
  check(result!=null,"stale worker must deny");check("timer_worker_lost".equals(readState(e).get("close_reason").getAsString()),"stale state not closed");
  check(readWhitelist(e).size()==0,"stale state changed whitelist");
 }
 private static void testStaleWindowStillAllowsExistingWhitelistAccount()throws Exception{
  Env e=env(1);GameProfile p=profile("StaleKnown");
  JsonArray a=new JsonArray();JsonObject item=new JsonObject();item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());a.add(item);
  Files.write(e.whitelist,new Gson().toJson(a).getBytes(StandardCharsets.UTF_8));e.manager.k().g();
  JsonObject s=readState(e);s.addProperty("heartbeat_at",Instant.now().minusSeconds(20).toString());
  Files.write(e.state,new Gson().toJson(s).getBytes(StandardCharsets.UTF_8));
  check(AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.8",1))==null,"stale timer must not lock out existing whitelist account");
  check(e.manager.k().a(p),"existing whitelist membership was lost");
  check(readState(e).getAsJsonArray("admissions").size()==0,"existing account consumed a slot");
 }
 private static void testClosedWindowStillAllowsExistingWhitelistAccount()throws Exception{
  Env e=env(1);GameProfile p=profile("ClosedKnown");
  JsonArray a=new JsonArray();JsonObject item=new JsonObject();item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());a.add(item);
  Files.write(e.whitelist,new Gson().toJson(a).getBytes(StandardCharsets.UTF_8));e.manager.k().g();
  JsonObject s=readState(e);s.addProperty("status","closed");s.addProperty("close_reason","manual_stop");
  Files.write(e.state,new Gson().toJson(s).getBytes(StandardCharsets.UTF_8));
  check(AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.9",1))==null,"closed window must not lock out existing whitelist account");
  check(readState(e).getAsJsonArray("admissions").size()==0,"existing account consumed a slot");
 }
 private static void testSecurityFlagMismatchFailsClosed()throws Exception{
  Env e=env(1);Files.write(e.root.resolve("server.properties"),"online-mode=false\nwhite-list=true\n".getBytes(StandardCharsets.UTF_8));
  String result=AdmissionHook.beforeWhitelist(e.manager,profile("UnsafeOne"),new InetSocketAddress("198.51.100.3",1));
  check(result!=null,"offline-mode mismatch must deny");check("server_security_configuration_changed".equals(readState(e).get("close_reason").getAsString()),"security mismatch not closed");
  check(readWhitelist(e).size()==0,"security mismatch changed whitelist");
 }
 private static void testWhitelistReloadFailureRollsBack()throws Exception{
  Env e=env(1);e.manager.k().failReload=true;
  String result=AdmissionHook.beforeWhitelist(e.manager,profile("RollbackOne"),new InetSocketAddress("198.51.100.4",1));
  check(result!=null,"reload failure must deny");check(readWhitelist(e).size()==0,"rollback failed to restore whitelist");
  check(readState(e).getAsJsonArray("admissions").size()==0,"failed admission committed");
  check(readState(e).getAsJsonArray("reservations").size()==0,"failed reservation not cleared");
 }
 private static void testUnverifiedRollbackKeepsRecoveryReservation()throws Exception{
  Env e=env(1);GameProfile p=profile("RollbackUnknown");e.manager.k().failReloadAlways=true;
  String result=AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.5",2));
  check(result!=null,"unverified rollback must deny");
  JsonObject state=readState(e);
  check("closed".equals(state.get("status").getAsString()),"unverified rollback must close the window");
  check("rollback_requires_recovery".equals(state.get("close_reason").getAsString()),"unverified rollback reason missing");
  check(state.getAsJsonArray("reservations").size()==1,"unverified rollback must retain the recovery reservation");
  check(state.getAsJsonArray("reservations").get(0).getAsJsonObject().has("backup_path"),"recovery backup pointer missing");
  check(readWhitelist(e).size()==0,"backup restore should leave the on-disk whitelist unchanged");
 }
 private static void testOperatorDoesNotConsumeAdmissionSlot()throws Exception{
  Env e=env(1);GameProfile p=profile("ExistingOperator");e.manager.m().ids.add(p.getId());
  check(AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.5",1))==null,"operator should pass vanilla gate");
  check(readWhitelist(e).size()==0,"operator was unnecessarily added to whitelist");
  check(readState(e).getAsJsonArray("admissions").size()==0,"operator consumed an admission slot");
 }
 private static void testIpBannedAddressIsNotWhitelisted()throws Exception{
  Env e=env(1);e.manager.i().blocked=true;
  check(AdmissionHook.beforeWhitelist(e.manager,profile("BannedIp"),new InetSocketAddress("198.51.100.6",1))==null,"IP-banned unlisted account should fall through to vanilla whitelist denial");
  check(readWhitelist(e).size()==0,"IP-banned source was added to whitelist");
  check(readState(e).getAsJsonArray("admissions").size()==0,"IP-banned source consumed an admission slot");
 }
 private static void testFullServerDoesNotConsumeAdmissionSlot()throws Exception{
  Env e=env(1);e.manager.onlinePlayers=20;e.manager.maximumPlayers=20;
  String result=AdmissionHook.beforeWhitelist(e.manager,profile("WhenFull"),new InetSocketAddress("198.51.100.7",1));
  check("The server is full!".equals(result),"full server should preserve vanilla full message");
  check(readWhitelist(e).size()==0,"full server attempt was added to whitelist");
  check(readState(e).getAsJsonArray("admissions").size()==0,"full server attempt consumed an admission slot");
 }
 private static void testVerifiedProxyAddressIsNotClientIp()throws Exception{
  Env e=env(1);Files.write(e.dir.resolve("trusted-proxy-cidrs.json"),("{\"verified_on\":\""+LocalDate.now()+"\",\"ranges\":[\"198.178.119.0/24\",\"104.234.6.0/25\"]}").getBytes(StandardCharsets.UTF_8));
  GameProfile p=profile("ProxyGuest");AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.178.119.23",25565));
  JsonObject r=readState(e).getAsJsonArray("admissions").get(0).getAsJsonObject();
  check("trusted_proxy_observed".equals(r.get("source_classification").getAsString()),"proxy CIDR not recognized");
  check(!r.has("source_ip"),"proxy endpoint was incorrectly recorded as client IP");
  check("198.178.119.23".equals(r.get("proxy_observed_peer_ip_not_client_ip").getAsString()),"proxy peer label missing");
 }
 private static void testDirectIpNeedsFreshProviderRangesAndIsNotFirewallApproved()throws Exception{
  Env e=env(1);Files.write(e.dir.resolve("trusted-proxy-cidrs.json"),("{\"verified_on\":\""+LocalDate.now()+"\",\"ranges\":[\"203.0.113.0/24\"]}").getBytes(StandardCharsets.UTF_8));
  GameProfile p=profile("DirectGuest");AdmissionHook.beforeWhitelist(e.manager,p,new InetSocketAddress("198.51.100.27",25565));
  JsonObject r=readState(e).getAsJsonArray("admissions").get(0).getAsJsonObject();
  check("direct".equals(r.get("source_classification").getAsString()),"fresh CIDR snapshot should distinguish direct source");
  check("198.51.100.27".equals(r.get("source_ip").getAsString()),"direct source IP missing");
  check(!r.get("source_ip_reviewed_and_approved_for_direct_firewall_access").getAsBoolean(),"direct IP was implicitly firewall-approved");
 }
 private static void testConcurrentAdmissionsRespectCount()throws Exception{
  final Env e=env(1);final GameProfile a=profile("ConcurrentA"),b=profile("ConcurrentB");
  ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
  Future<String> fa=pool.submit(()->{start.await();return AdmissionHook.beforeWhitelist(e.manager,a,new InetSocketAddress("198.51.100.40",1));});
  Future<String> fb=pool.submit(()->{start.await();return AdmissionHook.beforeWhitelist(e.manager,b,new InetSocketAddress("198.51.100.41",1));});
  start.countDown();fa.get();fb.get();pool.shutdownNow();
  check(readWhitelist(e).size()==1,"concurrent joins exceeded requested count");
  check(readState(e).getAsJsonArray("admissions").size()==1,"concurrent state exceeded requested count");
 }
 private static void testStartupRecoveryRestoresPendingWhitelistBackup()throws Exception{
  Env e=env(1);GameProfile p=profile("CrashPending");
  Path backup=e.root.resolve("whitelist.json.bak-listen-test");
  Files.copy(e.whitelist,backup);
  JsonArray current=new JsonArray();JsonObject item=new JsonObject();
  item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());current.add(item);
  GameProfile unrelated=profile("KeepAfterCrash");JsonObject preserved=new JsonObject();
  preserved.addProperty("uuid",unrelated.getId().toString());preserved.addProperty("name",unrelated.getName());current.add(preserved);
  Files.write(e.whitelist,new Gson().toJson(current).getBytes(StandardCharsets.UTF_8));
  e.manager=new FakeManager(e.whitelist.toFile());
  JsonObject state=readState(e);JsonObject reservation=new JsonObject();
  reservation.addProperty("uuid",p.getId().toString());reservation.addProperty("username",p.getName());
  reservation.addProperty("backup_path",backup.toString());reservation.addProperty("reserved_at",Instant.now().toString());
  state.getAsJsonArray("reservations").add(reservation);
  Files.write(e.state,new Gson().toJson(state).getBytes(StandardCharsets.UTF_8));
  AdmissionHook.recoverPendingAtStartup(e.manager);
  JsonArray recoveredWhitelist=readWhitelist(e);
  check(recoveredWhitelist.size()==1,"startup recovery must preserve unrelated whitelist entries");
  check(unrelated.getId().toString().equals(recoveredWhitelist.get(0).getAsJsonObject().get("uuid").getAsString()),
    "startup recovery erased a legitimate whitelist edit made after the crash");
  check(!Files.exists(backup),"verified obsolete recovery backup was not cleaned up");
  check(!e.manager.k().a(p),"manager still has interrupted UUID after recovery");
  JsonObject recovered=readState(e);
  check("closed".equals(recovered.get("status").getAsString()),"recovered session should close");
  check(recovered.getAsJsonArray("reservations").size()==0,"recovery left pending reservation");
  check(recovered.getAsJsonArray("failed_admissions").size()==1,"recovery failure was not durably recorded");
 }
 private static void testStartupRecoveryWorksWhenConfigWasRemoved()throws Exception{
  Env e=env(1);GameProfile p=profile("NoConfigCrash");
  Path backup=e.root.resolve("whitelist.json.bak-listen-no-config");
  Files.copy(e.whitelist,backup);
  JsonArray current=new JsonArray();JsonObject item=new JsonObject();
  item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());current.add(item);
  Files.write(e.whitelist,new Gson().toJson(current).getBytes(StandardCharsets.UTF_8));
  e.manager=new FakeManager(e.whitelist.toFile());
  JsonObject state=readState(e);JsonObject reservation=new JsonObject();
  reservation.addProperty("uuid",p.getId().toString());reservation.addProperty("username",p.getName());
  reservation.addProperty("backup_path",backup.toString());reservation.addProperty("reserved_at",Instant.now().toString());
  state.getAsJsonArray("reservations").add(reservation);
  Files.write(e.state,new Gson().toJson(state).getBytes(StandardCharsets.UTF_8));
  Files.delete(e.root.resolve("listen-server.json"));
  AdmissionHook.recoverPendingAtStartup(e.manager);
  check(readWhitelist(e).size()==0,"recovery with removed config did not restore whitelist backup");
  check(!e.manager.k().a(p),"manager retained interrupted UUID after config-independent recovery");
  check("recovered_interrupted_admission".equals(readState(e).get("close_reason").getAsString()),"config-independent recovery did not close session");
 }
 private static void testStartupRecoveryRemovesPendingUuidWhenBackupMissing()throws Exception{
  Env e=env(1);GameProfile p=profile("MissingBackup");
  JsonArray current=new JsonArray();JsonObject item=new JsonObject();
  item.addProperty("uuid",p.getId().toString());item.addProperty("name",p.getName());current.add(item);
  Files.write(e.whitelist,new Gson().toJson(current).getBytes(StandardCharsets.UTF_8));
  e.manager=new FakeManager(e.whitelist.toFile());
  JsonObject state=readState(e);JsonObject reservation=new JsonObject();
  reservation.addProperty("uuid",p.getId().toString());reservation.addProperty("username",p.getName());
  reservation.addProperty("backup_path",e.root.resolve("whitelist.json.bak-listen-missing").toString());
  state.getAsJsonArray("reservations").add(reservation);
  Files.write(e.state,new Gson().toJson(state).getBytes(StandardCharsets.UTF_8));
  AdmissionHook.recoverPendingAtStartup(e.manager);
  check(readWhitelist(e).size()==0,"missing-backup recovery did not remove pending UUID");
  check(!e.manager.k().a(p),"manager retained pending UUID after fallback removal");
  check("recovered_interrupted_admission".equals(readState(e).get("close_reason").getAsString()),"missing-backup recovery did not close session");
 }
}
