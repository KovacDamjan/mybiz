#!/usr/bin/env bash
# Public-key-only encrypted backup; no plaintext archive is persisted on the NAS.
set -Eeuo pipefail
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
[[ $# == 4 ]] || die 'Usage: bash scripts/backup-encrypted.sh DB_CONTAINER BACKUP_DIRECTORY RECIPIENT_CERT_PEM CERT_SHA256'
command -v openssl >/dev/null || die 'OpenSSL with CMS AES-GCM support is required.'
[[ $4 =~ ^[0-9a-f]{64}$ ]] || die 'Expected the independently verified certificate SHA-256 (lowercase hex).'
[[ -f $3 ]] || die 'Recipient certificate is missing.'
require_local_docker
configure_backup_source "$1"
root=$2
mkdir -p -- "$root"
root=$(cd -- "$root" && pwd -P)
release=${MYBIZ_BACKUP_RELEASE:-unknown}
[[ $release =~ ^[A-Za-z0-9._-]{1,80}$ ]] || die 'Invalid MYBIZ_BACKUP_RELEASE.'
temp=$(mktemp -d "$root/.mybiz-encrypted.XXXXXXXX")
trap 'rm -rf -- "$temp"' EXIT
trap 'exit 1' HUP INT TERM
# Normalize and pin only the public certificate, even if the input contains extra PEM blocks.
openssl x509 -in "$3" -out "$temp/recipient.pem"
openssl x509 -in "$temp/recipient.pem" -checkend 0 -noout >/dev/null || die 'Recipient certificate expired.'
openssl x509 -in "$temp/recipient.pem" -outform DER -out "$temp/recipient.der"
[[ $(sha256_file "$temp/recipient.der") == "$4" ]] || die 'Recipient certificate fingerprint mismatch.'
rm -- "$temp/recipient.der"
stamp=$(date -u '+%Y%m%dT%H%M%SZ')
final="$root/mybiz-encrypted-$stamp-${temp##*.}"
[[ ! -e $final && ! -L $final ]] || die 'Backup destination already exists.'
# pg_dump already compresses the custom archive. Pipefail prevents publication if either
# pg_dump or encryption fails. CMS AuthEnvelopedData uses AES-256-GCM and RSA-OAEP/SHA-256.
require_custom_archive() {
    local header
    IFS= read -r -N 5 header && [[ $header == PGDMP ]] || return 1
    printf '%s' "$header"
    cat
}
if ! dump_to_stdout | require_custom_archive | openssl cms -encrypt -binary -aes-256-gcm -outform DER -stream \
    -out "$temp/mybiz.dump.cms" -recip "$temp/recipient.pem" \
    -keyopt rsa_padding_mode:oaep -keyopt rsa_oaep_md:sha256 -keyopt rsa_mgf1_md:sha256; then
    die 'Dump or encryption failed; no backup was published.'
fi
[[ -s $temp/mybiz.dump.cms ]] || die 'Encrypted archive is empty.'
rm -- "$temp/recipient.pem"
digest=$(sha256_file "$temp/mybiz.dump.cms") || die 'SHA-256 tool required.'
printf '%s\n' "$digest" > "$temp/mybiz.dump.cms.sha256"
printf 'format=mybiz-postgres-cms-aes256gcm-v1\npostgres_major=17\ncreated_utc=%s\nrelease=%s\nrecipient_sha256=%s\n' \
    "$stamp" "$release" "$4" > "$temp/metadata.txt"
mv -- "$temp" "$final"
trap - EXIT HUP INT TERM
printf '%s\n' "$final"
