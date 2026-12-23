#!/usr/bin/env bash
# Puts the Android runtimes the host tests use in ~/.m2 before the tests start. Robolectric fetches them itself, with
# one attempt per class: when Maven Central refused one (2026-12-23), 182 test classes failed without running.
# Every file is checked against tools/robolectric-runtimes.sha512, whichever server gave it. A new Robolectric version
# or a new sdk in a test's @Config needs its lines there; without them Robolectric still fetches it by itself.
set -euo pipefail
list="$(cd "$(dirname "$0")" && pwd)/robolectric-runtimes.sha512"
root="${1:-$HOME/.m2/repository}"
mkdir -p "$root" && cd "$root"
while read -r sum file; do
  good() { [ -f "$file" ] && echo "$sum  $file" | sha512sum -c --status; }
  for try in 1 2 3 4 5; do
    good && break
    mkdir -p "$(dirname "$file")"
    for server in https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2; do
      curl -fsSL --connect-timeout 20 --max-time 600 -o "$file.part" "$server/$file" && mv "$file.part" "$file" && good && break 2
    done
    sleep $((try * 10))
  done
  good || { rm -f "$file" "$file.part"; echo "::error::Could not fetch $file"; exit 1; }
  echo "$sum" > "$file.sha512"
done < "$list"
echo "$(wc -l < "$list") files ready"
