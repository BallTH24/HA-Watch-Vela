#!/usr/bin/env bash
set -euo pipefail

# Verify built artifacts for HA-Watch-Vela:
#   a) Watch .rpk:
#      - confirm .jsc bytecode entries via unzip -l
#      - report app.jsc vs each pages/*/*.jsc to catch duplicated bundle bloat
#      - report total PNG bytes inside .rpk and check glow_*.png are pure RGB (no alpha/palette)
#   b) Android APK(s):
#      - apksigner verify --print-certs
#      - assert single signer (Signer #1 only, no Signer #2)
#      - assert APK SHA-1 matches openssl x509 -in watch/sign/release/certificate.pem -outform DER | openssl dgst -sha1

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK_DIR="/Volumes/UGREEN M.2/Dev/android-sdk"
APKSIGNER="$(find "$SDK_DIR/build-tools" -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
JAVA_HOME_21="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
if [[ -d "$JAVA_HOME_21" ]]; then
  export JAVA_HOME="$JAVA_HOME_21"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

CERT_PEM="$ROOT_DIR/watch/sign/release/certificate.pem"
RPK_FILE="$(ls -t "$ROOT_DIR"/watch/dist/*.rpk 2>/dev/null | head -n 1 || true)"
DEBUG_APK="$ROOT_DIR/android/app/build/outputs/apk/debug/app-debug.apk"
RELEASE_APK="$ROOT_DIR/android/app/build/outputs/apk/release/app-release.apk"

if [[ ! -f "$CERT_PEM" ]]; then
  echo "ERROR: Missing $CERT_PEM"
  exit 1
fi

PEM_SHA1="$(openssl x509 -in "$CERT_PEM" -outform DER | openssl dgst -sha1 | awk '{print tolower($NF)}')"
echo "================================================================"
echo "Expected DER Certificate SHA-1 (watch/sign/release/certificate.pem):"
echo "  $PEM_SHA1"
echo "================================================================"

echo ""
echo "[A] Watch QuickApp (.rpk) Verification"
if [[ -z "$RPK_FILE" || ! -f "$RPK_FILE" ]]; then
  echo "ERROR: No .rpk found under $ROOT_DIR/watch/dist/"
  exit 1
fi

RPK_BYTES="$(wc -c < "$RPK_FILE" | tr -d ' ')"
echo "  File: $RPK_FILE ($RPK_BYTES bytes)"
unzip -l "$RPK_FILE"

python3 - "$RPK_FILE" <<'PY'
import io, sys, zipfile
from PIL import Image

rpk = sys.argv[1]
with zipfile.ZipFile(rpk, "r") as z:
    infos = z.infolist()
    jsc_files = [i for i in infos if i.filename.endswith(".jsc")]
    js_files = [i for i in infos if i.filename.endswith(".js")]
    png_files = [i for i in infos if i.filename.endswith(".png")]

    print("\n  --- Bytecode (.jsc) Check ---")
    if not jsc_files:
        print("  FAIL: No .jsc files found in .rpk!")
        sys.exit(1)
    if js_files:
        print(f"  WARN: Plain .js files found: {[i.filename for i in js_files]}")
    for i in sorted(jsc_files, key=lambda x: x.filename):
        print(f"    {i.filename:32s} {i.file_size:8d} bytes")

    app_jsc = next((i.file_size for i in jsc_files if i.filename == "app.jsc"), 0)
    page_jsc = [i for i in jsc_files if i.filename.startswith("pages/")]
    max_page = max((i.file_size for i in page_jsc), default=0)
    if app_jsc == 0:
        print("  FAIL: app.jsc missing!")
        sys.exit(1)
    print(f"  Summary: app.jsc={app_jsc} B | max page .jsc={max_page} B | pages={len(page_jsc)}")
    if any(i.file_size > app_jsc * 1.15 for i in page_jsc):
        print("  WARN: A page .jsc is larger than app.jsc — check for duplicated module bundling!")
    else:
        print("  PASS: Singleton app.jsc holds shared runtime; pages are lightweight.")

    print("\n  --- PNG Asset Check ---")
    total_png = sum(i.file_size for i in png_files)
    for i in sorted(png_files, key=lambda x: x.filename):
        data = z.read(i.filename)
        im = Image.open(io.BytesIO(data))
        flag = ""
        if "glow_" in i.filename:
            if im.mode != "RGB" or im.size != (480, 480):
                print(f"  FAIL: {i.filename} must be 480x480 RGB, got {im.size} {im.mode}")
                sys.exit(1)
            if im.info.get("transparency") is not None or im.info.get("palette") is not None:
                print(f"  FAIL: {i.filename} must not have palette/transparency")
                sys.exit(1)
            flag = " [OK lossless RGB]"
        print(f"    {i.filename:32s} {im.size[0]:3d}x{im.size[1]:<3d} {im.mode:4s} {i.file_size:7d} B{flag}")
    print(f"  Total PNG bytes: {total_png} B ({total_png / 1024:.1f} KiB)")
PY

echo ""
echo "[B] Android APK Signature Verification"
if [[ -z "$APKSIGNER" || ! -x "$APKSIGNER" ]]; then
  echo "ERROR: apksigner not found in $SDK_DIR/build-tools"
  exit 1
fi
echo "  Using apksigner: $APKSIGNER"

verify_apk() {
  local label="$1"
  local apk="$2"
  if [[ ! -f "$apk" ]]; then
    echo "  SKIP: $label APK not found at $apk"
    return 1
  fi
  local apk_bytes
  apk_bytes="$(wc -c < "$apk" | tr -d ' ')"
  echo ""
  echo "  --- $label: $apk ($apk_bytes bytes) ---"
  local out
  out="$("$APKSIGNER" verify --print-certs -v "$apk")"
  echo "$out" | grep -E "Verifies|Verified using|Number of signers|Signer #|Signer:|certificate SHA-1|certificate DN" || true

  local signer_count
  signer_count="$(echo "$out" | awk -F': ' '/Number of signers:/{print $2; exit}' | tr -d '[:space:]')"
  if [[ "$signer_count" != "1" ]]; then
    echo "  FAIL: Expected exactly 1 signer, got '$signer_count'!"
    return 1
  fi

  local apk_sha1
  apk_sha1="$(echo "$out" | awk '/certificate SHA-1 digest:/{print tolower($NF); exit}' | tr -d '[:space:]')"
  echo "  APK SHA-1: $apk_sha1"
  if [[ "$apk_sha1" != "$PEM_SHA1" ]]; then
    echo "  FAIL: SHA-1 mismatch! APK=$apk_sha1 PEM=$PEM_SHA1"
    return 1
  fi
  echo "  PASS: Single signer & SHA-1 matches watch/sign/release/certificate.pem 100%."
}

OK_COUNT=0
verify_apk "DEBUG" "$DEBUG_APK" && OK_COUNT=$((OK_COUNT + 1)) || true
verify_apk "RELEASE" "$RELEASE_APK" && OK_COUNT=$((OK_COUNT + 1)) || true

if [[ "$OK_COUNT" -lt 2 ]]; then
  echo ""
  echo "ERROR: Expected both debug and release APKs to pass verification (passed=$OK_COUNT)."
  exit 1
fi

echo ""
echo "ALL ARTIFACT CHECKS PASSED."
