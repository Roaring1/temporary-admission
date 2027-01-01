#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SERVER="${MINECRAFT_SERVER_ROOT:-}"
if [[ -z "$SERVER" ]]; then
  echo "Set MINECRAFT_SERVER_ROOT to a Forge 1.7.10 server/modpack directory." >&2
  exit 2
fi
SERVER="$(cd "$SERVER" && pwd)"
JAVA_BIN="${JAVA_BIN:-$(command -v java || true)}"
if [[ -z "$JAVA_BIN" ]]; then
  echo "Java was not found; set JAVA_BIN to a JDK 8+ executable." >&2
  exit 2
fi

find_one() {
  local description="$1" override="$2" pattern="$3"
  if [[ -n "$override" ]]; then
    [[ -f "$override" ]] || { echo "$description not found: $override" >&2; exit 2; }
    printf '%s\n' "$override"
    return
  fi
  local -a found=()
  while IFS= read -r -d '' file; do found+=("$file"); done < <(find "$SERVER" -type f -path "$pattern" -print0 2>/dev/null)
  if [[ "${#found[@]}" -ne 1 ]]; then
    echo "Expected exactly one $description under $SERVER, found ${#found[@]}." >&2
    echo "Set the corresponding build environment variable to select it explicitly." >&2
    exit 2
  fi
  printf '%s\n' "${found[0]}"
}

FORGE_JAR="$(find_one 'Forge universal JAR' "${FORGE_UNIVERSAL_JAR:-}" '*/forge-*-universal.jar')"
MC_JAR="$(find_one 'Minecraft 1.7.10 server JAR' "${MINECRAFT_SERVER_JAR:-}" '*/minecraft_server*.jar')"
ASM_JAR="$(find_one 'ASM all JAR' "${ASM_JAR:-}" '*/org/ow2/asm/asm-all/*/asm-all-*.jar')"
LAUNCHWRAPPER_JAR="$(find_one 'LaunchWrapper JAR' "${LAUNCHWRAPPER_JAR:-}" '*/net/minecraft/launchwrapper/*/launchwrapper-*.jar')"
MIXIN_JAR="$(find_one 'Mixin 0.8+ JAR' "${MIXIN_JAR:-}" '*/mods/*mixin*.jar')"

CP="$FORGE_JAR:$MC_JAR:$ASM_JAR:$LAUNCHWRAPPER_JAR:$MIXIN_JAR"
BUILD="$ROOT/build"
CLASSES="$BUILD/classes"
TESTS="$BUILD/test-classes"
rm -rf "$CLASSES" "$TESTS"
mkdir -p "$CLASSES" "$TESTS"

for required in "$FORGE_JAR" "$MC_JAR" "$ASM_JAR" "$LAUNCHWRAPPER_JAR" "$MIXIN_JAR"; do
  [[ -r "$required" ]] || { echo "Unreadable build dependency: $required" >&2; exit 2; }
done

# Ship only runtime classes. The legacy ASM transformer is compiled into the
# test harness only; the live implementation is the required server Mixin.
find "$ROOT/src/net/roaring/minecraft/admission" -name '*.java' \
  ! -name '*Harness.java' ! -name 'AdmissionTransformer.java' -print0 |
  xargs -0 javac --release 8 -proc:none -encoding UTF-8 -cp "$CP" -d "$CLASSES"

javac --release 8 -proc:none -encoding UTF-8 -cp "$CP:$CLASSES" -d "$TESTS" \
  "$ROOT/src/net/roaring/minecraft/admission/AdmissionTransformer.java" \
  "$ROOT/src/net/roaring/minecraft/admission/AdmissionTransformerHarness.java" \
  "$ROOT/src/net/roaring/minecraft/admission/AdmissionHookHarness.java" \
  "$ROOT/src/net/roaring/minecraft/admission/ServerApiHarness.java"

mkdir -p "$BUILD/jar"
cp "$ROOT/manifest.mf" "$BUILD/manifest.mf"
cp "$ROOT/resources/mixins.temporaryadmission.json" "$CLASSES/mixins.temporaryadmission.json"
jar cfm "$BUILD/jar/TemporaryAdmission-Forge1710.jar" "$BUILD/manifest.mf" -C "$CLASSES" .

if ! javap -classpath "$CLASSES" -v net.roaring.minecraft.admission.AdmissionMod |
  grep -F 'acceptableRemoteVersions="*"' >/dev/null; then
  echo "FAIL: the server-only mod must allow vanilla clients." >&2
  exit 1
fi
if ! javap -classpath "$CLASSES" -v net.roaring.minecraft.admission.mixin.AdmissionLoginMixin |
  grep -F 'priority=2000' >/dev/null; then
  echo "FAIL: the login-gate Mixin priority is not 2000." >&2
  exit 1
fi
if ! javap -classpath "$CLASSES:$MIXIN_JAR" -v net.roaring.minecraft.admission.mixin.AdmissionLoginMixin |
  grep -F 'func_152607_e' >/dev/null; then
  echo "FAIL: the Mixin no longer targets the expected SRG whitelist decision." >&2
  exit 1
fi
if ! grep -F 'Mixins.addConfiguration("mixins.temporaryadmission.json")' \
  "$ROOT/src/net/roaring/minecraft/admission/AdmissionLoadingPlugin.java" >/dev/null; then
  echo "FAIL: the coremod must explicitly register the required server Mixin config." >&2
  exit 1
fi
if ! grep -F 'FMLCorePlugin: net.roaring.minecraft.admission.AdmissionLoadingPlugin' "$ROOT/manifest.mf" >/dev/null; then
  echo "FAIL: manifest coremod entry point is incorrect." >&2
  exit 1
fi

echo "PASS: generic Forge 1.7.10 server-only mod metadata and required priority-2000 login Mixin."
"$JAVA_BIN" -cp "$CP:$CLASSES:$TESTS" net.roaring.minecraft.admission.AdmissionTransformerHarness "$MC_JAR" "$BUILD/oi-transformed.class"
"$JAVA_BIN" -cp "$CP:$CLASSES:$TESTS" net.roaring.minecraft.admission.AdmissionHookHarness
"$JAVA_BIN" -cp "$CP:$CLASSES:$TESTS" net.roaring.minecraft.admission.ServerApiHarness
python3 -m unittest discover -s "$ROOT/tests" -v

echo "Built: $BUILD/jar/TemporaryAdmission-Forge1710.jar"
echo "Build dependencies: Forge 1.7.10, Minecraft 1.7.10, ASM, LaunchWrapper and a Mixin 0.8+ provider."
echo "No server, mods folder, whitelist, launcher, or network configuration was changed."
