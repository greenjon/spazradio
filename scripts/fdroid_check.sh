#!/usr/bin/env bash
# Run F-Droid's own reproducible-build check locally, the way the fdroiddata CI "fdroid build" job does:
# fdroidserver builds the tagged commit from GitHub inside F-Droid's buildserver image, downloads our signed
# app-release.apk from the GitHub release (Binaries: in the metadata) and compares the two.
#
#   scripts/fdroid_check.sh [versionCode]     # default: the last build entry in docs/fdroid/llm.slop.spazradio.yml
#
# Needs podman (or CONTAINER=docker) and network. The tag must be pushed and its GitHub release must carry
# app-release.apk. The build runs from GitHub, not from this working tree. Output and logs go to
# build/fdroid-check/. Exit 0 = F-Droid would publish our signed APK.
set -euo pipefail

APPID=llm.slop.spazradio
ROOT=$(cd "$(dirname "$0")/.." && pwd)
META="$ROOT/docs/fdroid/$APPID.yml"
IMAGE=registry.gitlab.com/fdroid/fdroidserver:buildserver-trixie
CONTAINER=${CONTAINER:-podman}
VERCODE=${1:-$(grep -E '^ +versionCode:' "$META" | tail -1 | awk '{print $2}')}
OUT="$ROOT/build/fdroid-check"

rm -rf "$OUT" && mkdir -p "$OUT/metadata"
cp "$META" "$OUT/metadata/"
# The minimal fdroiddata config the build needs; the real one only adds repo/signing settings for publishing.
printf 'sdk_path: /opt/android-sdk\n' > "$OUT/config.yml"
chmod 600 "$OUT/config.yml"

echo "F-Droid build of $APPID:$VERCODE in $IMAGE (logs: $OUT/build.log)"
"$CONTAINER" run --rm -v "$OUT:/fdroiddata:Z" "$IMAGE" bash -c '
  set -e
  source /etc/profile.d/bsenv.sh
  git clone -q --depth 1 https://gitlab.com/fdroid/fdroidserver.git $fdroidserver
  chown -R vagrant /fdroiddata $home_vagrant
  cd /fdroiddata
  sudo --preserve-env --user vagrant env PATH=$fdroidserver:$PATH PYTHONPATH=$fdroidserver HOME=$home_vagrant \
    fdroid build --verbose --test --on-server --no-tarball '"$APPID:$VERCODE"' || rc=$?
  chown -R 0:0 /fdroiddata   # rootless podman: container root is you, so the host can clean build/ up
  exit ${rc:-0}
' 2>&1 | tee "$OUT/build.log" | grep -E --line-buffered 'ERROR|CRITICAL|Exception|match|BUILD (SUCCESSFUL|FAILED)|Successfully built|failed' || true

# fdroidserver keeps the downloaded reference APK in tmp/binaries/ only when it matched the build.
if [ -e "$OUT/tmp/binaries/${APPID}_$VERCODE.binary.apk" ]; then
  echo "REPRODUCIBLE: F-Droid's build of $VERCODE matches the GitHub app-release.apk."
else
  echo "NOT REPRODUCIBLE (or build failed): see $OUT/build.log; diffoscope the APKs under $OUT/tmp/ and $OUT/unsigned/."
  exit 1
fi
