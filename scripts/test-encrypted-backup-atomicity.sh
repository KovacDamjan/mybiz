#!/usr/bin/env bash
# No Docker required. Real OpenSSL encryption against a stub pg_dump.
set -Eeuo pipefail
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
trap 'exit 1' HUP INT TERM
mkdir "$scratch/bin" "$scratch/bundles"
cat > "$scratch/bin/docker" <<'MOCK'
#!/bin/sh
set -eu
case "$1" in
    context)
        if [ "$2" = show ]; then echo default; else echo unix:///var/run/docker.sock; fi ;;
    inspect)
        case "$*" in *Config.Labels*) echo db;; *) echo 0000000000000000000000000000000000000000000000000000000000000001;; esac ;;
    exec)
        case "$*" in
            *pg_dump*)
                case "$MOCK_DUMP" in
                    partial) printf PGDMPpartial; exit 1;;
                    empty) exit 0;;
                    valid) printf PGDMPsynthetic;;
                    *) exit 1;;
                esac ;;
            *psql*) echo t ;;
            *) exit 1;;
        esac ;;
    *) exit 1;;
esac
MOCK
chmod +x "$scratch/bin/docker"
export PATH="$scratch/bin:$PATH"
unset DOCKER_CONTEXT DOCKER_HOST
openssl req -x509 -newkey rsa:3072 -nodes -subj '/CN=MyBiz atomicity fixture' -days 1 \
    -keyout "$scratch/key.pem" -out "$scratch/cert.pem" >/dev/null 2>&1
openssl x509 -in "$scratch/cert.pem" -outform DER -out "$scratch/cert.der"
pin=$(sha256_file "$scratch/cert.der")
for MOCK_DUMP in partial empty; do
    export MOCK_DUMP
    if bash "$script_dir/backup-encrypted.sh" db "$scratch/bundles" "$scratch/cert.pem" "$pin" > "$scratch/failure.out" 2>&1; then
        die 'Invalid pg_dump unexpectedly published.'
    fi
    grep -Fq 'no backup was published' "$scratch/failure.out"
    [[ -z $(find "$scratch/bundles" -mindepth 1 -maxdepth 1 -print -quit) ]]
done
export MOCK_DUMP=valid
bundle=$(bash "$script_dir/backup-encrypted.sh" db "$scratch/bundles" "$scratch/cert.pem" "$pin")
[[ $(find "$bundle" -maxdepth 1 -type f | wc -l) -eq 3 ]]
[[ ! -e $bundle/mybiz.dump && ! -e $bundle/recipient.pem ]]
openssl cms -decrypt -binary -inform DER -in "$bundle/mybiz.dump.cms" \
    -recip "$scratch/cert.pem" -inkey "$scratch/key.pem" -out "$scratch/decrypted"
printf PGDMPsynthetic > "$scratch/expected"
cmp "$scratch/expected" "$scratch/decrypted"
printf '%s\n' 'Encrypted backup atomicity passed: failed/empty dump not published; exact bytes round-trip.'
