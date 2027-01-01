package net.roaring.minecraft.admission;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.SocketAddress;
import java.io.File;
import net.minecraft.server.MinecraftServer;

public final class ServerApiHarness {
    private static void method(Class<?> owner, String name, Class<?>... parameters) throws Exception {
        Method found = owner.getMethod(name, parameters);
        if (!Modifier.isPublic(found.getModifiers())) {
            throw new AssertionError(owner.getName() + "." + name + " is not public");
        }
        System.out.println("PASS API: " + owner.getName() + "." + found);
    }


    public static final class SrgWhitelist extends SrgUserList {
        public boolean func_152705_a(GameProfile profile) { return false; }
    }
    public static class SrgUserList {
        public File func_152691_c() { return new File("whitelist.json"); }
        public void func_152679_g() {}
    }
    public static final class SrgBanList {
        public boolean func_152708_a(SocketAddress address) { return false; }
    }
    public static final class SrgManager {
        public SrgWhitelist func_152599_k() { return new SrgWhitelist(); }
        public boolean func_152607_e(GameProfile profile) { return false; }
        public SrgBanList func_72363_f() { return new SrgBanList(); }
        public int func_72394_k() { return 0; }
        public int func_72352_l() { return 3; }
    }
    public static final class SrgServer {
        private final SrgManager manager = new SrgManager();
        public SrgManager func_71203_ab() { return manager; }
    }

    private static Method resolve(Object target, String rawName, Class<?>... parameters) throws Exception {
        Method resolver = AdmissionHook.class.getDeclaredMethod("resolveMethod", Object.class, String.class, Class[].class);
        resolver.setAccessible(true);
        return (Method) resolver.invoke(null, target, rawName, parameters);
    }

    private static void mappedMethod(Object target, String rawName, String expected, Class<?>... parameters) throws Exception {
        Method found = resolve(target, rawName, parameters);
        if (!expected.equals(found.getName())) throw new AssertionError("Expected mapped " + expected + " but got " + found);
        System.out.println("PASS SRG mapping: " + target.getClass().getSimpleName() + "." + rawName + " -> " + found.getName());
    }

    private static void runtimeMappings() throws Exception {
        SrgServer server = new SrgServer();
        Method accessor = AdmissionMod.class.getDeclaredMethod("configurationManager", Object.class);
        accessor.setAccessible(true);
        Object manager = accessor.invoke(null, server);
        if (!(manager instanceof SrgManager)) throw new AssertionError("SRG server manager accessor failed");
        SrgManager m = (SrgManager) manager;
        SrgWhitelist w = m.func_152599_k();
        SrgBanList b = m.func_72363_f();
        mappedMethod(m, "k", "func_152599_k");
        mappedMethod(m, "g", "func_152607_e", GameProfile.class);
        mappedMethod(m, "i", "func_72363_f");
        mappedMethod(m, "o", "func_72394_k");
        mappedMethod(m, "p", "func_72352_l");
        mappedMethod(w, "a", "func_152705_a", GameProfile.class);
        mappedMethod(w, "c", "func_152691_c");
        mappedMethod(w, "g", "func_152679_g");
        mappedMethod(b, "a", "func_152708_a", SocketAddress.class);
        System.out.println("PASS SRG mapping: MinecraftServer.func_71203_ab");
    }

    public static void main(String[] args) throws Exception {
        Class<?> manager = Class.forName("oi");
        Class<?> whitelist = Class.forName("or");
        Class<?> ipBans = Class.forName("nx");
        Class<?> operators = Class.forName("oj");

        method(manager, "a", SocketAddress.class, GameProfile.class);
        method(manager, "k");
        method(manager, "g", GameProfile.class);
        method(manager, "i");
        method(manager, "o");
        method(manager, "p");
        method(whitelist, "a", GameProfile.class);
        method(whitelist, "c");
        method(whitelist, "g");
        method(ipBans, "a", SocketAddress.class);
        method(MinecraftServer.class, "ah");

        Method protectedOperatorLookup = operators.getSuperclass().getDeclaredMethod("d", Object.class);
        if (Modifier.isPublic(protectedOperatorLookup.getModifiers())) {
            throw new AssertionError("Expected oj.d(Object) to remain non-public");
        }
        System.out.println("PASS API: operator-list lookup is non-public; hook uses oi.g(GameProfile).");
        runtimeMappings();
        System.out.println("PASS: shipped Minecraft 1.7.10 raw API and SRG runtime mapping surfaces.");
    }
}
