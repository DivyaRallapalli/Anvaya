#!/bin/sh
# Create isolated external configuration; never overwrite existing credentials.
set -eu
umask 077
if [ "$#" -ne 2 ]; then
  echo 'Usage: release/provision.sh ABSOLUTE_NEW_DIRECTORY LOOPBACK_PORT' >&2
  exit 1
fi
case "$1" in /*) ;; *) echo 'Use an absolute external path' >&2; exit 1;; esac
case "$2" in ''|*[!0-9]*) exit 1;; esac
if [ "$2" -lt 1 ] || [ "$2" -gt 65535 ]; then
  echo 'Choose a valid TCP port' >&2
  exit 1
fi
repo=$(git rev-parse --show-toplevel)
parent=$(cd "$(dirname "$1")" && pwd -P)
case "$parent/" in "$repo/"*) echo 'Configuration must be outside the repository' >&2; exit 1;; esac
mkdir "$1"
keyring="$1/keyring"
{ printf 'release-local='; openssl rand -base64 32; } > "$keyring"
# Container UID 10001 must be able to read the bind mount. Parent remains 0700.
chmod 0444 "$keyring"
revision=$(git rev-parse HEAD)
if [ -n "$(git status --porcelain)" ]; then
  revision="$revision-dirty"
fi
{
  printf 'ANVAYA_BOOTSTRAP_PASSWORD=%s\n' "$(openssl rand -hex 32)"
  printf 'ANVAYA_MIGRATION_PASSWORD=%s\n' "$(openssl rand -hex 32)"
  printf 'ANVAYA_RUNTIME_PASSWORD=%s\n' "$(openssl rand -hex 32)"
  printf 'ANVAYA_DEMO_PASSWORD=Fictional-%s\n' "$(openssl rand -hex 24)"
  printf 'ANVAYA_LINK_KEY_FILE=%s\n' "$keyring"
  printf 'ANVAYA_LINK_ACTIVE_KEY_ID=release-local\n'
  printf 'ANVAYA_APP_PORT=%s\n' "$2"
  printf 'ANVAYA_PUBLIC_ORIGIN=http://127.0.0.1:%s\n' "$2"
  printf 'ANVAYA_IMAGE_TAG=0.1.0-candidate-%s\n' "$revision"
  printf 'ANVAYA_SOURCE_REVISION=%s\n' "$revision"
} > "$1/release.env"
