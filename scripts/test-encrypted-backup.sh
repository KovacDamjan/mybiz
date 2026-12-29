#!/usr/bin/env bash
# Run only against the final disposable CI stack containing synthetic live issued PDFs.
set -Eeuo pipefail
umask 077
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
. "$script_dir/backup-common.sh"
[[ $# == 1 && $1 =~ ^[0-9a-f]{12,64}$ ]] || die 'Provide the disposable Compose database container ID.'
source=$1
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
trap 'exit 1' HUP INT TERM
mkdir "$scratch/bundles" "$scratch/wrong"
# Ephemeral CI-only unencrypted key. Real recovery keys must be generated and encrypted off the NAS.
openssl req -x509 -newkey rsa:3072 -nodes -subj '/CN=MyBiz synthetic backup' -days 1 \
    -keyout "$scratch/key.pem" -out "$scratch/cert.pem" >/dev/null 2>&1
openssl req -x509 -newkey rsa:3072 -nodes -subj '/CN=Wrong synthetic key' -days 1 \
    -keyout "$scratch/wrong/key.pem" -out "$scratch/wrong/cert.pem" >/dev/null 2>&1
openssl x509 -in "$scratch/cert.pem" -outform DER -out "$scratch/cert.der"
pin=$(sha256_file "$scratch/cert.der")
# Source and restore must report populated original PDF fingerprints.
docker exec -i "$source" psql -X -qw -U mybiz -d mybiz -v ON_ERROR_STOP=1 -At \
    < "$script_dir/check-restored-database.sql" > "$scratch/source.txt"
grep -Eq '^official_invoice_originals=[1-9][0-9]*:[0-9a-f]{64}$' "$scratch/source.txt"
db_image=$(docker inspect --format '{{.Image}}' "$source")
bundle=$(bash "$script_dir/backup-encrypted.sh" "$source" "$scratch/bundles" "$scratch/cert.pem" "$pin")
[[ $(find "$bundle" -maxdepth 1 -type f | wc -l) -eq 3 ]]
[[ -s $bundle/mybiz.dump.cms && ! -e $bundle/mybiz.dump && ! -e $bundle/recipient.pem ]]
bash "$script_dir/verify-encrypted-restore.sh" "$bundle" "$scratch/cert.pem" "$scratch/key.pem" --image "$db_image" > "$scratch/restored.txt"
grep -E '^[a-z_]+=' "$scratch/restored.txt" > "$scratch/summary.txt"
diff -u "$scratch/source.txt" "$scratch/summary.txt"
# Missing/wrong recovery key cannot produce a restore.
if bash "$script_dir/verify-encrypted-restore.sh" "$bundle" "$scratch/cert.pem" "$scratch/wrong/key.pem" --image "$db_image" > "$scratch/wrong.out" 2>&1; then
    die 'Wrong recovery key unexpectedly accepted.'
fi
grep -Fq 'Authenticated decryption failed; restore refused.' "$scratch/wrong.out"
# Check authentication even after a deliberate modification plus recomputed outer checksum.
cp -R -- "$bundle" "$scratch/damaged"
python3 - "$scratch/damaged/mybiz.dump.cms" <<'PY'
import sys
with open(sys.argv[1], 'r+b') as f:
    f.seek(0, 2)
    f.seek(f.tell() // 2)
    b = f.read(1)
    f.seek(-1, 1)
    f.write(bytes([b[0] ^ 1]))
PY
sha256_file "$scratch/damaged/mybiz.dump.cms" > "$scratch/damaged/mybiz.dump.cms.sha256"
if bash "$script_dir/verify-encrypted-restore.sh" "$scratch/damaged" "$scratch/cert.pem" "$scratch/key.pem" --image "$db_image" > "$scratch/damaged.out" 2>&1; then
    die 'Modified ciphertext unexpectedly accepted.'
fi
grep -Fq 'Authenticated decryption failed; restore refused.' "$scratch/damaged.out"
# A replaced recipient certificate cannot silently redirect future backups.
if bash "$script_dir/backup-encrypted.sh" "$source" "$scratch/bundles" "$scratch/wrong/cert.pem" "$pin" > "$scratch/pin.out" 2>&1; then
    die 'Wrong certificate pin unexpectedly accepted.'
fi
grep -Fq 'Recipient certificate fingerprint mismatch.' "$scratch/pin.out"
[[ $(find "$scratch/bundles" -mindepth 1 -maxdepth 1 | wc -l) -eq 1 ]]
printf '%s\n' 'Encrypted backup/restore passed: committed originals match, wrong key and modified ciphertext refused, recipient pinned.'
