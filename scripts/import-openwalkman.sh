#!/usr/bin/env bash
set -euo pipefail

UPSTREAM_URL="https://github.com/ExelecAKL/OpenWalkman.git"
UPSTREAM_REF="${OPENWALKMAN_REF:-main}"
WORK_DIR="${RUNNER_TEMP:-/tmp}/openwalkman-import"
SOURCE_DIR="$WORK_DIR/source"

rm -rf "$WORK_DIR"
git clone --depth 1 --branch "$UPSTREAM_REF" "$UPSTREAM_URL" "$SOURCE_DIR"

# Keep the upstream license/notice alongside imported code.
mkdir -p licenses/openwalkman
for f in LICENSE NOTICE THIRD_PARTY_LICENSES.md; do
  if [[ -f "$SOURCE_DIR/$f" ]]; then cp "$SOURCE_DIR/$f" "licenses/openwalkman/$f"; fi
done

# Import the complete Rust/native implementation and runtime assets.
if [[ -d "$SOURCE_DIR/native" ]]; then
  rm -rf engine/openwalkman/native
  mkdir -p engine/openwalkman
  cp -a "$SOURCE_DIR/native" engine/openwalkman/native
else
  echo "::error::Upstream native/ directory not found"
  exit 1
fi

if [[ -d "$SOURCE_DIR/assets" ]]; then
  rm -rf engine/openwalkman/assets
  cp -a "$SOURCE_DIR/assets" engine/openwalkman/assets
fi

# Locate and import the Android Java bridge and its Android resources.
mkdir -p app/src/main/java/app/wm/nativeplayer
for class in WmActivity.java WmMediaService.java; do
  source_file="$(find "$SOURCE_DIR" -type f -name "$class" -print -quit)"
  if [[ -z "$source_file" ]]; then
    echo "::error::Required upstream Android class $class was not found"
    exit 1
  fi
  cp "$source_file" app/src/main/java/app/wm/nativeplayer/
done

while IFS= read -r -d '' resource_dir; do
  rel="${resource_dir#"$SOURCE_DIR/"}"
  target="app/src/main/res/$rel"
  mkdir -p "$(dirname "$target")"
  cp -a "$resource_dir" "$target"
done < <(find "$SOURCE_DIR" -type d \( -path '*/src/main/res' -o -path '*/android/res' \) -print0)

# Remove restricted third-party/Sony marks, bundled fonts and third-party artwork.
# Source code and OpenWalkman's own MIT-licensed assets remain.
find engine/openwalkman/assets app/src/main/res -type f 2>/dev/null \
  | grep -Ei '(sony|playstation|ps[45]_|third[-_ ]party|thirdparty|brand[-_]sony)' \
  | while IFS= read -r file; do rm -f "$file"; done
find engine/openwalkman/assets app/src/main/res -type f \( \
  -iname '*.ttf' -o -iname '*.otf' -o -iname '*.woff' -o -iname '*.woff2' \
  \) -delete

cat > engine/openwalkman/UPSTREAM.md <<'EOF'
# OpenWalkman source import

Imported from https://github.com/ExelecAKL/OpenWalkman
Ref: main (resolved at workflow execution time)
License and upstream notices are retained in ../../licenses/openwalkman/.

Sony trademarks, third-party marks/artwork and bundled fonts are excluded from this integration.
EOF

git add engine/openwalkman licenses/openwalkman app/src/main/java/app/wm/nativeplayer app/src/main/res
if git diff --cached --quiet; then
  echo "No upstream source changes to commit."
  exit 0
fi
git -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -m "Import OpenWalkman Rust engine and Android bridge"
git push origin "HEAD:${GITHUB_REF_NAME}"
