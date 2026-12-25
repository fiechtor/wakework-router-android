#!/usr/bin/env bash
# Pure-Java tests. Needs a JDK.
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
tests=(
  AgentLabTest
  ContextRulesTest
  FallbackGateTest
  KeywordPhrasesTest
  MicrophoneRetryPolicyTest
  PersonalizationTest
  RearmFlowTest
  RearmPolicyTest
  ScoreTextTest
  SpeakerProfileTest
  SpeechGateTest
  TemplateGateTest
  TestObservationsTest
)
for name in "${tests[@]}"; do
  javac -nowarn -d "$out/$name" -sourcepath src "tests/$name.java"
  java -cp "$out/$name" "dev.beau.wakerouter.$name"
done
