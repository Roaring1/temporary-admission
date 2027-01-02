# Temporary Admission

A server-side temporary admission window for legacy **Minecraft Forge 1.7.10** servers.

Temporary Admission allows an operator to open a short, bounded window during which a limited number of new, fully authenticated Minecraft accounts can be added to the server's existing vanilla whitelist. **The window is temporary; an admitted account remains on the vanilla whitelist after the window closes until an operator removes it.** It does not replace Minecraft authentication, disable the whitelist, grant operator permissions, or require a client-side mod.

See the [Compatibility Matrix](COMPATIBILITY-MATRIX.md) for verified and candidate game versions/loaders, and the [Security Review](SECURITY-REVIEW.md) for the threat model, residual risks and current hardening work.

**Status: experimental.** The runtime has been end-to-end tested on GTNH 2.9.0 / Forge 10.13.4.1614 / Crucible 1.7.10. Other Forge 1.7.10 modpacks are intended targets but must be validated in a disposable instance before production use.

## Supported scope

| Environment | Status |
|---|---|
| Minecraft Java 1.7.10, Forge 10.13.4.x, compatible Mixin 0.8+ provider | Target platform |
| GTNH 2.9.0 / Crucible 1.7.10 | Runtime tested |
| Other Forge 1.7.10 modpacks | Experimental; test first |
| Vanilla server, Bukkit/Spigot/Paper, Fabric, proxies | Not supported |
| Minecraft 1.8+ / newer Forge generations | Not supported by this build |

This is not a GTNH-only mod: server identity, server root, state directory and build dependencies are configurable. The GTNH/Crucible profile is the only complete live-runtime compatibility profile currently proven. Minecraft/Forge internals differ across versions, so the 1.7.10 Mixin must not be assumed to work on newer versions.

## What it does

1. A player completes the normal online-mode session authentication.
2. At the server's pre-whitelist decision, the server-only Mixin receives the authenticated UUID and username.
3. Existing whitelist members and operators continue through vanilla handling and do not consume a temporary slot.
4. If a window is active, the mod reserves one slot under a cross-process file lock, creates a rollback backup, atomically adds the authenticated account to `whitelist.json`, reloads Minecraft's real whitelist manager, and commits an audit record.
5. The window closes automatically when its count or timer is exhausted.
6. If a write/reload/commit fails, the mod attempts verified rollback. If rollback cannot be verified, it retains the reservation and backup pointer for startup/login recovery and closes the window.

The login hook runs after online authentication and after the vanilla player-ban branch, immediately before the whitelist/operator decision. Vanilla checks continue after the hook. The mod does not bypass IP bans, player bans, server capacity or any later vanilla checks.

## Security model

- Keep `online-mode=true` and `white-list=true`.
- Keep RCON disabled unless independently required; this mod does not use RCON.
- The client does not need this mod. Forge metadata explicitly accepts vanilla clients.
- No authentication tokens, passwords or client credentials are collected.
- Admission is based on the authenticated `GameProfile`, not a client-supplied username alone.
- A count limit is 1–50 accounts; duration is 1–3600 seconds.
- The CLI refuses to open a window unless the instance config is enabled and both required server properties are true.
- State and JSONL audit files are stored in the server instance's `.temporary-admission/` directory by default. POSIX systems use 0700 directories and 0600 files. Windows currently relies on inherited filesystem ACLs; ensure the server root and `.temporary-admission/` are restricted to the server account because the CLI does not configure Windows ACLs itself.
- Successful transactions remove their temporary whitelist backup. Failed transactions retain recovery material if rollback is uncertain.
- The mod does not change firewall rules, routing, DNS, proxy configuration, router settings or WAN exposure.

### Proxy addresses

The optional `trusted-proxy-cidrs.json` file is for audit classification only. It does not grant network access and is not a firewall allowlist. The server records the socket peer address it actually sees. If a proxy sits in front of the server, that address may be the proxy, not the player. This mod does not parse the HAProxy PROXY protocol. Never interpret a proxy peer as a player's actual IP or as an address approved for firewall trust.

Copy `trusted-proxy-cidrs.example.json` only if you have a reason to classify proxy peer ranges. Use the provider's current official IPv4 ranges and update the `verified_on` date. The snapshot expires for classification after 30 days. Without a valid current file, source classification stays `unknown`.

## Install and configure a server

1. Make a backup of the server instance and its `whitelist.json`.
2. Confirm the server is a compatible Forge 1.7.10 server with a Mixin 0.8+ provider.
3. Copy `TemporaryAdmission-Forge1710.jar` into that instance's `mods/` directory.
4. Copy `listen-server.example.json` to `listen-server.json` in the server root.
5. Edit the config. Use a unique ID for each server instance. `server_root: "."` means the directory containing `server.properties`. Leave `enabled: false` for the first test.
6. Keep `online-mode=true` and `white-list=true` in `server.properties`.
7. Start a disposable copy first. Confirm the startup activation check passes, the Mixin applies, and a real authenticated client can join through a temporary admission window.
8. Only after those checks, set `enabled: true` and deploy to the intended server.

Example:

```json
{
  "server_id": "survival-main",
  "server_root": ".",
  "enabled": false
}
```

The server's process working directory must be its server root. If your launcher starts the process from another directory, configure the launcher to use the instance root as its working directory. The config root is checked against the actual running server directory to prevent accidentally sharing state between instances.

### State directory

The default state directory is:

```
SERVER_ROOT/.temporary-admission/
```

This default is the same for the Java hook and CLI on Linux, macOS and Windows. If you choose a custom path, set the same absolute path in the server JVM and the CLI:

- JVM: `-Dtemporaryadmission.stateDir=/absolute/path/to/admission-state`
- CLI: `--state-dir /absolute/path/to/admission-state` or `TEMPORARY_ADMISSION_STATE_DIR`.

Do not use different state directories for the server and CLI.

## Operator CLI

Requires Python 3.9+. The CLI includes Linux and Windows locking/worker implementations; the Windows path has not yet been exercised on a Windows host. Run from the server root or pass `--server-root` explicitly.

Linux:

```bash
python3 bin/listen --server-root /srv/minecraft/survival-main --count 2 --duration 120
python3 bin/listen --server-root /srv/minecraft/survival-main --status
python3 bin/listen --server-root /srv/minecraft/survival-main --stop
```

Windows PowerShell:

```powershell
py .\bin\listen --server-root "D:\Minecraft\survival-main" --count 2 --duration 120
py .\bin\listen --server-root "D:\Minecraft\survival-main" --status
py .\bin\listen --server-root "D:\Minecraft\survival-main" --stop
```

Options:
- `--count N`: maximum number of new authenticated accounts (default 1, maximum 50).
- `--duration SECONDS`: admission window duration (default 30, maximum 3600).
- `--status`: show the current/last window and resolved state directory.
- `--stop`: close the active window.
- `--json`: emit one compact JSON object for management frontends; human-readable output remains the default.
- `--server-root PATH`: server instance directory (default: current working directory).
- `--state-dir PATH`: custom shared state directory; must match the JVM property if one is set.

Opening a window creates a background heartbeat worker. If that worker dies, the server fails closed for new admissions after five seconds. Existing whitelist members and operators continue through vanilla logic.

When enabled, successful startup validation writes a private `.temporary-admission/runtime.json` marker only after the required login Mixin is confirmed, online-mode/whitelist and runtime APIs are checked, and interrupted-admission recovery completes. The marker includes the canonical server root, configured server ID, JVM PID and JVM start timestamp. Crucible cross-checks that timestamp against Linux /proc start ticks to reject PID reuse. Crucible verifies that the PID is still a Java process with the expected server-root working directory before enabling its Open Window control; stale or mismatched markers are rejected.

## Build from source

Requires JDK 9+ (the build uses `javac --release 8`), Python 3.9+, Bash, and the dependencies from a compatible Forge 1.7.10 server/modpack installation.

Set `MINECRAFT_SERVER_ROOT` to the server/modpack directory. The build script discovers the Forge universal JAR, Minecraft server JAR, ASM all JAR, LaunchWrapper and a Mixin JAR. If more than one LaunchWrapper version is present, specify it explicitly.

```bash
MINECRAFT_SERVER_ROOT=/path/to/forge-1.7.10-server ./build.sh
```

Optional explicit dependency variables:
- `FORGE_UNIVERSAL_JAR`
- `MINECRAFT_SERVER_JAR`
- `ASM_JAR`
- `LAUNCHWRAPPER_JAR`
- `MIXIN_JAR`
- `JAVA_BIN`

The build compiles the live Mixin-based mod and runs:
- Raw obfuscated and SRG bytecode compatibility harnesses (test-only; the old transformer is not shipped in the runtime JAR).
- 21 Java admission/recovery/runtime-marker scenarios.
- Raw shipped-jar and SRG mapping reflection checks.
- 17 Python CLI tests and 6 source-security regression tests.
- Static Mixin registration, priority and vanilla-client compatibility checks.

## Compatibility and release notes

- The login hook targets Minecraft 1.7.10's `ServerConfigurationManager.func_148542_a(SocketAddress, GameProfile)` and its SRG whitelist decision `func_152607_e(GameProfile)`.
- The Mixin has priority 2000 and is required. If it fails to apply, startup validation fails rather than silently pretending admission is active.
- The runtime mod uses no hardcoded server name or desktop path. Each instance has its own `server_id` and root.
- The CLI uses per-instance state and supports POSIX and Windows locking implementations. Windows locking has not yet been exercised in a real Windows server environment.
- No automated compatibility is claimed for another modpack until its actual runtime is tested.

## Repository contents

- `src/`: Forge coremod, server-only Mixin and admission/recovery engine.
- `bin/listen`: portable operator CLI.
- `tests/`: CLI regression suite.
- `resources/`: required server-only Mixin configuration.
- `build.sh`: dependency-aware build and integration harness.
- `listen-server.example.json`: per-instance configuration template.
- `trusted-proxy-cidrs.example.json`: optional audit-only proxy CIDR template.

## License

MIT. See [LICENSE](LICENSE).
