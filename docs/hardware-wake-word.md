# Hardware wake-word detection (issue #12)

## Verdict

**Dropped (2026-12-26).** Hardware detection is not being pursued. Wake Router
stays with software detection.

Target: Nothing Phone (3a) Pro, Snapdragon 7s Gen 3
([GSMArena](https://www.gsmarena.com/nothing_phone_(3a)_pro-13649.php)).

### Why

- **The battery win is doubtful on this phone.** Its audio config marks the GMM
  engine `lpi_supported="false"`. In Qualcomm's audio layer the flag defaults to
  true, and false makes it count GMM listening as non-low-power activity
  ([source mirror](https://github.com/LineageOS/android_vendor_qcom_opensource_arpal-lx);
  the phone's own build was not checked). GMM is what the custom-word route uses.
- **The other engine is not usable.** PDK has no such flag, but it crashed
  android-dsp-wakeword's audio DSP in low-power mode, on a different phone, and
  no way to build custom PDK words was found.
- **Nobody has measured the gain** on a phone like this. Some of it may remain if
  the main processor can sleep; how much is unknown.
  [Older research](https://arxiv.org/abs/1409.3206) found 3 to 7 times longer
  battery life for audio sensing on a DSP, on a different chip and task.
- **No open-source route was found** for this phone. LibreWakeWord is open but
  was only developed on Pixel. The detector
  on this chip is Qualcomm's, and building models needs Qualcomm files that
  cannot be distributed.
- **The cost is high**: Shizuku, hidden Android APIs, taking over the assistant
  role, no speaker check on a hardware detection, and a risk of crashing audio.

These conclusions come from reading documentation, source and the phone's
config. No model was loaded and no power was measured.

### What the phone check found

Run with `tools/dsp-check.sh` on 2026-12-26, Android 17:

| Piece | Result |
| --- | --- |
| `liblistenjni.qti.so` | present |
| `QC_VOICE_UI` in the audio config | present, with GMM and PDK first stages |
| UDK second-stage engine | listed in the config; the file itself could not be checked |
| `default.lm` | not found |
| Qualcomm voice apps | none |

### Saving battery without it

Use the listening conditions (Bluetooth, Wi-Fi, charging): when they are not met
the microphone and wake lock are released. VAD saves keyword inference but keeps
both, and its effect on battery is not measured. To see whether battery is a
problem at all, compare two similar unplugged nights with listening on and off.

### When to look again

If a firmware update marks GMM as low-power capable, or a working way appears to
build custom words for a low-power engine.

## Routes

| | [LibreWakeWord](https://github.com/w1b/LibreWakeWord) | [dspwake](https://github.com/ebrevdo/dspwake) | [android-dsp-wakeword](https://github.com/JPInert/android-dsp-wakeword) |
| --- | --- | --- | --- |
| Hardware tried | Pixel 8a | OnePlus, Snapdragon 8 Elite, Android 17 | RedMagic NX809J, Snapdragon, Android 16 |
| Access | Shizuku | Shizuku | root |
| Custom words | microWakeWord conversion, Pixel only | trained from 5 recordings | trained from recordings (10 worked best) |
| Licence | AGPL-3.0 or later | no licence file | MIT |
| Maturity | proof of concept; says not to integrate yet | created 2026-12-16, one device | author uses a version daily; the published copy is not yet deployed |

The Qualcomm route (dspwake's approach, which builds on android-dsp-wakeword) was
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
| `liblistenjni.qti.so` found, and an audio config file matches | The route is possible. This phone got here; see the verdict for why it was still dropped. |
| Library `missing`, or every audio config file `no match` | Likely no-go; confirm before closing the route. |
| `cannot tell` | Not evidence either way; step 2 needs another way to check it, such as a probe running under Shizuku. |
| UDK engine file missing | Likely no custom words; confirm before going on. |
| `default.lm` missing | Expected on many phones. Training needs it, so decide where it comes from first. |

## Step 2: load test (only with the owner present)

Never written or run. Kept for a later attempt.

- Risk: a wrong model can crash the audio DSP, taking out audio and the
  microphone until a reboot. The owner accepts this for a supervised test.
- Only GMM or UDK models, never PDK.
- Change one thing per trial. Check no other app holds the microphone.
- Start with a model known to fire, so silence means something.
- Record the current assistant first and restore it afterwards.

## Acceptance criteria

| Criterion | State |
| --- | --- |
| Document hardware and firmware compatibility | Partly: other projects' devices, and a read-only check of the target phone. |
| Demonstrate hardware detection on an unrooted device | Not done. |
| Route a detection to an existing action | Not done. |
| Evaluate multiple custom wake words | Not done. |
| Verify screen-off detection and microphone handoff | Not done. |
| Compare CPU and battery use | Not done. |
| Preserve software detection as a fallback | Holds today; nothing changed. |
