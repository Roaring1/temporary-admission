# Integration and Code-Review Report

**Release candidate:** Temporary Admission 0.2.0
**Runtime target:** Minecraft Java 1.7.10 / Forge 10.13.4.1614 / Crucible (GTNH 2.9.0 profile)
**Status:** source generalized and regression-tested; only this runtime profile has a complete live authenticated-client test.

## Generalization completed

- Removed the fixed modpack-specific server identity from the runtime engine.
- Replaced the `net.roaring.gtnh` package with `net.roaring.minecraft.admission`.
- Replaced GTNH-only JVM properties with `temporaryadmission.*`.
- Removed the hardcoded desktop server path from the CLI and build.
- Added `--server-root`, generic `MINECRAFT_SERVER_ROOT`, and per-instance identity validation.
- Defaulted both Java and CLI state to `SERVER_ROOT/.temporary-admission/`.
- Added multi-instance CLI isolation tests.
- Generalized proxy CIDR audit classification and removed TCPShield-specific assumptions from runtime code.
- Added a portable Windows locking/worker implementation to the CLI. This has code-path coverage only; an actual Windows server/CLI run remains outstanding.
- Changed successful transaction cleanup to delete the no-longer-needed rollback backup; uncertain rollback retains recovery material.
- Kept the live admission hook as a required server-only priority-2000 Mixin. The legacy ASM patcher is test-only and is not packaged into the runtime JAR.
- Added MIT license, security policy, contribution guide, changelog and GitHub Actions static/CLI CI.

## Code review findings fixed

1. **GTNH identity coupling:** the Java hook and state records previously hard-rejected any other server ID. Now each server supplies a validated `server_id` and a root-relative or absolute `server_root`.
2. **Machine-specific CLI default:** removed the absolute user path. Current directory is the default; explicit server-root selection is available.
3. **Cross-instance state collision:** state is now per-instance by default, avoiding shared user-level state for multiple server roots.
4. **CLI/server state path drift:** both default to the same instance-local path. A custom path must be supplied identically to the Java JVM property and CLI.
5. **Windows CLI incompatibility:** removed unconditional `fcntl`, POSIX-only permission operations and POSIX-only detached worker launch. Added `msvcrt` locking and Windows process flags; still requires real Windows verification.
6. **Rollback backup accumulation:** successful commits and verified rollback remove temporary backups; unverified rollback retains them for recovery.
7. **Restore permissions:** restored backup permissions are applied after copying the backup contents.
8. **Dead runtime code:** the old ASM transformer is excluded from the shipped JAR and remains only in the test harness.
9. **Test resource leak:** the Java backup test now closes its `Files.list` stream.
10. **Crash-consistency gap:** rollback backups were copied before the session pointer was written, but the copied bytes and directory entry were not explicitly forced to stable storage. The code now fsyncs the backup file and parent directory before recording its path; restored whitelist bytes are also forced before atomic replacement. Windows skips unsupported directory fsync while still forcing file data.

## Final regression run

- Python CLI tests: **17/17 passed**, including the JSON automation contract.
- Source-security regression tests: **6/6 passed**.
- Java admission/recovery/runtime-marker scenarios: **21 passed**.
- Disposable live Forge/Crucible startup wrote the runtime marker; Crucible's independent PID/start-time/cwd verifier accepted the live JVM.
- The exact CLI vendored by Crucible successfully returned JSON status, opened a one-account/30-second staging window, reported it active, stopped it, and reported it closed.
- Raw obfuscated and SRG bytecode harnesses: passed.
- Shipped Minecraft 1.7.10 API reflection: passed.
- Runtime SRG mapping checks: passed.
- Mixin registration, target, priority and vanilla-client metadata checks: passed.
- ShellCheck: passed.
- Python bytecode compilation: passed.
- Generic server identity and multi-instance isolation: covered by tests.
- CI workflow added for Python tests, ShellCheck and machine-specific identifier regression checks.

## Actual runtime evidence retained

The live server-only Mixin and admission flow were previously exercised in a disposable copy of the GTNH 2.9.0 / Forge 10.13.4.1614 / Crucible runtime using a real authenticated client. The client was admitted through a one-account window and joined the game. A second authenticated connection after the window closed was rejected by the ordinary vanilla whitelist check. Online mode and whitelist remained enabled.

The genericized source was rebuilt against the real Forge/Crucible dependency set and passed the full offline harness. The final generic mod ID and required Mixin loaded in the actual staging server, which reached its normal `Done` marker. After restarting the server with the test account absent from both the on-disk and in-memory whitelist/operator lists, a real saved-authentication client completed session authentication and was admitted by the generic hook. The server logged the normal `logged in with entity id` and `joined the game` messages; the generic per-instance state recorded one admission, updated the whitelist from 10 to 11 entries, and closed the one-account window. A second real authenticated attempt after the window closed and the account was removed again was rejected with the ordinary vanilla `You are not white-listed on this server!` message. The session remained closed with exactly one admission and no reservation. Staging whitelist and ops were restored after testing.

## Explicit compatibility boundary

This repository does **not** claim support for Minecraft 1.8+, modern Forge, Fabric, Bukkit/Spigot/Paper, or proxy software. The code is designed for Forge 1.7.10 and only the GTNH/Crucible stack has complete end-to-end runtime evidence. Other Forge 1.7.10 packs may differ in Mixin provider, load order, method transformation or server API shape and require isolated validation.

## Deployment policy

Production installation must remain separate from a source-code release. Before activation:
- Back up the production instance and whitelist.
- Install only the final generic JAR and per-instance config.
- Keep `online-mode=true` and `white-list=true`.
- Confirm the final Mixin applies in the actual runtime.
- Complete a real authenticated staging admission and closed-window denial.
- Explicitly approve production activation.

No firewall, router, routing, DNS, TCPShield or WAN changes are part of this mod.
