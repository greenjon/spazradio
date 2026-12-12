#!/usr/bin/env bash
# Build the SPAZ Radio website and publish it to the spazradio-site repo, which GitHub Pages serves at
# spazradio.greenjon.com (DNS: CNAME spazradio -> greenjon.github.io). The site repo holds only built files;
# greenjon-web's kit/publish_site.sh pushes them.
# Usage: scripts/publish_site.sh [--squash] [--site-repo DIR]
#   --squash  replace the site repo's history with one commit
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KIT="${GREENJON_WEB:-$ROOT/../greenjon-web}/kit"
SITE_REPO="$ROOT/../spazradio-site"
ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --squash) ARGS+=(--squash) ;;
    --site-repo) SITE_REPO="$2"; shift ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
  shift
done

BUILD="$(mktemp -d)"
trap 'rm -rf "$BUILD"' EXIT
python3 "$ROOT/scripts/build_website.py" --out "$BUILD/site"
"$KIT/publish_site.sh" "${ARGS[@]}" "$BUILD/site" "$SITE_REPO" https://github.com/greenjon/spazradio-site.git
