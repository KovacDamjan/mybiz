#!/bin/sh
# Use current development images on a disposable runner. Never publish or contact a NAS.
set -eu
[ "${GITHUB_ACTIONS:-}" = true ] || { echo 'Run only on the disposable GitHub runner.' >&2; exit 1; }
[ "$#" -eq 3 ] || [ "$#" -eq 4 ] || exit 1
baseline=${4:-}
test_issuance=${MYBIZ_LOOPBACK_TEST_ISSUANCE:-false}
case "$test_issuance" in true|false) ;; *) exit 1;; esac
[ "$test_issuance" = false ] || [ -z "$baseline" ] || exit 1
export MYBIZ_PACKAGE_EXPECT_TEST_ISSUANCE="$test_issuance"
script=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
root=$(dirname -- "$script")
. "$script/backup-common.sh"
require_local_docker
suffix=${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}
case "$suffix" in *[!0-9-]*) exit 1;; esac
proj=mybiz-loopback-ci-$suffix
[ -z "$baseline" ] || proj=$proj-upgrade
scratch=$(mktemp -d)
tls=''
made_volume=''
compose_started=''
export MYBIZ_DB_VOLUME="$proj-data"
export MYBIZ_LOOPBACK_IP=172.26.0.2 MYBIZ_LOOPBACK_SUBNET=172.26.0.0/16 MYBIZ_LOOPBACK_DYNAMIC_RANGE=172.26.0.8/29
export DB_PASSWORD="$(openssl rand -hex 24)" MYBIZ_TOTP_KEY="$(openssl rand -base64 32)"
owner=loopback-ci-owner
password="$(openssl rand -hex 24)"
export MYBIZ_OWNER_USERNAME="$owner" MYBIZ_OWNER_PASSWORD="$password" MYBIZ_ORGANIZATION_NAME="Synthetic MyBiz Loopback"
export MYBIZ_REHEARSAL_OWNER="$owner" MYBIZ_REHEARSAL_PASSWORD="$password"
export SSL_CERT_FILE="$scratch/cert.pem"
printf '%s\n' "::add-mask::$DB_PASSWORD" "::add-mask::$MYBIZ_TOTP_KEY" "::add-mask::$password"
compose() {
 docker compose -p "$proj" -f "$root/deploy/portainer.loopback.compose.yml" -f "$scratch/images.yml" "$@"
}
db_ref="$proj-db:local"
backend_ref="$proj-backend:local"
frontend_ref="$proj-frontend:local"
cleanup() {
 [ -z "$tls" ] || docker rm -f "$tls" >/dev/null 2>&1 || true
 [ -z "$compose_started" ] || compose down >/dev/null 2>&1 || true
 [ -z "$made_volume" ] || docker volume rm "$MYBIZ_DB_VOLUME" >/dev/null 2>&1 || true
 docker image rm "$db_ref" "$backend_ref" "$frontend_ref" >/dev/null 2>&1 || true
 rm -rf -- "$scratch"
}
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$proj")" ] || die 'Loopback rehearsal project already exists.'
if docker volume inspect "$MYBIZ_DB_VOLUME" >/dev/null 2>&1; then die 'Loopback rehearsal volume already exists.'; fi
for ref in "$db_ref" "$backend_ref" "$frontend_ref"; do
 if docker image inspect "$ref" >/dev/null 2>&1; then die 'Loopback rehearsal image alias already exists.'; fi
done
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
for image do
 printf '%s\n' "$image" | grep -Eq '^sha256:[0-9a-f]{64}$' || die 'Use exact locally built image IDs.'
 docker image inspect "$image" >/dev/null
done
docker image tag "$1" "$db_ref"
[ -z "$baseline" ] || [ "$baseline" != "$2" ] || die 'Upgrade rehearsal requires two different backend images.'
docker image tag "${baseline:-$2}" "$backend_ref"
docker image tag "$3" "$frontend_ref"
# Test the current frontend bytes with the same upstream substitution as the pilot.
sed 's@http://backend:8080@http://127.0.0.1:8081@g' "$root/frontend/nginx.conf" > "$scratch/loopback.conf"
[ "$(grep -c 'proxy_pass http://127.0.0.1:8081' "$scratch/loopback.conf")" = 3 ]
chmod 644 "$scratch/loopback.conf"
cat > "$scratch/images.yml" <<YAML
services:
  db:
    image: $db_ref
    pull_policy: never
  backend:
    image: $backend_ref
    pull_policy: never
    environment:
      MYBIZ_TEST_ISSUANCE: "$test_issuance"
  frontend:
    image: $frontend_ref
    pull_policy: never
    volumes:
      - "$scratch/loopback.conf:/etc/nginx/conf.d/default.conf:ro"
YAML
compose config --format json | python3 -c '
import json,sys
x=json.load(sys.stdin)
assert set(x["services"])=={"db","backend","frontend"}
assert x["networks"]["loopbackweb"]["internal"]
assert x["volumes"]["data"]["external"]
for v in x["services"].values():
    assert not v.get("ports") and not v.get("privileged") and not v.get("build") and v["pull_policy"]=="never"
assert x["services"]["backend"]["network_mode"]=="service:db"
assert x["services"]["frontend"]["network_mode"]=="service:db"
assert x["services"]["db"]["networks"]["loopbackweb"]["ipv4_address"]=="172.26.0.2"
'
docker volume create --label mybiz.purpose=loopback-ci "$MYBIZ_DB_VOLUME" >/dev/null
made_volume=yes
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost -addext subjectAltName=DNS:localhost \
 -keyout "$scratch/key.pem" -out "$SSL_CERT_FILE" >/dev/null 2>&1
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
      proxy_pass http://172.26.0.2:8080;
      proxy_set_header Host $http_host;
      proxy_set_header X-Forwarded-Proto https;
    }
  }
}
NGINX
chmod 644 "$scratch/https.conf" "$scratch/key.pem" "$SSL_CERT_FILE"
tls=$(docker run --pull=never -d --network host --entrypoint nginx \
 -v "$scratch/https.conf:/tmp/mybiz-https.conf:ro" -v "$SSL_CERT_FILE:/tmp/mybiz-cert.pem:ro" \
 -v "$scratch/key.pem:/tmp/mybiz-key.pem:ro" "$frontend_ref" -c /tmp/mybiz-https.conf -g 'daemon off;')
check() {
 if ! curl --noproxy '*' -fsS --retry 30 --retry-all-errors --retry-delay 2 --cacert "$SSL_CERT_FILE" https://localhost:18443/health | grep -q '"status":"UP"'; then
    compose ps -a >&2
    compose logs --tail=35 db backend frontend >&2
    docker logs --tail=35 "$tls" >&2
    die 'Current-image loopback HTTPS health check did not pass.'
 fi
 dbid=$(compose ps -q db)
 for svc in backend frontend; do
    mode=$(docker inspect -f '{{.HostConfig.NetworkMode}}' "$(compose ps -q "$svc")")
    case "$mode" in container:*) ;; *) exit 1;; esac
    [ "$(docker inspect -f '{{.Id}}' "${mode#container:}")" = "$dbid" ]
 done
 [ "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$dbid")" = 0 ]
 [ "$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Name}}{{end}}{{end}}' "$dbid")" = "$MYBIZ_DB_VOLUME" ]
 python3 - <<'PY'
import socket
for port in (5432,8081):
    try:
        connection=socket.create_connection(("172.26.0.2",port),timeout=2)
    except OSError:
        continue
    connection.close()
    raise AssertionError(f"Internal service listening on bridge interface: {port}")
PY
 docker run --pull=never --rm --network bridge --entrypoint sh "$frontend_ref" \
   -ec 'command -v wget >/dev/null; if wget -T 3 -q -O /dev/null http://172.26.0.2:8080/health; then exit 1; fi'
}
compose_started=yes
compose up -d --no-build --pull never
check
if [ -z "$baseline" ]; then
 python3 "$script/test-portainer-boot.py" create "$scratch/probe.json"
else
 compose exec -T db psql -X -qw -At -U mybiz -d mybiz -v ON_ERROR_STOP=1 \
  -c "select max(version::int)=27 and to_regclass('public.annual_invoice_targets') is null from flyway_schema_history where success" | grep -Fx t
 [ "$(docker inspect -f '{{.Image}}' "$(compose ps -q backend)")" = "$baseline" ]
 python3 "$script/test-portainer-boot.py" upgrade-create "$scratch/probe.json"
 # No bootstrapping on the candidate: switch the actual image while retaining
 # the same named database volume and test network.
 compose stop frontend backend
 docker image tag "$2" "$backend_ref"
fi
old_db=$(compose ps -q db)
unset MYBIZ_OWNER_USERNAME MYBIZ_OWNER_PASSWORD MYBIZ_ORGANIZATION_NAME
compose up -d --no-build --pull never --force-recreate db backend frontend
test "$(compose ps -q db)" != "$old_db"
check
if [ -z "$baseline" ]; then
 python3 "$script/test-portainer-boot.py" reopen "$scratch/probe.json"
 if [ "$test_issuance" = true ]; then
  compose exec -T db psql -X -qw -At -U mybiz -d mybiz -v ON_ERROR_STOP=1 \
   -c 'select (select count(*)=1 from test_invoice_issuances) and not exists(select 1 from official_invoices)' | grep -Fx t
 fi
else
 [ "$(docker inspect -f '{{.Image}}' "$(compose ps -q backend)")" = "$2" ]
 compose exec -T db psql -X -qw -At -U mybiz -d mybiz -v ON_ERROR_STOP=1 \
  -c "select exists(select 1 from flyway_schema_history where version='28' and success)" | grep -Fx t
 python3 "$script/test-portainer-boot.py" upgrade-reopen "$scratch/probe.json"
 printf '%s\n' 'V27 to V28+ backend upgrade preserved the protected records on the same local volume.'
fi
printf '%s\n' 'Current build passed the private loopback topology, HTTPS, isolation, and persistent synthetic records after recreation.'
