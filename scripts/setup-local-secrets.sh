
#!/usr/bin/env bash
set -euo pipefail

force=0
rotate_database=0

for arg in "$@"; do
  case "$arg" in
    --force) force=1 ;;
    --rotate-database-credentials) rotate_database=1 ;;
    *)
      echo "Usage: $0 [--force] [--rotate-database-credentials]" >&2
      exit 2
      ;;
  esac
done

if [[ "$rotate_database" -eq 1 ]]; then
  echo "Database credential rotation is disabled. Coordinate rotation with PostgreSQL roles." >&2
  exit 2
fi
repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
secret_dir="${repo_root}/secrets"

redis_password_file="${secret_dir}/redis_password.txt"
redis_acl_file="${secret_dir}/users.acl"

runtime_password_file="${secret_dir}/db_runtime_password.txt"
migrator_password_file="${secret_dir}/db_migrator_password.txt"

command -v openssl >/dev/null 2>&1 || {
  echo "OpenSSL is required." >&2
  exit 1
}

umask 077
mkdir -p "$secret_dir"
chmod 700 "$secret_dir"
# Required Compose secret file; external AI providers remain disabled.
if [[ ! -e "${secret_dir}/gemini_api_key.txt" ]]; then
  printf '%s' 'disabled' > "${secret_dir}/gemini_api_key.txt"
  chmod 600 "${secret_dir}/gemini_api_key.txt"
fi

generate_secret() {
  local destination="$1"
  local temporary="${destination}.tmp"

  openssl rand -base64 32 |
    tr '+/' '-_' |
    tr -d '=\n' > "$temporary"

  chmod 600 "$temporary"
  mv -f "$temporary" "$destination"
}

# Redis credentials: preserve unless explicitly forced.
redis_exists=0
if [[ -e "$redis_password_file" || -e "$redis_acl_file" ]]; then
  redis_exists=1
fi

if [[ "$force" -eq 1 || "$redis_exists" -eq 0 ]]; then
  generate_secret "$redis_password_file"

  redis_password="$(<"$redis_password_file")"

  {
    printf '%s\n' 'user default off'
    printf 'user ragapp on >%s ~auth:* +ping +incr +expire +exists +set +ttl +del +eval +evalsha\n' "$redis_password"
  } > "$redis_acl_file"

  chmod 600 "$redis_acl_file"
  echo "Redis credentials created or rotated."
else
  echo "Existing Redis credentials preserved."
fi

# PostgreSQL credentials: independent from Redis.
for secret_file in "$runtime_password_file" "$migrator_password_file"; do
  if [[ -e "$secret_file" && "$rotate_database" -eq 0 ]]; then
    echo "Existing PostgreSQL secret preserved: $(basename "$secret_file")"
    continue
  fi

  generate_secret "$secret_file"
  echo "PostgreSQL secret generated: $(basename "$secret_file")"
done

echo "Local secret provisioning completed. Secret values were not displayed."
