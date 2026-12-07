#!/usr/bin/env bash
# Owner-requested TEST trial only. Never change an existing latest tag or NAS.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${GITHUB_REPOSITORY:-}" == KovacDamjan/mybiz ]]
[[ "${GITHUB_REF:-}" == refs/heads/develop && "${GITHUB_SHA:-}" =~ ^[a-f0-9]{40}$ ]]
[[ "${GITHUB_RUN_ID:-}" =~ ^[0-9]+$ && "${GITHUB_RUN_ATTEMPT:-}" =~ ^[0-9]+$ ]]
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
export DOCKER_CONFIG="$scratch/auth"
mkdir -m 700 "$DOCKER_CONFIG" "$scratch/anon" "$scratch/front"
printf '%s' "${GHCR_TOKEN:?}" | docker login ghcr.io -u "${GITHUB_ACTOR:?}" --password-stdin
unset GHCR_TOKEN
base=ghcr.io/kovacdamjan/mybiz-synology-pilot-47325246425
db="$base-db@sha256:b801576b9389c727ffd2b9f9c2e0b3750efdb15707671ebfb2e3d12c8f49909c"
anon_denied() {
    if docker --config "$scratch/anon" manifest inspect "$1" >"$scratch/anonymous.log" 2>&1; then
        echo 'Unexpected anonymous registry access; refusing TEST handoff.' >&2; exit 1
    fi
    grep -Eiq 'denied|unauthorized|authentication required|forbidden|insufficient_scope' "$scratch/anonymous.log"
}
for ref in "$db" "$base-backend:latest" "$base-frontend-loopback:latest"; do
    docker manifest inspect "$ref" >/dev/null
    anon_denied "$ref"
done
docker pull --platform linux/amd64 "$db"
docker build --platform linux/amd64 --label org.opencontainers.image.revision="$GITHUB_SHA" -t mybiz-try-backend:ci backend
docker build --platform linux/amd64 -t mybiz-try-front-base:ci frontend
sed 's@http://backend:8080@http://127.0.0.1:8081@g' frontend/nginx.conf > "$scratch/front/default.conf"
test "$(grep -c 'proxy_pass http://127.0.0.1:8081' "$scratch/front/default.conf")" = 3
printf 'FROM mybiz-try-front-base:ci\nCOPY default.conf /etc/nginx/conf.d/default.conf\n' |
    docker build --platform linux/amd64 --label org.opencontainers.image.revision="$GITHUB_SHA" -t mybiz-try-frontend:ci -f - "$scratch/front"
docker run --pull=never --rm --entrypoint cat mybiz-try-frontend:ci /etc/nginx/conf.d/default.conf | cmp "$scratch/front/default.conf" -
id() { docker image inspect --format '{{.Id}}' "$1"; }
arch() { test "$(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$1")" = linux/amd64; }
for ref in "$db" mybiz-try-backend:ci mybiz-try-frontend:ci; do arch "$ref"; done
MYBIZ_LOOPBACK_TEST_ISSUANCE=true sh scripts/rehearse-loopback-current.sh "$(id "$db")" "$(id mybiz-try-backend:ci)" "$(id mybiz-try-frontend:ci)"
publish() {
    local source="$1" repo="$2" tag digest ref
    tag="$repo:try-$GITHUB_SHA-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
    docker tag "$source" "$tag"
    docker push "$tag" >"$scratch/push.log"
    digest=$(awk '$2=="digest:" && $3~/^sha256:[a-f0-9]+$/ {print $3}' "$scratch/push.log")
    [[ "$digest" =~ ^sha256:[a-f0-9]{64}$ ]]
    ref="$repo@$digest"
    docker pull --platform linux/amd64 "$ref" >&2
    test "$(id "$ref")" = "$(id "$source")"
    arch "$ref"
    anon_denied "$ref"
    printf '%s\n' "$ref"
}
backend=$(publish mybiz-try-backend:ci "$base-backend")
frontend=$(publish mybiz-try-frontend:ci "$base-frontend-loopback")
out="${RUNNER_TEMP:?}/synthetic-try"
mkdir -m 700 "$out"
python3 - "$out/portainer.test.compose.yml" "$db" "$backend" "$frontend" <<'PY'
from pathlib import Path
import re
import sys
dest, *images = sys.argv[1:]
template = Path("deploy/portainer.loopback.compose.yml").read_text()
assert all(re.fullmatch(r"ghcr\.io/kovacdamjan/[a-z0-9-]+@sha256:[a-f0-9]{64}", image) for image in images)
assert len(re.findall(r"^    image: ", template, re.M)) == len(images) == 3
images = iter(images)
compose = re.sub(r"^    image: \S+$", lambda _: "    image: " + next(images), template, flags=re.M)
for old, new in {
    'MYBIZ_TEST_ISSUANCE: "false"': 'MYBIZ_TEST_ISSUANCE: "true"',
    '${MYBIZ_DB_VOLUME:-mybiz_data}': 'mybiz_trial_data',
    '${MYBIZ_LOOPBACK_IP:-172.26.0.2}': '172.26.0.2',
    '${MYBIZ_LOOPBACK_SUBNET:-172.26.0.0/16}': '172.26.0.0/16',
    '${MYBIZ_LOOPBACK_DYNAMIC_RANGE:-172.26.0.8/29}': '172.26.0.8/29',
}.items():
    assert compose.count(old) == 1
    compose = compose.replace(old, new)
Path(dest).write_text("# TEST ONLY — synthetic data only. Do not mount mybiz_data.\n"+compose)
PY
DB_PASSWORD=synthetic-config-check MYBIZ_TOTP_KEY=synthetic-config-check \
docker compose -f "$out/portainer.test.compose.yml" config --format json | python3 -c '
import json,sys
x=json.load(sys.stdin)
assert x["volumes"]["data"]["name"] == "mybiz_trial_data" and x["volumes"]["data"]["external"]
assert x["networks"]["loopbackweb"]["internal"]
assert x["services"]["backend"]["environment"]["MYBIZ_TEST_ISSUANCE"] == "true"
assert x["services"]["backend"]["environment"]["MYBIZ_RECURRING_DRAFTS"] == "false"
assert all(not s.get("ports") and not s.get("volumes") for n,s in x["services"].items() if n!="db")
assert all("@sha256:" in s["image"] and s["platform"]=="linux/amd64" for s in x["services"].values())
'
printf 'scope=synthetic-test-only\ncommit=%s\nci_run=%s\nplatform=linux/amd64\ndb=%s\nbackend=%s\nfrontend=%s\n' \
    "$GITHUB_SHA" "$GITHUB_RUN_ID" "$db" "$backend" "$frontend" | tee "$out/BUILD.info"
cp docs/SYNOLOGY_TRIAL.md "$out/NAMSTITEV.md"
(cd "$out" && sha256sum BUILD.info NAMSTITEV.md portainer.test.compose.yml > SHA256SUMS)
