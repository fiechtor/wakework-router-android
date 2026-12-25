#!/usr/bin/env bash
# Pure-Java tests. Needs a JDK.
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
for test in tests/*Test.java; do
  name=$(basename "$test" .java)
  javac -nowarn -d "$out/$name" -sourcepath src "$test"
  java -cp "$out/$name" "dev.beau.wakerouter.$name"
done
