# Hardware wake-word detection (issue #12)

## Verdict

**Not decided yet.** Qualcomm's low-power wake-word path is worth testing on the
target phone, but nothing here has run on it. No app code changes until the
read-only check below passes.

Target: Nothing Phone (3a) Pro, Snapdragon 7s Gen 3
([GSMArena](https://www.gsmarena.com/nothing_phone_(3a)_pro-13649.php)).

Everything below about other projects comes from their documentation, read on
2026-12-25. None of it was run or verified here, and their code was not audited.

## Routes

| | [LibreWakeWord](https://github.com/w1b/LibreWakeWord) | [dspwake](https://github.com/ebrevdo/dspwake) | [android-dsp-wakeword](https://github.com/JPInert/android-dsp-wakeword) |
| --- | --- | --- | --- |
| Hardware tried | Pixel 8a | OnePlus, Snapdragon 8 Elite, Android 17 | RedMagic NX809J, Snapdragon, Android 16 |
| Access | Shizuku | Shizuku | root |
| Custom words | microWakeWord conversion, Pixel only | trained from 5 recordings | trained from recordings (10 worked best) |
| Licence | AGPL-3.0 or later | no licence file | MIT |
| Maturity | proof of concept; says not to integrate yet | created 2026-12-16, one device | author uses a version daily; the published copy is not yet deployed |

The Qualcomm route (dspwake's approach, which builds on android-dsp-wakeword) is
the research target. LibreWakeWord's model format and operator findings were
measured on a Pixel and should not be assumed to hold on a Snapdragon.

### How the Qualcomm route works

1. A Shizuku service running as `shell` supplies the privileged permissions.
2. Qualcomm's own libraries build a user-defined keyword (UDK) model from a few
   recordings. This needs a language model file, `default.lm`.
3. The app becomes the system assistant and voice interaction service, then loads
   the model through Android's sound trigger service.
4. The chip stops after each detection and must be started again.

## Research questions

| Question | State |
| --- | --- |
| Can Nothing OS load custom DSP models? | Unknown. Neither Qualcomm project has tried this phone or chip. |
| Which formats does the chip accept? | Qualcomm's sound trigger has GMM and PDK engines. On android-dsp-wakeword's phone, GMM and UDK models ran, with one unexplained UDK crash overnight. PDK models crashed the audio DSP in its low-power mode, and never fired in another profile. |
| Several models at once? | Unknown. dspwake lets words be enabled one by one; the phone's limit should show in the check's module properties. |
| Custom words generated locally? | Reported yes, with Qualcomm's libraries and `default.lm`. |
| Microphone handoff? | dspwake reports detection pauses while another app records. Handoff to Wake Router's targets is untested. |
| Coexistence with Google Assistant? | No. The app takes the assistant role while listening. The owner accepts this for an experiment. |
| AGPL-3.0? | Keep LibreWakeWord a separate app and copy none of its code. The repository has one licence file, at its root, so do not link its client library without settling that. |
| Consumer API instead of its code? | LibreWakeWord can launch an app's voice command activity with no library. |

## Constraints on any integration

- **Proprietary files.** The Qualcomm libraries, voice APKs and `default.lm` are
  not ours to distribute. They never go in this repository or a release. Use what
  the phone already has; ask the owner before downloading anything. A shipped
  feature has to work with files each user supplies, or not ship.
- **No copied code from dspwake.** With no licence, all rights are reserved.
- **Voice check.** dspwake loads only the first-stage model, so a detection says
  nothing about who spoke. Owner-only routes must not launch from a hardware
  detection unless Wake Router can verify the speaker; otherwise they stay on
  software detection.
- **Fallback.** Sherpa-ONNX stays the default. Shizuku stops at every reboot, and
  permission can be revoked.
- **Stability.** dspwake warns that a detached sound trigger session, or updating
  the app while it listens, can restart Android.
- **Opt-in.** Shizuku use is off unless the user turns it on. Audio stays on the
  phone.

## Step 1: read-only check

Connect the phone with USB debugging and run:

```sh
tools/dsp-check.sh            # or: tools/dsp-check.sh <serial>
```

It loads nothing and changes nothing. The output names installed apps, so do not
paste it into a public issue.

| Result | Meaning |
| --- | --- |
| `liblistenjni.qti.so` found, and an audio config file matches | Go on to step 2. |
| Library `missing`, or every audio config file `no match` | Likely no-go; confirm before closing the route. |
| `cannot tell` | Not evidence either way; step 2 needs another way to check it, such as a probe running under Shizuku. |
| UDK engine file missing | Likely no custom words; confirm before going on. |
| `default.lm` missing | Expected on many phones. Training needs it, so decide where it comes from first. |

## Step 2: load test (only with the owner present)

Not written yet, and only planned if step 1 passes.

- Risk: a wrong model can crash the audio DSP, taking out audio and the
  microphone until a reboot. The owner accepts this for a supervised test.
- Only GMM or UDK models, never PDK.
- Change one thing per trial. Check no other app holds the microphone.
- Start with a model known to fire, so silence means something.
- Record the current assistant first and restore it afterwards.

## Acceptance criteria

| Criterion | State |
| --- | --- |
| Document hardware and firmware compatibility | Partly: other projects' devices only. |
| Demonstrate hardware detection on an unrooted device | Not done. |
| Route a detection to an existing action | Not done. |
| Evaluate multiple custom wake words | Not done. |
| Verify screen-off detection and microphone handoff | Not done. |
| Compare CPU and battery use | Not done. |
| Preserve software detection as a fallback | Holds today; nothing changed. |
