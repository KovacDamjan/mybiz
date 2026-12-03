#!/bin/sh
# CI-only disposable rehearsal on a local Docker runner. Never run on the NAS.
set -eu
[ "${GITHUB_ACTIONS:-}" = true ] || { echo 'Run only on the disposable GitHub runner.' >&2; exit 1; }
[ "$#" -eq 1 ] || exit 1
package=$(CDPATH= cd -- "$1" && pwd -P)
script=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
. "$script/backup-common.sh"
require_local_docker
rev=$(sed -n 's/^source_commit=//p' "$package/BUILD.info")
case "$rev" in *[!0-9a-f]*|'') exit 1;; esac
[ "${#rev}" -eq 40 ] || exit 1
[ "$rev" = "${GITHUB_SHA:-}" ] || exit 1
suffix=${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}
case "$suffix" in *[!0-9-]*) exit 1;; esac
proj=mybiz-portainer-$suffix
scratch=$(mktemp -d)
tls=
made_volume=
export MYBIZ_DB_VOLUME="$proj-data"
export MYBIZ_FRONTEND_IP=172.30.252.2 MYBIZ_WEB_SUBNET=172.30.252.0/28 MYBIZ_WEB_DYNAMIC_RANGE=172.30.252.8/29
export DB_PASSWORD="$(openssl rand -hex 24)" MYBIZ_TOTP_KEY="$(openssl rand -base64 32)"
owner=portainer-ci-owner
password="$(openssl rand -hex 24)"
export MYBIZ_OWNER_USERNAME="$owner" MYBIZ_OWNER_PASSWORD="$password" MYBIZ_ORGANIZATION_NAME="Synthetic Portainer Company"
echo "::add-mask::$DB_PASSWORD"
echo "::add-mask::$MYBIZ_TOTP_KEY"
echo "::add-mask::$password"
export SSL_CERT_FILE="$scratch/cert.pem"
compose() { docker compose -p "$proj" -f "$package/portainer.compose.yml" "$@"; }
cleanup() {
    [ -z "$tls" ] || docker rm -f "$tls" >/dev/null 2>&1 || true
    compose down >/dev/null 2>&1 || true
    [ -z "$made_volume" ] || docker volume rm "$MYBIZ_DB_VOLUME" >/dev/null 2>&1 || true
    rm -rf -- "$scratch"
}
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$proj")" ] || die 'Rehearsal project already exists.'
if docker volume inspect "$MYBIZ_DB_VOLUME" >/dev/null 2>&1; then die 'Rehearsal volume already exists.'; fi
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

(cd "$package" && sha256sum -c SHA256SUMS >/dev/null)
# Only remove the three temporary release aliases; original build tags remain available.
while read -r _ ref; do
    case "$ref" in "mybiz-nas-db:$rev"|"mybiz-nas-backend:$rev"|"mybiz-nas-frontend:$rev") ;; *) exit 1;; esac
    docker image rm "$ref" >/dev/null
done < "$package/IMAGE_IDS"
docker image load -i "$package/images.tar.gz" >/dev/null
sh "$package/scripts/verify-portainer-images.sh"
compose config --format json | python3 -c '
import json,sys
x=json.load(sys.stdin)
assert set(x["services"])=={"db","backend","frontend"}
assert x["volumes"]["data"]["external"]
assert x["networks"]["private"]["internal"] and x["networks"]["web"]["internal"]
for key,service in x["services"].items():
 assert service["pull_policy"]=="never" and service["restart"]=="unless-stopped" and not service.get("build")
 assert not service.get("ports") and not service.get("network_mode")
assert x["services"]["frontend"]["networks"]["web"]["ipv4_address"]=="172.30.252.2"
assert x["services"]["backend"]["environment"]["MYBIZ_SECURE_COOKIE"]=="true"
assert x["services"]["backend"]["environment"]["MYBIZ_TEST_ISSUANCE"]=="false"
assert x["services"]["backend"]["environment"]["MYBIZ_RECURRING_DRAFTS"]=="false"
'
docker volume create --label mybiz.purpose=portainer-ci "$MYBIZ_DB_VOLUME" >/dev/null
made_volume=yes
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost -addext subjectAltName=DNS:localhost     -keyout "$scratch/key.pem" -out "$scratch/cert.pem" > /dev/null 2>&1
# Non-root nginx reads the disposable CI key through a read-only mount.
chmod 644 "$scratch/key.pem" "$scratch/cert.pem"
cat > "$scratch/https.conf" <<'NGINX'
worker_processes 1;
error_log /dev/stderr warn;
pid /tmp/mybiz-proxy.pid;
events { worker_connections 128; }
http {
  client_body_temp_path /tmp/mybiz-client;
  proxy_temp_path /tmp/mybiz-proxy;
  fastcgi_temp_path /tmp/mybiz-fastcgi;
  uwsgi_temp_path /tmp/mybiz-uwsgi;
  scgi_temp_path /tmp/mybiz-scgi;
  access_log off;
  server {
    listen 127.0.0.1:18443 ssl;
    ssl_certificate /tmp/mybiz-cert.pem;
    ssl_certificate_key /tmp/mybiz-key.pem;
    location / {
      proxy_pass http://172.30.252.2:8080;
      proxy_set_header Host $http_host;
      proxy_set_header X-Forwarded-Proto https;
    }
  }
}
NGINX
chmod 644 "$scratch/https.conf"
tls=$(docker run --pull=never -d --network host --entrypoint nginx     -v "$scratch/https.conf:/tmp/mybiz-https.conf:ro"     -v "$scratch/cert.pem:/tmp/mybiz-cert.pem:ro" -v "$scratch/key.pem:/tmp/mybiz-key.pem:ro"     "mybiz-nas-frontend:$rev" -c /tmp/mybiz-https.conf -g 'daemon off;')
wait_health() {
    curl --silent --show-error --fail --retry 30 --retry-all-errors --retry-delay 2         --cacert "$SSL_CERT_FILE" https://localhost:18443/health >/dev/null
}
compose up -d --no-build --pull never
wait_health
# The CI TLS proxy is on the Docker host. A container outside both
# internal networks must not be able to reach the frontend directly.
docker run --pull=never --rm --network bridge --entrypoint sh "mybiz-nas-frontend:$rev" \
    -ec 'command -v wget >/dev/null; if wget -T 3 -t 1 -q -O /dev/null http://172.30.252.2:8080/health; then exit 1; fi'
export MYBIZ_REHEARSAL_OWNER="$owner" MYBIZ_REHEARSAL_PASSWORD="$password"
python3 "$script/test-portainer-boot.py" create "$scratch/probe.json"
compose stop
compose down
docker volume inspect "$MYBIZ_DB_VOLUME" >/dev/null
unset MYBIZ_OWNER_USERNAME MYBIZ_OWNER_PASSWORD MYBIZ_ORGANIZATION_NAME
compose up -d --no-build --pull never
wait_health
python3 "$script/test-portainer-boot.py" reopen "$scratch/probe.json"
db_id=$(compose ps -q db)
bundle=$(sh "$package/scripts/backup-database.sh" "$db_id" "$scratch/bundles")
docker exec -i "$db_id" psql -X -qw -U mybiz -d mybiz -v ON_ERROR_STOP=1 -At \
    < "$package/scripts/check-restored-database.sql" > "$scratch/before.txt"
sh "$package/scripts/verify-restore.sh" "$bundle" > "$scratch/after.txt"
grep -E '^[a-z_]+=' "$scratch/after.txt" > "$scratch/summary.txt"
diff -u "$scratch/before.txt" "$scratch/summary.txt"
grep -Eq '^invoice_drafts=[1-9][0-9]*:' "$scratch/summary.txt"
grep -Fx 'owners=1' "$scratch/summary.txt"
printf '%s\n' 'Portainer package passed: exact images, HTTPS, one owner, removal of bootstrap credentials, independent restore and persistent drafts after stack recreation.'
