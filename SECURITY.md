# Security Policy

## Supported release

The currently maintained target is the experimental Minecraft Java 1.7.10 Forge build. The complete live-runtime profile tested so far is GTNH 2.9.0 / Forge 10.13.4.1614 / Crucible. Other modpacks and operating systems should be tested in isolation before deployment.

## Reporting a vulnerability

Please do not open a public issue containing exploit details, player IP addresses, authentication data, server paths, whitelist contents or private logs.

Use GitHub's private vulnerability reporting feature if it is enabled for this repository. Otherwise contact the repository maintainer privately through GitHub.

Include:
- Exact Minecraft, Forge, modpack, Java and Mixin versions.
- Whether online-mode and whitelist were enabled.
- A minimal reproduction using a disposable server.
- Sanitized logs and relevant configuration with secrets removed.

## Security invariants

- Never disable online-mode or the vanilla whitelist.
- Never grant operator privileges.
- Never trust a proxy-observed peer address as the player's actual IP.
- Never treat audit CIDRs as firewall policy.
- Do not use RCON or alter network/firewall configuration.
- Test crash recovery and rollback on a disposable copy before production.
- The runtime-ready marker is written only after the required Mixin, security configuration, runtime API and recovery checks pass; management clients must bind it to the live JVM PID, JVM start timestamp and canonical server root.
