# VAD evaluation

`tools/vad_eval.py` is an offline harness that runs the app's keyword spotter with
VAD disabled and enabled over the same synthetic audio. It uses the bundled
`assets/model/` files and mirrors the app's listening path:

- `KeywordPhrases.expand` / `Routes.keywords` / `KeywordPhrases.encode` produce
  the keyword file for the default route (`Computer`, `variants=true`, no
  aliases). Phonetically duplicate lines are skipped, leaving six keyword lines.
- `KwsFactory`: INT8 encoder and joiner, FP32 decoder, `tokens.txt`, one CPU
  thread, sensitivity 0 (`keywords_threshold=0.25`, `keywords_score=1.5`,
  `num_trailing_blanks=2`).
- `SpeechGate` and `WakeService.listen`: 512-sample frames (32 ms), 30-frame
  (960 ms) pre-roll, 40-frame (1280 ms) hangover, keyword stream reset after
  hangover, and test-mode stream reset after a match with listening continuing.
- Silero VAD: the bundled `silero_vad.onnx`, 512-sample window, threshold 0.5,
  one CPU thread.

## Audio and scoring

Audio is generated at run time and is not committed. The 72 clips are rendered
once with macOS `say`; each seed then reorders those clips and regenerates the
noise/floor, so seeds vary noise and context, not the speakers or phrases.

- macOS `say` voices `Samantha`, `Daniel`, `Karen` at 150 and 210 words/min.
- Positives (must wake): 30 clips per condition = 12 filler clips
  (`hey uh computer`, `hey um computer`) + 18 plain clips (`hey computer`,
  `okay computer`, `ok computer`).
- Non-wake negatives (must not wake): 42 clips per condition from `commuter`,
  `computer`, `computerized`, `hey commuter`, `hey calculator`,
  `the computer is slow`, `hey can you`. The bare `computer` is a negative
  because the default route enables natural prefixes only.
- Each voice/rate pair has all 12 phrases in a fixed seeded shuffle, with 4 s of
  silence between clips. Every condition contains 72 clips (30 positive, 42
  negative) and 355 s of audio.
- Conditions are quiet plus stationary low-frequency-heavy Gaussian road-like
  noise at 20, 10 and 0 dB SNR, with the noise level referenced to the RMS of the
  concatenated speech clips. Quiet includes a deterministic white-noise floor at
  -80 dBFS RMS so silence is not digital zeros. Noise, floor and clip order use
  fixed seeds `1` through `10` (seed `1-10` is the default).
- A positive counts as detected if any keyword fires from clip start through
  1.3 s after clip end (covering the 1.28 s hangover tail). Noise-only silence
  between clips is scored separately for false detections. The audio is
  converted to 16-bit PCM before processing, like microphone input.

The 4 s gaps are intentional: 960 ms pre-roll plus 1280 ms hangover cover
2.24 s, so shorter gaps hide most of the frames that VAD can skip.

## Results

Run on macOS arm64: 3 voices x 2 rates, 72 clips / 355 s per condition, seeds
1-10. Misses are means over 10 seeds with the seed range in parentheses; since
each condition has 30 positive clips, filler and plain columns are means out of
12 and 18 clips respectively.

| Condition | VAD | Missed positives mean (range) | Filler misses | Plain misses | Negative clips with false detection (sum/10 seeds) | Silence false detections | VAD speech frames | Frames reaching KWS mean (range) | Host CPU s mean | Host CPU on/off mean (range) |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| quiet | off | 7.6 (5-10) | 7.2 | 0.4 | 0 | 0 | - | 100.0% | 4.24 | - |
| quiet | on | 5.6 (3-8) | 5.3 | 0.3 | 0 | 0 | 17.2% | 62.7% (62.6-62.7) | 3.51 | 0.83x (0.78-0.85) |
| road 20 dB | off | 12.7 (10-15) | 10.2 | 2.5 | 2 | 0 | - | 100.0% | 4.00 | - |
| road 20 dB | on | 11.2 (9-13) | 9.7 | 1.5 | 5 | 0 | 18.6% | 64.2% (64.0-64.3) | 3.55 | 0.89x (0.86-0.91) |
| road 10 dB | off | 22.0 (20-24) | 11.8 | 10.2 | 4 | 0 | - | 100.0% | 4.05 | - |
| road 10 dB | on | 21.2 (19-23) | 11.8 | 9.4 | 1 | 0 | 19.0% | 64.4% (64.2-64.5) | 3.61 | 0.89x (0.84-0.93) |
| road 0 dB | off | 28.4 (26-30) | 12.0 | 16.4 | 0 | 0 | - | 100.0% | 4.01 | - |
| road 0 dB | on | 27.8 (26-30) | 12.0 | 15.8 | 0 | 0 | 12.8% | 57.5% (55.4-59.5) | 3.27 | 0.82x (0.74-0.86) |

Host CPU is the harness's process CPU time for the frame loop only (model
loading and `say` synthesis excluded); the ratio is VAD-on divided by VAD-off
per seed.

### What this shows

- **No clear reliability difference at this sample size.** Mean misses were
  slightly lower with VAD on at every level, but seed ranges overlap heavily and
  VAD was worse in 2 of 10 seeds in every condition. Counting seeds where VAD on
  had fewer / equal / more misses: quiet 8 / 0 / 2, 20 dB 7 / 1 / 2, 10 dB
  5 / 3 / 2, 0 dB 6 / 2 / 2. Negative-clip false detections were mixed (20 dB:
  off 2 vs on 5; 10 dB: off 4 vs on 1; quiet and 0 dB: 0 vs 0), and none occurred
  in noise-only silence. This does not justify enabling VAD by default, and it
  does not establish a low real-world false-accept rate on a 42-clip negative
  set.
- **The baseline is dominated by filler phrases.** In quiet with VAD off, 7.2 of
  7.6 mean misses over seeds 1-10 were `hey uh computer` / `hey um computer`
  (7.2 of 12 filler clips vs 0.4 of 18 plain clips); the same concentration
  appears in every condition and both modes, while plain misses grow mainly with
  noise. A separate isolated-clip check with a fresh keyword stream also missed
  only filler phrases, so this is the bundled model and/or how `say` pronounces
  those fillers, not VAD gating or the continuous stream/harness.
- **Quiet floor matters slightly.** Digital-zero silence gave different
  per-seed counts than a low noise floor, though neither changed the filler
  pattern above. Quiet in the table uses a -80 dBFS floor.
- **VAD skips fewer frames than the speech share suggests.** With 4 s gaps, VAD
  kept 36-43% of frames from reaching KWS (57-64% reached it). Silero labelled
  only 12-19% of frames as speech; 960 ms pre-roll plus 1280 ms hangover fed
  most of the rest. Shorter gaps would shrink the savings further.
- **Host CPU is a proxy only.** On this host the saved keyword decoding
  outweighed running Silero on every frame (mean on/off 0.82-0.89x). This is not
  a phone CPU or battery measurement and depends on idle-gap length, device CPU,
  runtime and which model dominates.

## On-device comparison (still open)

This harness does not measure the phone CPU/battery criterion from issue #5.
`WakeService` already records `Diagnostics.performance` checkpoints (about every
5 minutes of audio) and a final record per capture with:

- `durationMs`, `audioFrames`, `keywordFrames`, `frameMs`
- `threadCpuMs`, `processCpuMs`
- `vadRequested`, `vadActive`, `testMode`
- `batteryStartPercent` / `batteryPercent` when available
- `captureId` and `final`

To close the device question, use test mode and the same route, sensitivity,
screen/charging state and listening conditions with VAD off and then VAD on for
a comparable period or scripted audio. Export the Diagnostics JSON and compare
the last checkpoint or `final` record per `captureId` (not a sum of checkpoints):
`keywordFrames / audioFrames`, `threadCpuMs` and `processCpuMs` per `durationMs`,
and the coarse battery percentage change. Battery level is not a calibrated
energy measurement, and the microphone/wake lock stay active in both modes.

## Reproduce

Requirements: macOS with the `say` voices above, Python 3, and the packages
`numpy`, `sherpa-onnx` and `onnxruntime` in a virtual environment outside the
repository. The default run takes several minutes because it evaluates 10 seeds.

```sh
python3 -m venv /tmp/vad-venv
/tmp/vad-venv/bin/pip install numpy sherpa-onnx==2.0.4 onnxruntime
/tmp/vad-venv/bin/python tools/vad_eval.py --seeds 1-10 --json /tmp/vad_eval.json
```

Use `--seeds 20250505` for a single-seed run. The script refuses to run if a
model file or voice is missing. It generates all audio in a temporary directory
and removes it afterwards.

## Limitations

- **Synthetic speech, not people or a phone.** `say` voices, two rates and one
  clip per phrase/voice/rate do not represent real speakers, accents, microphone
  gain, automatic gain control, handset noise or cabin acoustics. Seeds 1-10
  only change ordering and noise/floor on the same 72 rendered clips, so they
  are not independent speaker or phrase samples. The installed voice data/version
  can change output, so exact detections are machine/OS dependent.
- **No phone, battery or thermal measurement.** Host process CPU is a proxy
  with Python and ONNX Runtime overhead. No battery, wake lock, microphone power
  or real-time scheduling cost is measured, and no emulator or phone audio input
  was available. The phone comparison steps above remain open.
- **Simplified noise.** The road-like noise is seeded filtered Gaussian noise,
  not recorded road/cabin noise; SNR is defined against concatenated speech RMS.
  Quiet uses a synthetic -80 dBFS white-noise floor, which is not a real
  microphone floor and changes individual counts compared with digital zeros.
  Only three SNR levels are tested, and the mix is scaled down if it would exceed
  full scale.
- **Configuration coverage.** Only the default single route (`Computer` with
  prefixes), default sensitivity 0, no aliases, no per-route threshold, no
  personalization and no owner/speaker verification are evaluated. 30 positive
  and 42 negative clips per condition are too few for tight confidence
  intervals; differences of a few clips are not statistically robust.
- **Runtime/version differences.** The keyword spotter uses the sherpa-onnx
  Python 2.0.4 package, matching the Android AAR version. The Python binding
  does not expose Silero's raw `Compute` probability, so the harness runs the
  same `silero_vad.onnx` through Python ONNX Runtime 1.32.0 using the exact
  reset/state logic from sherpa-onnx v2.0.4's `RunV4`; the Android AAR bundles
  ONNX Runtime 1.28.2 and the JNI/Kotlin path. Small numerical or scheduling
  differences between macOS arm64/Python and Android arm64/JNI are possible.
- **CPU is host-measured and includes harness code.** Values include Python loop
  and bookkeeping overhead and can vary with host load; no repeated per-seed
  median on device is included.
