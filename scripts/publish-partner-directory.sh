#!/usr/bin/env bash
# Exact verified candidate tags only. No latest update or DSM/NAS access.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${GITHUB_REPOSITORY:-}" == KovacDamjan/mybiz ]]
[[ "${GITHUB_REF:-}" == refs/heads/develop && "${GITHUB_SHA:-}" =~ ^[a-f0-9]{40}$ ]]
[[ "${GITHUB_RUN_ID:-}" =~ ^[0-9]+$ && "${GITHUB_RUN_ATTEMPT:-}" =~ ^[0-9]+$ ]]
scratch=$(mktemp -d)
volume="mybiz-furs-ci-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
created=''
cleanup(){
  [[ -z "$created" ]] || docker volume rm "$volume" >/dev/null 2>&1 || true
  rm -rf -- "$scratch"
}
trap cleanup EXIT
export DOCKER_CONFIG="$scratch/auth"
mkdir -m 700 "$DOCKER_CONFIG" "$scratch/anon" "$scratch/front"
printf '%s' "${GHCR_TOKEN:?}" | docker login ghcr.io -u "${GITHUB_ACTOR:?}" --password-stdin
unset GHCR_TOKEN
base=ghcr.io/kovacdamjan/mybiz-synology-pilot-47325246425
db="$base-db@sha256:b801576b9389c727ffd2b9f9c2e0b3750efdb15707671ebfb2e3d12c8f49909c"
anon_denied() {
    if docker --config "$scratch/anon" manifest inspect "$1" >"$scratch/anonymous.log" 2>&1; then
        echo 'Unexpected anonymous registry access; refusing handoff.' >&2; exit 1
    fi
    grep -Eiq 'denied|unauthorized|authentication required|forbidden|insufficient_scope' "$scratch/anonymous.log"
}
for ref in "$db" "$base-backend:latest" "$base-frontend-loopback:latest"; do
    docker manifest inspect "$ref" >/dev/null
    anon_denied "$ref"
done
docker pull --platform linux/amd64 "$db"
docker build --platform linux/amd64 --label org.opencontainers.image.revision="$GITHUB_SHA" -t mybiz-partner-backend:ci backend
# Run as the image's rootless user. No application network, volume, profile or database.
docker volume create "$volume" >/dev/null
created=yes
docker run --rm --read-only --tmpfs /tmp:size=104857600,mode=1777 --cap-drop ALL \
    --security-opt=no-new-privileges -v "$volume:/app/partner-directory" \
    --entrypoint java mybiz-partner-backend:ci -Xmx256m -cp /app/directory si.mybiz.directory.FursDirectorySync --once
docker run --rm --network none --read-only -v "$volume:/app/partner-directory:ro" \
    --entrypoint sh mybiz-partner-backend:ci -ec 'test "$(wc -l < /app/partner-directory/index.tsv)" -gt 1000'
echo 'Both live public FURS lists produced a local read-only business index; no data retained in the deliverable.'
docker volume rm "$volume" >/dev/null
created=''
docker build --platform linux/amd64 -t mybiz-partner-front-base:ci frontend
sed 's@http://backend:8080@http://127.0.0.1:8081@g' frontend/nginx.conf > "$scratch/front/default.conf"
test "$(grep -c 'proxy_pass http://127.0.0.1:8081' "$scratch/front/default.conf")" = 3
printf 'FROM mybiz-partner-front-base:ci\nCOPY default.conf /etc/nginx/conf.d/default.conf\n' |
    docker build --platform linux/amd64 --label org.opencontainers.image.revision="$GITHUB_SHA" -t mybiz-partner-frontend:ci -f - "$scratch/front"
docker run --pull=never --rm --entrypoint cat mybiz-partner-frontend:ci /etc/nginx/conf.d/default.conf | cmp "$scratch/front/default.conf" -
id() { docker image inspect --format '{{.Id}}' "$1"; }
arch() { test "$(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$1")" = linux/amd64; }
for ref in "$db" mybiz-partner-backend:ci mybiz-partner-frontend:ci; do arch "$ref"; done
sh scripts/rehearse-loopback-current.sh "$(id "$db")" "$(id mybiz-partner-backend:ci)" "$(id mybiz-partner-frontend:ci)"
publish(){
  local source="$1" repo="$2" tag digest ref
  tag="$repo:partner-$GITHUB_SHA-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
  docker tag "$source" "$tag"
  docker push "$tag" > "$scratch/push.log"
  digest=$(awk '$2=="digest:" && $3~/^sha256:[a-f0-9]+$/ {print $3}' "$scratch/push.log")
  [[ "$digest" =~ ^sha256:[a-f0-9]{64}$ ]]
  ref="$repo@$digest"
  docker pull --platform linux/amd64 "$ref" >&2
  test "$(id "$ref")" = "$(id "$source")"
  arch "$ref"
  anon_denied "$ref"
  printf '%s\n' "$ref"
}
backend=$(publish mybiz-partner-backend:ci "$base-backend")
frontend=$(publish mybiz-partner-frontend:ci "$base-frontend-loopback")
out="${RUNNER_TEMP:?}/partner-handoff"
mkdir -m 700 "$out"
python3 - "$out/portainer.compose.yml" "$backend" "$frontend" <<'PY'
from pathlib import Path
import sys
dest, backend, frontend = sys.argv[1:]
base = Path("deploy/portainer.loopback.compose.yml").read_text()
overlay = Path("deploy/portainer.partner-directory.compose.override.yml").read_text()
sections = overlay.split("\n  partner-directory:\n", 1)
mount = sections[0].split("\n  backend:\n")[1]
sidecar, tail = sections[1].split("\nnetworks:\n", 1)
network, volumes = tail.split("\nvolumes:\n", 1)
assert base.count("\n  frontend:\n") == 1
base = base.replace("\n  frontend:\n", "\n"+mount+"\n  frontend:\n")
base = base.replace("\nnetworks:\n", "\n  partner-directory:\n"+sidecar+"\nnetworks:\n"+network+"\n")
base += volumes
base = base.replace("ghcr.io/kovacdamjan/mybiz-synology-pilot-47325246425-backend:latest", backend)
base = base.replace("ghcr.io/kovacdamjan/mybiz-synology-pilot-47325246425-frontend-loopback:latest", frontend)
base = base.replace("      DB_URL: jdbc:postgresql://127.0.0.1:5432/mybiz", "      DB_URL: jdbc:postgresql://127.0.0.1:5432/mybiz\n      SPRING_DATASOURCE_URL: jdbc:postgresql://127.0.0.1:5432/mybiz")
Path(dest).write_text(base)
PY
DB_PASSWORD=config-check MYBIZ_TOTP_KEY=config-check docker compose -f "$out/portainer.compose.yml" config --format json |
python3 -c '
import json,sys
x=json.load(sys.stdin)
b=x["services"]["backend"]
s=x["services"]["partner-directory"]
assert s["image"]==b["image"] and not s.get("environment") and s["read_only"]
assert set(s["networks"])=={"partner-feed"} and x["networks"]["loopbackweb"]["internal"]
assert s["volumes"][0]["source"]=="partner-directory" and len(s["volumes"])==1
assert b["volumes"][0]["source"]=="partner-directory" and b["volumes"][0]["read_only"]
assert b["network_mode"]=="service:db" and x["volumes"]["data"]["external"]
assert all("@sha256:" in image["image"] and not image.get("ports") for image in x["services"].values())'
cp docs/PARTNER_DIRECTORY.md "$out/NAMSTITEV.md"
printf 'scope=private-partner-directory-candidate\ncommit=%s\nci_run=%s\ndb=%s\nbackend=%s\nfrontend=%s\n' \
   "$GITHUB_SHA" "$GITHUB_RUN_ID" "$db" "$backend" "$frontend" | tee "$out/BUILD.info"
(cd "$out" && sha256sum BUILD.info NAMSTITEV.md portainer.compose.yml > SHA256SUMS)
