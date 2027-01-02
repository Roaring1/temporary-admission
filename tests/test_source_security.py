import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HOOK = (ROOT / "src/net/roaring/minecraft/admission/AdmissionHook.java").read_text(encoding="utf-8")
MIXIN = (ROOT / "src/net/roaring/minecraft/admission/mixin/AdmissionLoginMixin.java").read_text(encoding="utf-8")
MOD = (ROOT / "src/net/roaring/minecraft/admission/AdmissionMod.java").read_text(encoding="utf-8")


def method_body(source: str, signature: str) -> str:
    start = source.index(signature)
    opening = source.index("{", start)
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    raise AssertionError(f"Unclosed method body for {signature}")


class RuntimeSecuritySourceTests(unittest.TestCase):
    def test_recovery_removes_only_interrupted_uuid(self):
        body = method_body(HOOK, "private static void recoverPendingLocked(")
        self.assertIn("atomicWhitelistRemove(file,uuid)", body)
        self.assertNotIn("restoreBackup(", body)
        self.assertIn("interrupted account remains whitelisted after recovery", body)

    def test_login_gate_is_required_and_cancellable(self):
        self.assertIn("priority = 2000", MIXIN)
        self.assertIn("cancellable = true", MIXIN)
        self.assertIn("require = 1", MIXIN)
        self.assertIn("func_152607_e", MIXIN)
        self.assertIn("AdmissionHook.beforeWhitelist(this, profile, remote)", MIXIN)

    def test_runtime_refuses_unsafe_authentication_or_disabled_whitelist(self):
        body = method_body(HOOK, "private static boolean securityEnabled(")
        self.assertIn('"online-mode"', body)
        self.assertIn('"white-list"', body)
        self.assertIn('equalsIgnoreCase(p.getProperty("online-mode"))', body)
        self.assertIn('equalsIgnoreCase(p.getProperty("white-list"))', body)

    def test_vanilla_clients_remain_supported(self):
        self.assertIn('acceptableRemoteVersions="*"', MOD)

    def test_pid_bound_runtime_marker_follows_validation_and_recovery(self):
        self.assertIn("Required server login-gate Mixin was not applied.", MOD)
        self.assertLess(
            MOD.index("AdmissionHook.recoverPendingAtStartup(manager)"),
            MOD.index("AdmissionHook.writeRuntimeReady(manager)"),
        )
        body = method_body(HOOK, "public static void writeRuntimeReady(")
        self.assertIn("temporaryadmission.mixin.applied", body)
        self.assertIn('dir.resolve("runtime.json")', body)
        self.assertIn("ManagementFactory.getRuntimeMXBean()", body)
        self.assertIn('marker.addProperty("jvm_started_at_ms",ManagementFactory.getRuntimeMXBean().getStartTime())', body)
        self.assertIn('marker.addProperty("security_verified",true)', body)

    def test_compatibility_and_threat_model_docs_exist(self):
        self.assertTrue((ROOT / "COMPATIBILITY-MATRIX.md").is_file())
        self.assertTrue((ROOT / "SECURITY-REVIEW.md").is_file())


if __name__ == "__main__":
    unittest.main(verbosity=2)
