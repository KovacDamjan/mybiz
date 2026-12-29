#!/usr/bin/env bash
# Decrypt only into a private disposable directory; delegate to the isolated restore verifier.
set -Eeuo pipefail
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
usage='Usage: bash scripts/verify-encrypted-restore.sh TRUSTED_ENCRYPTED_DIRECTORY CERT_PEM PRIVATE_KEY_PEM [--image PINNED_MYBIZ_DB_IMAGE_OR_LOCAL_ID]'
[[ $# == 3 || ($# == 5 && $4 == --image) ]] || die "$usage"
bundle=$1
cert=$2
key=$3
shift 3
for name in mybiz.dump.cms mybiz.dump.cms.sha256 metadata.txt; do
    [[ -f $bundle/$name && ! -L $bundle/$name ]] || die 'Invalid encrypted backup bundle.'
done
[[ -f $cert && -f $key ]] || die 'Recovery certificate or private key is missing.'
[[ $(wc -c < "$bundle/mybiz.dump.cms.sha256") -eq 65 && $(wc -c < "$bundle/metadata.txt") -le 400 ]] || die 'Invalid encrypted backup metadata.'
expected=$(cat "$bundle/mybiz.dump.cms.sha256")
[[ $expected =~ ^[0-9a-f]{64}$ ]] || die 'Invalid encrypted SHA-256 value.'
[[ $(sha256_file "$bundle/mybiz.dump.cms") == "$expected" ]] || die 'Encrypted backup SHA-256 mismatch; restore refused.'
grep -Fxq 'format=mybiz-postgres-cms-aes256gcm-v1' "$bundle/metadata.txt" || die 'Unsupported encrypted bundle format.'
grep -Fxq 'postgres_major=17' "$bundle/metadata.txt" || die 'PostgreSQL 17 bundle required.'
recipient=$(sed -n 's/^recipient_sha256=//p' "$bundle/metadata.txt")
[[ $recipient =~ ^[0-9a-f]{64}$ ]] || die 'Invalid recipient fingerprint.'
require_local_docker
# TMPDIR must be protected and preferably encrypted. This is the only plaintext copy.
scratch=$(mktemp -d "${TMPDIR:-/tmp}/mybiz-decrypt.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
trap 'exit 1' HUP INT TERM
openssl x509 -in "$cert" -outform DER -out "$scratch/recipient.der"
[[ $(sha256_file "$scratch/recipient.der") == "$recipient" ]] || die 'Recovery certificate fingerprint mismatch.'
rm -- "$scratch/recipient.der"
# Do not use any partial output if authentication, decryption or key access fails.
openssl cms -decrypt -binary -inform DER -in "$bundle/mybiz.dump.cms" \
    -recip "$cert" -inkey "$key" -out "$scratch/mybiz.dump" \
    || die 'Authenticated decryption failed; restore refused.'
[[ -s $scratch/mybiz.dump ]] || die 'Decrypted archive is empty.'
sha256_file "$scratch/mybiz.dump" > "$scratch/mybiz.dump.sha256"
printf 'format=mybiz-postgres-custom-v1\npostgres_major=17\n' > "$scratch/metadata.txt"
sh "$script_dir/verify-restore.sh" "$scratch" "$@"
