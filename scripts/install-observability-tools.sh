#!/usr/bin/env bash
# One-time, no root: downloads Jaeger (traces, for microservices mode) and k6 (load tests) into
# ~/.local/opt/tabletap and links them into ~/.local/bin. Both are single binaries from their official GitHub
# releases; each download is checked against the release's SHA-256 checksum before it is unpacked.
#
#   bash scripts/install-observability-tools.sh
#
# Safe to run again: a version already installed is kept. Set JAEGER_VERSION or K6_VERSION to change them.
set -euo pipefail

JAEGER_VERSION="${JAEGER_VERSION:-2.23.0}"
K6_VERSION="${K6_VERSION:-2.4.0}"
OPT="$HOME/.local/opt/tabletap"
BIN="$HOME/.local/bin"
mkdir -p "$OPT" "$BIN"
command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }
command -v sha256sum >/dev/null || { echo "sha256sum is required" >&2; exit 1; }

# fetch <url> <file>
fetch() { curl -fsSL --retry 3 --connect-timeout 20 --max-time 600 -o "$2" "$1"; }

# install_tarball <name> <version dir> <tarball url> <checksums url> <tarball name> <binary path inside> <checked>
# <checked> is what the release's checksum file lists: "tarball" (k6) or "binary" (Jaeger lists the unpacked files).
install_tarball() {
  local name="$1" dir="$OPT/$2" url="$3" sums_url="$4" tarball="$5" inside="$6" checked="$7"
  if [[ -x "$dir/$inside" ]]; then
    echo "$name: $dir already installed"
  else
    local tmp; tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' RETURN
    fetch "$url" "$tmp/$tarball"
    fetch "$sums_url" "$tmp/sums.txt"
    mkdir -p "$tmp/unpacked"
    if [[ $checked == tarball ]]; then
      (cd "$tmp" && grep -E " [*]?${tarball}\$" sums.txt | sha256sum -c --quiet -) \
        || { echo "$name: checksum mismatch" >&2; exit 1; }
      tar -xzf "$tmp/$tarball" -C "$tmp/unpacked"
    else
      tar -xzf "$tmp/$tarball" -C "$tmp/unpacked"
      (cd "$tmp/unpacked" && grep -E " [*]?${inside}\$" ../sums.txt | sha256sum -c --quiet -) \
        || { echo "$name: checksum mismatch" >&2; exit 1; }
    fi
    mkdir -p "$dir"
    cp -a "$tmp/unpacked/." "$dir/"
    echo "$name: installed in $dir"
  fi
  ln -sfn "$dir/$inside" "$BIN/$name"
}

install_tarball jaeger "jaeger-$JAEGER_VERSION" \
  "https://github.com/jaegertracing/jaeger/releases/download/v$JAEGER_VERSION/jaeger-$JAEGER_VERSION-linux-amd64.tar.gz" \
  "https://github.com/jaegertracing/jaeger/releases/download/v$JAEGER_VERSION/jaeger-$JAEGER_VERSION-linux-amd64.sha256sum.txt" \
  "jaeger-$JAEGER_VERSION-linux-amd64.tar.gz" "jaeger-$JAEGER_VERSION-linux-amd64/jaeger" binary

install_tarball k6 "k6-$K6_VERSION" \
  "https://github.com/grafana/k6/releases/download/v$K6_VERSION/k6-v$K6_VERSION-linux-amd64.tar.gz" \
  "https://github.com/grafana/k6/releases/download/v$K6_VERSION/k6-v$K6_VERSION-checksums.txt" \
  "k6-v$K6_VERSION-linux-amd64.tar.gz" "k6-v$K6_VERSION-linux-amd64/k6" tarball

echo "Installed: $("$BIN/jaeger" version 2>/dev/null | head -1 || echo jaeger), $("$BIN/k6" version | head -1)"
case ":$PATH:" in *":$BIN:"*) ;; *) echo "Add $BIN to PATH: export PATH=\"$BIN:\$PATH\"" ;; esac
