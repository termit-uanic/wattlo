#!/usr/bin/env bash
# Builds a release APK (R8 and the resource shrinker as in the store build) signed with the upload key, for installing
# on a real device before the bundle goes to Google Play.
#
#   tools/build_release_apk.sh BUILD_NO [phone|wear|both]      (default: phone)
#
# BUILD_NO is part of the version code, the same as in build_play_bundles.sh: use the number of the release that is being checked.
# The key store is the file named by WATTLO_UPLOAD_STORE. The passwords are asked here (nothing is echoed, nothing is
# written to a file) and handed to Gradle through the environment.
# The APKs are copied to ~/wattlo-play/ (outside the repository).
#
# Installing: when the app on the device came from Google Play it is signed with the Play app signing key. If that is not
# the upload key (compare the SHA256 printed below with App integrity > App signing in the Play Console), the APK does not
# install over it: `adb uninstall app.wattlo` first (settings and widgets are lost). The phone and the watch app also talk
# to each other (Data Layer) only when both are signed with the same key.
set -euo pipefail
cd "$(dirname "$0")/.."

BUILD_NO="${1:?usage: tools/build_release_apk.sh BUILD_NO [phone|wear|both]}"
WHICH="${2:-phone}"
STORE="${WATTLO_UPLOAD_STORE:?set WATTLO_UPLOAD_STORE to the path of the upload key store}"
[ -f "$STORE" ] || { echo "no key store: $STORE" >&2; exit 1; }
case "$WHICH" in
    phone) TASKS=(:phone:assembleRelease) ;;
    wear)  TASKS=(:wear:assembleRelease) ;;
    both)  TASKS=(:phone:assembleRelease :wear:assembleRelease) ;;
    *) echo "unknown target: $WHICH (phone, wear or both)" >&2; exit 1 ;;
esac

read -r -p "Key alias [upload]: " ALIAS
ALIAS="${ALIAS:-upload}"
read -r -s -p "Key store password: " STORE_PASSWORD; echo
read -r -s -p "Key password (Enter: the same): " KEY_PASSWORD; echo
KEY_PASSWORD="${KEY_PASSWORD:-$STORE_PASSWORD}"

export WATTLO_UPLOAD_STORE="$STORE"
export WATTLO_UPLOAD_KEY_ALIAS="$ALIAS"
export WATTLO_UPLOAD_STORE_PASSWORD="$STORE_PASSWORD"
export WATTLO_UPLOAD_KEY_PASSWORD="$KEY_PASSWORD"

./gradlew "${TASKS[@]}" -PbuildNo="$BUILD_NO"

VERSION="$(grep '^appVersion=' gradle.properties | cut -d= -f2)$(grep '^versionSuffix=' gradle.properties | cut -d= -f2)"
OUT="$HOME/wattlo-play"
mkdir -p "$OUT"
FILES=()
case "$WHICH" in phone|both)
    cp phone/build/outputs/apk/release/phone-release.apk "$OUT/wattlo-phone-$VERSION-$BUILD_NO.apk"
    FILES+=("$OUT/wattlo-phone-$VERSION-$BUILD_NO.apk") ;;
esac
case "$WHICH" in wear|both)
    cp wear/build/outputs/apk/release/wear-release.apk "$OUT/wattlo-watch-$VERSION-$BUILD_NO.apk"
    FILES+=("$OUT/wattlo-watch-$VERSION-$BUILD_NO.apk") ;;
esac

echo
echo "Signed with:"
for f in "${FILES[@]}"; do
    echo "  $f"
    keytool -printcert -jarfile "$f" 2>/dev/null | grep -E "SHA256|Owner" | sed 's/^/    /'
done
echo
echo "Install:  adb install -r <file>   (a different signature: adb uninstall app.wattlo first)"
echo "The SHA256 above is the upload certificate; the app on the device may be signed with the Play app signing key instead."
