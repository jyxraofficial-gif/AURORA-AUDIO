#!/usr/bin/env bash
set -euo pipefail

UPSTREAM_URL="https://github.com/ExelecAKL/OpenWalkman.git"
UPSTREAM_COMMIT="\${OPENWALKMAN_COMMIT:?Set OPENWALKMAN_COMMIT to a pinned upstream SHA}"
MARKER_FILE=".openwalkman-upstream-commit"
WORK_DIR="\${RUNNER_TEMP:-/tmp}/openwalkman-import-$UPSTREAM_COMMIT"
SOURCE_DIR="$WORK_DIR/source"

if [[ -f "$MARKER_FILE" ]] && [[ "$(tr -d '\r\n' < "$MARKER_FILE")" == "$UPSTREAM_COMMIT" ]]; then
  echo "OpenWalkman upstream $UPSTREAM_COMMIT is already imported; skipping."
  exit 0
fi

rm -rf "$WORK_DIR"
mkdir -p "$SOURCE_DIR"
git -C "$SOURCE_DIR" init -q
git -C "$SOURCE_DIR" remote add origin "$UPSTREAM_URL"
git -C "$SOURCE_DIR" fetch --depth 1 origin "$UPSTREAM_COMMIT"
git -C "$SOURCE_DIR" checkout --detach FETCH_HEAD
RESOLVED_COMMIT="$(git -C "$SOURCE_DIR" rev-parse HEAD)"
if [[ "$RESOLVED_COMMIT" != "$UPSTREAM_COMMIT" ]]; then
  echo "::error::Fetched OpenWalkman $RESOLVED_COMMIT, expected $UPSTREAM_COMMIT"
  exit 1
fi

mkdir -p licenses/openwalkman
for f in LICENSE NOTICE THIRD_PARTY_LICENSES.md; do
  if [[ -f "$SOURCE_DIR/$f" ]]; then cp "$SOURCE_DIR/$f" "licenses/openwalkman/$f"; fi
done

test -d "$SOURCE_DIR/native" && test -f "$SOURCE_DIR/Cargo.toml" && test -d "$SOURCE_DIR/src" || {
  echo "::error::Pinned OpenWalkman workspace is incomplete"; exit 1;
}
test -d "$SOURCE_DIR/native/assets" || {
  echo "::error::Upstream native/assets directory missing"; exit 1;
}
test -d "$SOURCE_DIR/native/res" || {
  echo "::error::Upstream native/res directory missing"; exit 1;
}

mkdir -p engine/openwalkman
rm -rf engine/openwalkman/native engine/openwalkman/src
cp -a "$SOURCE_DIR/native" engine/openwalkman/native
cp -a "$SOURCE_DIR/src" engine/openwalkman/src
cp "$SOURCE_DIR/Cargo.toml" engine/openwalkman/Cargo.toml

rm -rf engine/openwalkman/native/assets engine/openwalkman/native/assets-android
cp -a "$SOURCE_DIR/native/assets" engine/openwalkman/native/assets
if [[ -d "$SOURCE_DIR/native/assets-android" ]]; then
  cp -a "$SOURCE_DIR/native/assets-android" engine/openwalkman/native/assets-android
fi

# Import the complete upstream Android bridge and its matching resource stack.
rm -rf app/src/main/java/app/wm/nativeplayer app/src/main/res
mkdir -p app/src/main/java/app/wm/nativeplayer app/src/main/res
find "$SOURCE_DIR/native/android" -maxdepth 1 -type f -name '*.java' -print0 |
  while IFS= read -r -d '' java_file; do
    cp "$java_file" app/src/main/java/app/wm/nativeplayer/
  done
for class in WmActivity.java WmMediaService.java WmStandardWidget.java WmCassetteWidget.java WmMediaButtonReceiver.java WmApkProvider.java; do
  test -f "app/src/main/java/app/wm/nativeplayer/$class" || {
    echo "::error::Required upstream Android class $class was not found"; exit 1;
  }
done
cp -a "$SOURCE_DIR/native/res/." app/src/main/res/

python3 - <<'PY'
from pathlib import Path
import re
p = Path("app/src/main/res/values/strings.xml")
s = p.read_text()
s, count = re.subn(
    r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
    r'\1Velora\2',
    s,
    count=1,
)
if count != 1:
    raise SystemExit("Expected exactly one app_name string in upstream resources")
p.write_text(s)
PY

printf '%s\n' "$UPSTREAM_COMMIT" > "$MARKER_FILE"

git add "$MARKER_FILE" engine/openwalkman licenses/openwalkman app/src/main/java/app/wm/nativeplayer app/src/main/res
if git diff --cached --quiet; then
  echo "No upstream source changes to commit."
  exit 0
fi
git -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -m "Import complete OpenWalkman Android widget and resource stack"
git push origin "HEAD:\${GITHUB_REF_NAME}"
