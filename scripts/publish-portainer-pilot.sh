#!/usr/bin/env bash
# Publish this one owner-requested SYNTHETIC-only pilot. No volumes are read.
set -euo pipefail
umask 077
bundle=${1:?Expected the checked CI bundle}
out=${2:?Expected a fresh output directory}
revision=3ed810a5501401b06ef92119aea076663b33731e
cd "$bundle"
sha256sum -c SHA256SUMS
grep -Fx "source_commit=$revision" BUILD.info
grep -Fx 'deployment_scope=synthetic-private-nas' BUILD.info
grep -Fx 'production_release=not_authorized' BUILD.info
# Refuse a different repository owner instead of redirecting authorization.
[[ ${GHCR_OWNER,,} == kovacdamjan ]]
docker image load -i images.tar.gz
sh scripts/verify-portainer-images.sh
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
mkdir "$scratch/authorized" "$scratch/anonymous" "$out"
export DOCKER_CONFIG="$scratch/authorized"
printf '%s' "${GHCR_TOKEN:?Missing workflow registry permission}" |
  docker login ghcr.io -u "${GHCR_ACTOR:?Missing workflow actor}" --password-stdin
unset GHCR_TOKEN

for component in db backend frontend; do
  local_ref="mybiz-nas-$component:$revision"
  # A new one-off package name uses GHCR's private-by-default publication.
  remote="ghcr.io/kovacdamjan/mybiz-synology-pilot-47325246425-$component"
  tagged="$remote:$revision"
  if docker --config "$scratch/anonymous" manifest inspect "$tagged" >/dev/null 2>&1; then
    echo "Refusing to overwrite an anonymously visible image: $remote" >&2
    exit 1
  fi
  docker image tag "$local_ref" "$tagged"
  docker push "$tagged" | tee "$scratch/push-$component"
  digest=$(awk '$2=="digest:" && $3~/^sha256:[a-f0-9]+$/ {print $3}' "$scratch/push-$component")
  [[ $digest =~ ^sha256:[a-f0-9]{64}$ ]]
  pinned="$remote@$digest"
  docker pull --platform linux/amd64 "$pinned"
  expected=$(awk -v ref="$local_ref" '$2==ref {print $1}' IMAGE_IDS)
  [[ $(docker image inspect --format '{{.Id}} {{.Os}}/{{.Architecture}}' "$pinned") == "$expected linux/amd64" ]]
  if docker --config "$scratch/anonymous" manifest inspect "$pinned" >"$scratch/anonymous-$component.log" 2>&1; then
    echo 'Unexpected anonymous access; will not hand off this registry.' >&2
    exit 1
  fi
  grep -Eiq 'denied|unauthorized|authentication required|forbidden|insufficient_scope' "$scratch/anonymous-$component.log"
  printf '%s %s\n' "$component" "$pinned" >> "$out/GHCR_IMAGES"
done

python3 - "$out" "$revision" <<'PY'
import sys
from pathlib import Path
out, revision = Path(sys.argv[1]), sys.argv[2]
compose = Path("portainer.compose.yml").read_text()
refs = dict(line.split() for line in (out / "GHCR_IMAGES").read_text().splitlines())
assert set(refs) == {"db", "backend", "frontend"}
for component, remote in refs.items():
    local = f"image: mybiz-nas-{component}:{revision}"
    assert compose.count(local) == 1
    compose = compose.replace(local, "image: " + remote)
assert compose.count("pull_policy: never") == 3
compose = compose.replace("pull_policy: never", "pull_policy: missing")
(out / "portainer.ghcr.compose.yml").write_text(compose)
PY
cp BUILD.info "$out/"
(cd "$out" && sha256sum BUILD.info GHCR_IMAGES portainer.ghcr.compose.yml > SHA256SUMS)
printf '%s\n' 'All three private amd64 images match the checked pilot exactly. Stack remains synthetic-only.'
