#!/usr/bin/env python3
"""Offline evaluation of the optional VAD gate around the keyword spotter.

Mirrors the app's listening path:
  - KeywordPhrases / Routes.keywords / Routes.dictionary build the keyword file.
  - KwsFactory creates the sherpa-onnx keyword spotter (CPU, one thread).
  - SpeechGate gates 512-sample frames with 30-frame pre-roll and 40-frame
    hangover, resetting the keyword stream after the hangover.
  - WakeService.listen uses Silero VAD (512-sample window, 0.5 threshold) and,
    in test mode, resets the keyword stream on a match and keeps listening.

Audio is synthetic (macOS `say` with several voices and rates) plus seeded
road-like noise at a few SNRs. Generated at run time; nothing is committed.
See docs/vad-evaluation.md for the measured results and limitations.

Requires: macOS `say`, ffmpeg-free 16 kHz WAV support from say, Python 3,
numpy, sherpa-onnx, onnxruntime.
"""
import argparse
import json
import random
import re
import subprocess
import sys
import tempfile
import time
import wave
from pathlib import Path

import numpy as np
import sherpa_onnx

ROOT = Path(__file__).resolve().parent.parent
MODEL = ROOT / "assets" / "model"

SAMPLE_RATE = 16000
FRAME = 512
PRE_ROLL = 30
HANGOVER = 40
VAD_THRESHOLD = 0.5

# Defaults from KwsFactory / WakeService.
SENSITIVITY = 0
KEYWORDS_THRESHOLD = 0.25
KEYWORDS_SCORE = 1.5
NUM_TRAILING_BLANKS = 2
NUM_THREADS = 1

DEFAULT_SEEDS = "1-10"
QUIET_FLOOR_DBFS = -80.0
VOICES = ["Samantha", "Daniel", "Karen"]
RATES = [150, 210]
POSITIVES = [
    "hey computer",
    "okay computer",
    "ok computer",
    "hey uh computer",
    "hey um computer",
]
NEGATIVES = [
    "commuter",
    "computer",
    "computerized",
    "hey commuter",
    "hey calculator",
    "the computer is slow",
    "hey can you",
]
CONDITIONS = [
    ("quiet", None),
    ("road_20db", 20.0),
    ("road_10db", 10.0),
    ("road_0db", 0.0),
]
LEAD_SECONDS = 1.5
GAP_SECONDS = 4.0
TAIL_SECONDS = 1.3  # covers the 1.28 s SpeechGate hangover
PREFIXES = ["hey", "okay", "ok", "hey uh", "hey um", "okay uh", "okay um", "ok uh", "ok um"]


def normalize(text):
    text = text.strip().lower()
    text = re.sub(r"[^a-z0-9' -]", " ", text)
    return re.sub(r"\s+", " ", text).strip()


def expand_phrase(name, variants, aliases):
    base = normalize(name)
    if not base:
        raise ValueError("empty phrase")
    phrases = []
    if variants:
        base = re.sub(r"^(hey|okay|ok)( (uh|um))? +", "", base)
        if not base:
            raise ValueError("empty name after prefix")
        phrases.extend(prefix + " " + base for prefix in PREFIXES)
    else:
        phrases.append(base)
    for alias in re.split(r"[\n,;]+", aliases):
        phrase = normalize(alias)
        if phrase and phrase not in phrases:
            phrases.append(phrase)
    return phrases


def load_dictionary():
    """Mirror Routes.dictionary(): en.phone plus the app's overrides."""
    dictionary = {}
    with (MODEL / "en.phone").open(encoding="utf-8") as f:
        for line in f:
            space = line.find(" ")
            if space > 0:
                dictionary.setdefault(line[:space], line[space + 1 :].strip())
    dictionary.update(
        {
            "NABU": "N AA1 B UW0",
            "ANDRO": "AE1 N D R OW0",
            "CHATGPT": "CH AE1 T JH IY1 P IY1 T IY1",
            "OK": "OW2 K EY1",
            "UH": "AH1",
            "UM": "AH1 M",
        }
    )
    return dictionary


def encode_keywords(groups, dictionary):
    """Mirror KeywordPhrases.encode(groups, dict) with no per-route thresholds."""
    owners = {}
    out = []
    for i, group in enumerate(groups):
        for j, phrase in enumerate(group):
            phones = []
            for word in phrase.upper().split(" "):
                if word not in dictionary:
                    raise ValueError(f"unknown word: {word}")
                phones.append(dictionary[word])
            phones_line = " ".join(phones)
            previous = owners.get(phones_line)
            if previous is None:
                owners[phones_line] = i
            else:
                if previous != i:
                    raise ValueError("two routes sound identical")
                continue
            out.append(f"{phones_line} @ROUTE_{i}_A{j}")
    return "\n".join(out) + "\n"


def build_keyword_file(path):
    """Build the keyword file for the app's default route (Computer, variants)."""
    groups = [expand_phrase("Computer", True, "")]
    text = encode_keywords(groups, load_dictionary())
    path.write_text(text, encoding="utf-8")
    return text


def say_clip(text, voice, rate, path):
    subprocess.run(
        [
            "say",
            "-v",
            voice,
            "-r",
            str(rate),
            "-o",
            str(path),
            "--data-format=LEI16@16000",
            text,
        ],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.PIPE,
    )
    with wave.open(str(path), "rb") as w:
        if (w.getnchannels(), w.getsampwidth(), w.getframerate()) != (1, 2, 16000):
            raise RuntimeError("say did not produce 16 kHz mono PCM16")
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).copy()


def check_voices():
    result = subprocess.run(["say", "-v", "?"], check=True, capture_output=True, text=True)
    available = {line.split()[0] for line in result.stdout.splitlines() if line.split()}
    missing = [v for v in VOICES if v not in available]
    if missing:
        raise SystemExit(f"missing macOS say voices: {', '.join(missing)}")


def render_clips(tmp):
    """Render each unique voice/rate/phrase once; seeds only change layout/noise."""
    cache = {}
    index = 0
    for voice in VOICES:
        for rate in RATES:
            for text in POSITIVES + NEGATIVES:
                cache[(voice, rate, text)] = say_clip(
                    text, voice, rate, tmp / f"{index}.wav"
                )
                index += 1
    return cache


def is_filler(text):
    padded = f" {text} "
    return " uh " in padded or " um " in padded


def build_session(clips_cache, seed):
    """Lay out clips for one seed and mix quiet/road conditions."""
    rng = random.Random(seed)
    clips = []
    for voice in VOICES:
        for rate in RATES:
            order = [(text, True) for text in POSITIVES] + [
                (text, False) for text in NEGATIVES
            ]
            rng.shuffle(order)
            for text, positive in order:
                clips.append(
                    {
                        "voice": voice,
                        "rate": rate,
                        "text": text,
                        "positive": positive,
                        "filler": is_filler(text),
                        "pcm": clips_cache[(voice, rate, text)],
                    }
                )

    lead = int(LEAD_SECONDS * SAMPLE_RATE)
    gap = int(GAP_SECONDS * SAMPLE_RATE)
    tail = int(TAIL_SECONDS * SAMPLE_RATE)

    speech_parts = [np.zeros(lead, dtype=np.int16)]
    segments = [{"kind": "silence", "start": 0, "end": lead}]
    pos = lead
    for clip in clips:
        pcm = clip["pcm"]
        start = pos
        speech_parts.append(pcm)
        pos += len(pcm)
        end = pos
        window_end = end + tail
        speech_parts.append(np.zeros(gap, dtype=np.int16))
        pos += gap
        segments.append(
            {
                "kind": "positive" if clip["positive"] else "negative",
                "filler": clip["filler"],
                "start": start,
                "end": min(window_end, pos),
                "text": clip["text"],
                "voice": clip["voice"],
                "rate": clip["rate"],
            }
        )
        segments.append({"kind": "silence", "start": min(window_end, pos), "end": pos})

    speech_track = np.concatenate(speech_parts).astype(np.float32) / 32768.0

    # RMS of speech clips alone, used to set the noise level for a target SNR.
    clips_float = np.concatenate([c["pcm"].astype(np.float32) / 32768.0 for c in clips])
    speech_rms = float(np.sqrt(np.mean(clips_float * clips_float)))

    noise = road_noise(len(speech_track), seed + 1)
    noise /= float(np.sqrt(np.mean(noise * noise)))
    floor = white_noise(len(speech_track), seed + 2) * (10.0 ** (QUIET_FLOOR_DBFS / 20.0))

    audio_by_condition = {}
    for name, snr in CONDITIONS:
        if snr is None:
            mixed = speech_track + floor
        else:
            scale = speech_rms * (10.0 ** (-snr / 20.0))
            mixed = speech_track + noise * scale
        peak = float(np.max(np.abs(mixed)))
        if peak > 0.999:
            mixed = mixed * (0.999 / peak)
        pcm = np.clip(np.rint(mixed * 32768.0), -32768, 32767).astype(np.int16)
        audio_by_condition[name] = {"pcm": pcm, "snr": snr}
    return audio_by_condition, segments, {
        "clips": len(clips),
        "seconds": len(speech_track) / SAMPLE_RATE,
        "speech_rms": speech_rms,
    }


def white_noise(length, seed):
    """Deterministic white-noise floor, normalized to unit RMS."""
    rng = np.random.default_rng(seed)
    samples = rng.standard_normal(length).astype(np.float64)
    samples /= np.sqrt(np.mean(samples * samples))
    return samples.astype(np.float32)


def road_noise(length, seed):
    """Deterministic low-frequency-heavy Gaussian noise, shaped in the FFT."""
    rng = np.random.default_rng(seed)
    white = rng.standard_normal(length).astype(np.float64)
    freqs = np.fft.rfftfreq(length, 1.0 / SAMPLE_RATE)
    shape = 1.0 / (1.0 + (freqs / 160.0) ** 1.3) + 0.15
    shaped = np.fft.irfft(np.fft.rfft(white) * shape, length)
    return shaped.astype(np.float32)


class SpeechGate:
    """Exact port of src/dev/beau/wakerouter/SpeechGate.java."""

    def __init__(self):
        self.history = []
        self.open = False
        self.silence = 0

    def accept(self, frame, speech):
        frames = []
        if not self.open:
            if not speech:
                if len(self.history) == PRE_ROLL:
                    self.history.pop(0)
                self.history.append(frame.copy())
                return frames, False
            frames.extend(self.history)
            self.history.clear()
            self.open = True
            self.silence = 0
        frames.append(frame)
        if speech:
            self.silence = 0
        else:
            self.silence += 1
        reset = self.silence >= HANGOVER
        if reset:
            self.open = False
            self.silence = 0
        return frames, reset


class SileroVad:
    """Raw Silero VAD probability, mirroring sherpa-onnx v2.0.4 RunV4.

    Android calls Vad.compute(frame) >= 0.5f. The sherpa-onnx Python binding
    only exposes VadModel.is_speech(), which adds its own min-speech/min-silence
    state machine, so the same silero_vad.onnx model is run directly through
    ONNX Runtime with the exact reset/state handling from silero-vad-model.cc.
    """

    def __init__(self, model_path):
        import onnxruntime as ort

        options = ort.SessionOptions()
        options.intra_op_num_threads = NUM_THREADS
        options.inter_op_num_threads = NUM_THREADS
        self.session = ort.InferenceSession(
            str(model_path),
            sess_options=options,
            providers=["CPUExecutionProvider"],
        )
        self.reset()

    def reset(self):
        self.h = np.zeros((2, 1, 64), dtype=np.float32)
        self.c = np.zeros((2, 1, 64), dtype=np.float32)

    def compute(self, frame):
        x = np.asarray(frame, dtype=np.float32).reshape(1, FRAME)
        prob, new_h, new_c = self.session.run(
            ["prob", "new_h", "new_c"],
            {"x": x, "h": self.h, "c": self.c},
        )
        self.h = new_h
        self.c = new_c
        return float(prob[0, 0])


def create_kws(keyword_path):
    return sherpa_onnx.KeywordSpotter(
        tokens=str(MODEL / "tokens.txt"),
        encoder=str(MODEL / "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx"),
        decoder=str(MODEL / "decoder-epoch-13-avg-2-chunk-16-left-64.onnx"),
        joiner=str(MODEL / "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx"),
        keywords_file=str(keyword_path),
        num_threads=NUM_THREADS,
        sample_rate=SAMPLE_RATE,
        feature_dim=80,
        max_active_paths=4,
        keywords_score=KEYWORDS_SCORE,
        keywords_threshold=KEYWORDS_THRESHOLD,
        num_trailing_blanks=NUM_TRAILING_BLANKS,
        provider="cpu",
    )


def process_session(pcm, keyword_path, vad_enabled):
    kws = create_kws(keyword_path)
    vad = SileroVad(MODEL / "silero_vad.onnx") if vad_enabled else None
    gate = SpeechGate() if vad_enabled else None
    stream = kws.create_stream()
    audio = pcm.astype(np.float32) / 32768.0
    total_frames = len(audio) // FRAME

    detections = []
    read_frames = 0
    decoded_frames = 0
    speech_frames = 0

    cpu_start = time.process_time()
    wall_start = time.perf_counter()

    for fidx in range(total_frames):
        frame = audio[fidx * FRAME : (fidx + 1) * FRAME]
        read_frames += 1
        if not vad_enabled:
            frames = [frame]
            reset = False
        else:
            speech = vad.compute(frame) >= VAD_THRESHOLD
            if speech:
                speech_frames += 1
            frames, reset = gate.accept(frame, speech)
        for sample in frames:
            decoded_frames += 1
            stream.accept_waveform(SAMPLE_RATE, sample)
            while kws.is_ready(stream):
                kws.decode_stream(stream)
                key = kws.get_result(stream)
                if key:
                    detections.append(((fidx + 1) * FRAME, key))
                    kws.reset_stream(stream)
                    break  # WakeService test mode resets and breaks out of decode loop.
        if reset and vad_enabled:
            kws.reset_stream(stream)

    wall = time.perf_counter() - wall_start
    cpu = time.process_time() - cpu_start

    return {
        "detections": detections,
        "frames_total": read_frames,
        "frames_decoded": decoded_frames,
        "frames_vad_speech": speech_frames,
        "audio_seconds": total_frames * FRAME / SAMPLE_RATE,
        "cpu_seconds": cpu,
        "wall_seconds": wall,
    }


def classify(detections, segments):
    for segment in segments:
        segment["detections"] = []
    for position, key in detections:
        for segment in segments:
            if segment["start"] <= position < segment["end"]:
                segment["detections"].append(key)
                break
        else:
            # Position exactly at the end of the last frame.
            segments[-1]["detections"].append(key)

    positives = [s for s in segments if s["kind"] == "positive"]
    negatives = [s for s in segments if s["kind"] == "negative"]
    silence = [s for s in segments if s["kind"] == "silence"]
    filler = [s for s in positives if s.get("filler")]
    plain = [s for s in positives if not s.get("filler")]

    tp = sum(1 for s in positives if s["detections"])
    filler_missed = sum(1 for s in filler if not s["detections"])
    plain_missed = sum(1 for s in plain if not s["detections"])
    fp_clips = sum(1 for s in negatives if s["detections"])
    silence_events = sum(len(s["detections"]) for s in silence)
    silence_segments_flagged = sum(1 for s in silence if s["detections"])
    silence_seconds = sum(s["end"] - s["start"] for s in silence) / SAMPLE_RATE

    return {
        "positives": len(positives),
        "detected": tp,
        "missed": len(positives) - tp,
        "missed_filler": filler_missed,
        "missed_plain": plain_missed,
        "filler_positives": len(filler),
        "plain_positives": len(plain),
        "miss_rate": (len(positives) - tp) / len(positives) if positives else 0.0,
        "negatives": len(negatives),
        "false_clips": fp_clips,
        "false_alarm_rate": fp_clips / len(negatives) if negatives else 0.0,
        "silence_segments": len(silence),
        "silence_segments_flagged": silence_segments_flagged,
        "silence_false_detections": silence_events,
        "silence_seconds": silence_seconds,
        "positive_details": [
            {
                "text": s["text"],
                "voice": s["voice"],
                "rate": s["rate"],
                "filler": s.get("filler", False),
                "detected": bool(s["detections"]),
                "keys": s["detections"],
            }
            for s in positives
        ],
        "negative_details": [
            {
                "text": s["text"],
                "voice": s["voice"],
                "rate": s["rate"],
                "detected": bool(s["detections"]),
                "keys": s["detections"],
            }
            for s in negatives
        ],
    }


def parse_seeds(spec):
    seeds = []
    for part in spec.split(","):
        part = part.strip()
        if not part:
            continue
        if "-" in part:
            start, end = part.split("-", 1)
            seeds.extend(range(int(start), int(end) + 1))
        else:
            seeds.append(int(part))
    if not seeds:
        raise ValueError("no seeds given")
    return list(dict.fromkeys(seeds))


def run_all(clips_cache, keyword_path, seeds):
    runs = []
    meta = None
    for seed in seeds:
        audio_by_condition, segments, meta = build_session(clips_cache, seed)
        for condition, snr in CONDITIONS:
            pcm = audio_by_condition[condition]["pcm"]
            for vad_enabled in (False, True):
                out = process_session(pcm, keyword_path, vad_enabled)
                stats = classify(out["detections"], segments)
                row = {
                    "seed": seed,
                    "condition": condition,
                    "snr_db": snr,
                    "vad": vad_enabled,
                    **{k: v for k, v in stats.items() if not k.endswith("_details")},
                    "frames_total": out["frames_total"],
                    "frames_decoded": out["frames_decoded"],
                    "frames_vad_speech": out["frames_vad_speech"],
                    "decoded_share": out["frames_decoded"] / out["frames_total"],
                    "vad_speech_share": (
                        out["frames_vad_speech"] / out["frames_total"]
                        if vad_enabled
                        else None
                    ),
                    "audio_seconds": out["audio_seconds"],
                    "cpu_seconds": out["cpu_seconds"],
                    "cpu_per_audio_minute": out["cpu_seconds"]
                    / out["audio_seconds"]
                    * 60.0,
                    "wall_seconds": out["wall_seconds"],
                }
                runs.append(row)
    return runs, meta


def aggregate(runs):
    results = []
    for condition, snr in CONDITIONS:
        for vad_enabled in (False, True):
            rows = [
                r
                for r in runs
                if r["condition"] == condition and r["vad"] == vad_enabled
            ]
            values = lambda key: [r[key] for r in rows]
            avg = lambda key: sum(values(key)) / len(rows)
            stats = {
                "condition": condition,
                "snr_db": snr,
                "vad": vad_enabled,
                "seeds": len(rows),
                "positives": rows[0]["positives"],
                "negatives": rows[0]["negatives"],
                "filler_positives": rows[0]["filler_positives"],
                "plain_positives": rows[0]["plain_positives"],
                "missed_mean": avg("missed"),
                "missed_min": min(values("missed")),
                "missed_max": max(values("missed")),
                "missed_filler_mean": avg("missed_filler"),
                "missed_filler_min": min(values("missed_filler")),
                "missed_filler_max": max(values("missed_filler")),
                "missed_plain_mean": avg("missed_plain"),
                "missed_plain_min": min(values("missed_plain")),
                "missed_plain_max": max(values("missed_plain")),
                "false_clips_sum": sum(values("false_clips")),
                "false_clips_mean": avg("false_clips"),
                "false_clips_max": max(values("false_clips")),
                "silence_false_detections_sum": sum(
                    values("silence_false_detections")
                ),
                "silence_false_detections_max": max(
                    values("silence_false_detections")
                ),
                "decoded_share_mean": avg("decoded_share"),
                "decoded_share_min": min(values("decoded_share")),
                "decoded_share_max": max(values("decoded_share")),
                "vad_speech_share_mean": (
                    avg("vad_speech_share") if vad_enabled else None
                ),
                "cpu_seconds_mean": avg("cpu_seconds"),
                "cpu_per_audio_minute_mean": avg("cpu_per_audio_minute"),
                "missed_by_seed": [
                    {
                        "seed": r["seed"],
                        "missed": r["missed"],
                        "missed_filler": r["missed_filler"],
                        "missed_plain": r["missed_plain"],
                        "false_clips": r["false_clips"],
                    }
                    for r in rows
                ],
            }
            results.append(stats)
    return results


def cpu_ratios(runs):
    ratios = {}
    for condition, _ in CONDITIONS:
        off = {
            r["seed"]: r["cpu_seconds"]
            for r in runs
            if r["condition"] == condition and not r["vad"]
        }
        on = {
            r["seed"]: r["cpu_seconds"]
            for r in runs
            if r["condition"] == condition and r["vad"]
        }
        pairs = [on[seed] / off[seed] for seed in off if off[seed] > 0]
        ratios[condition] = {
            "mean": sum(pairs) / len(pairs),
            "min": min(pairs),
            "max": max(pairs),
        }
    return ratios


def summarize(runs, results, ratios, meta, keyword_text, seeds):
    return {
        "settings": {
            "sample_rate": SAMPLE_RATE,
            "frame": FRAME,
            "pre_roll_frames": PRE_ROLL,
            "hangover_frames": HANGOVER,
            "vad_threshold": VAD_THRESHOLD,
            "sensitivity": SENSITIVITY,
            "keywords_threshold": KEYWORDS_THRESHOLD,
            "keywords_score": KEYWORDS_SCORE,
            "num_trailing_blanks": NUM_TRAILING_BLANKS,
            "voices": VOICES,
            "rates": RATES,
            "positives": POSITIVES,
            "negatives": NEGATIVES,
            "seeds": seeds,
            "quiet_floor_dbfs": QUIET_FLOOR_DBFS,
            "conditions": [{"name": n, "snr_db": s} for n, s in CONDITIONS],
            "clips": meta["clips"],
            "audio_seconds_per_condition": meta["seconds"],
            "sherpa_onnx": getattr(sherpa_onnx, "__version__", "unknown"),
            "keyword_file": keyword_text,
        },
        "results": results,
        "cpu_on_off_ratio": ratios,
        "runs": runs,
    }


def print_report(summary):
    s = summary["settings"]
    print(
        f"sherpa-onnx {s['sherpa_onnx']}; {s['clips']} clips, "
        f"{s['audio_seconds_per_condition']:.1f} s per condition; "
        f"{len(s['seeds'])} seeds; quiet floor {s['quiet_floor_dbfs']} dBFS"
    )
    print(
        f"voices={','.join(s['voices'])} rates={','.join(map(str, s['rates']))} "
        f"seeds={','.join(map(str, s['seeds']))}"
    )
    print()
    header = (
        f"{'condition':<11} {'vad':<3} {'missed mean(range)':>20} "
        f"{'filler/plain':>12} {'negFA sum':>9} {'silFD sum':>9} "
        f"{'speech%':>8} {'decoded%':>9} {'cpu s':>7} {'on/off':>7}"
    )
    print(header)
    print("-" * len(header))
    for row in summary["results"]:
        speech = (
            f"{100.0 * row['vad_speech_share_mean']:.1f}%"
            if row["vad_speech_share_mean"] is not None
            else "-"
        )
        ratio = (
            f"{summary['cpu_on_off_ratio'][row['condition']]['mean']:.2f}x"
            if row["vad"]
            else "-"
        )
        missed = (
            f"{row['missed_mean']:.1f} "
            f"({row['missed_min']}-{row['missed_max']})"
        )
        fillers = (
            f"{row['missed_filler_mean']:.1f}/"
            f"{row['missed_plain_mean']:.1f}"
        )
        print(
            f"{row['condition']:<11} {('on' if row['vad'] else 'off'):<3} "
            f"{missed:>20} {fillers:>12} "
            f"{row['false_clips_sum']:>9} {row['silence_false_detections_sum']:>9} "
            f"{speech:>8} "
            f"{100.0 * row['decoded_share_mean']:>8.1f}% "
            f"{row['cpu_seconds_mean']:>7.2f} {ratio:>7}"
        )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--seeds",
        default=DEFAULT_SEEDS,
        help=f"comma/range list of seeds (default: {DEFAULT_SEEDS})",
    )
    parser.add_argument("--json", metavar="PATH", help="also write the full JSON results")
    args = parser.parse_args()
    seeds = parse_seeds(args.seeds)

    for name in [
        "tokens.txt",
        "en.phone",
        "silero_vad.onnx",
        "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
        "decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
        "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
    ]:
        if not (MODEL / name).is_file():
            raise SystemExit(f"missing model asset: assets/model/{name}")
    if not (ROOT / ".git").exists() and not (ROOT.parent / ".git").exists():
        raise SystemExit("run from the repository")

    check_voices()
    with tempfile.TemporaryDirectory(prefix="vad-eval-") as tmpname:
        tmp = Path(tmpname)
        keyword_path = tmp / "keywords.txt"
        keyword_text = build_keyword_file(keyword_path)
        clips_cache = render_clips(tmp)
        runs, meta = run_all(clips_cache, keyword_path, seeds)
        results = aggregate(runs)
        ratios = cpu_ratios(runs)
        summary = summarize(
            runs, results, ratios, meta, keyword_text, seeds
        )
        print_report(summary)
        if args.json:
            Path(args.json).write_text(
                json.dumps(summary, indent=2) + "\n", encoding="utf-8"
            )


if __name__ == "__main__":
    main()
