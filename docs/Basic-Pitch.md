# Basic Pitch Java integration (development)

Composer runs Spotify's Basic Pitch ICASSP 2022 model locally in the JVM
using CPU ONNX Runtime 1.20.0. Translation works offline with the bundled
model. The original and latest methods use the same model weights.

## Setup

Build as usual with JDK 21.

```sh
mvn clean test package
java -jar target/Composer.jar
```

Maven resolves ONNX Runtime and copies it to target/lib/onnxruntime.jar.
The verified official v0.4.0 model is now included inside Composer.jar at
basic-pitch/nmp.onnx. No separate model setup, Python, pip, network access at
runtime, or external ONNX installation is required. Native packages stage the
runtime JAR at launcher/lib/onnxruntime.jar beside the main JAR and include
the Java runtime. For development, keep the target/lib and repository lib
directories intact. Browse is an optional exact-checksum override; Use bundled
restores the internal model. The CLI accepts bundled in place of a model path.

The adapter verifies SHA-256:
```
2c3c1d144bfa61ad236e92e169c13535c880469a12a047d4e73451f2c059a0ec
```
This is the exact model checksum in the supplied benchmark metadata.

## Use

Open **Recording → Translate** or choose **Translate** on a recorded clip.
The transcription menu has four choices.

| Method | When to use it |
| --- | --- |
| Baseline | Use the original native waveform detector. |
| Fundamental Recovery + Refined Attacks | Use native processing with attack refinement and weak fundamental recovery. |
| Basic Pitch (ONNX, original) | Compare the original neural decoder without waveform refinement. |
| Basic Pitch (ONNX, latest) | Start here for the current translation pipeline, including ACC8c (`LOCAL_STEPS`). |

New users start on **Basic Pitch (ONNX, latest)**. A saved choice stays
selected if it is still visible. Older native choices map to Fundamental
Recovery + Refined Attacks. Older Basic Pitch choices map to latest.
Starting a translation saves the displayed choice. All older algorithms
remain in the code, and every Basic Pitch mode is available to benchmarks.

General uses the full model range (MIDI 21–108). Bass, Guitar and Voice
constrain output to their instrument ranges. Enable overlapping pitches
with Guitar or General for the new transition and repeat processing.
The neural amplitude setting defaults to 0.50. The primary decoder
minimum defaults to 127.7 ms. The latest method may recover shorter
transitions, including steps under the LOTRO notation minimum of 60 ms.
Review them before export. Translation leaves the source recording intact.

## Implementation and limits

- Selected native PCM channel and native sample range, with 64-tap windowed-sinc resampling to 22.05 kHz. The Python reference uses librosa resampling, which may produce different predictions.
- Official 43,844-sample mono windows, 7,680-sample overlap, zero padding, and central 142 output frames from each 172-frame prediction. Note and onset tensors consumed by name, with checked shapes; the original mode ignores contours. BP9 and its successors use contour evidence for discrete notes. The translator does not emit continuous MIDI pitch bends.
- Note extraction adapted from Basic Pitch v0.4.0: scaled frame-change onset evidence, reverse-time onset peaks, residual-energy recovery, adjacent pitch suppression, mean activation. Frame timestamp convention follows the official version, including its window correction; no newly fitted offset.
- Native tensor/session resources closed on all normal/exception paths. CPU threads bounded to four. Cancellation checked between inference windows and during audio conversion/decoding, not inside a running native inference call. Maximum 15 minutes per translation; split longer clips. The PCM and posterior arrays are retained for global note decoding, so memory scales with selected duration.
- The [recording benchmarks](Audio-to-MIDI-Roadmap.md#acc8-benchmark) measure offline output on a small development set. They do not establish exact decoder parity, live performance or installer compatibility.

## Compare Java against the original benchmark

Use the mono WAVs generated in the existing Python benchmark output directory, not the original stereo FLAC. Example on Linux after Maven package:

```sh
MODEL=bundled
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchBenchmark \
  "$MODEL" "$HOME/basic-pitch-results/bass2_mono.wav" \
  "$HOME/bass-test-2(1).mid" 4 1.7075 0 127.7 bass2-java-unfiltered.csv
java -cp "$CP" com.digero.maestro.guitar.BasicPitchBenchmark \
  "$MODEL" "$HOME/basic-pitch-results/bass2_mono.wav" \
  "$HOME/bass-test-2(1).mid" 4 1.7075 0.50 127.7 bass2-java-filtered.csv
java -cp "$CP" com.digero.maestro.guitar.BasicPitchBenchmark \
  "$MODEL" "$HOME/basic-pitch-results/bass5_mono.wav" \
  "$HOME/bass-test-5.mid" 4 1.3475 0.50 127.7 bass5-java-filtered.csv
```

The CLI reports same-pitch fixed-offset matches, precision, recall and F1 at 25/50/75/100/125/250 ms and saves individual Java notes (velocity is rounded to MIDI units). It refuses to overwrite an existing output CSV. On Windows use semicolon in the classpath.

The ordinary Maven regression now runs actual bundled model inference and cache comparisons. An optional external-model verification can be run with (set MODEL to a real model path, not bundled):
```sh
java -Dcomposer.basicPitch.model="$MODEL" -cp "$CP" com.digero.maestro.guitar.BasicPitchRegression
```

## Third-party attribution

- Basic Pitch: Copyright 2022 Spotify AB, Apache License 2.0. Java note-decoding and window/time conventions adapted from https://github.com/spotify/basic-pitch/tree/v0.4.0/basic_pitch (note_creation.py, inference.py, constants.py). See licenses/Basic-Pitch-LICENSE.txt for the upstream license; the Java adaptation identifies changes in its source header.
- Unmodified official model from https://github.com/spotify/basic-pitch/blob/v0.4.0/basic_pitch/saved_models/icassp_2022/nmp.onnx (230444 bytes, upstream Git blob c30e5f9438e798604b7177aa26be1fe64482f767). Retain Basic-Pitch-LICENSE.txt and Basic-Pitch-NOTICE.txt.
- ONNX Runtime: Microsoft, MIT license. Maven artifact com.microsoft.onnxruntime:onnxruntime:1.20.0; see https://github.com/microsoft/onnxruntime/tree/v1.20.0 . The dependency is not vendored into Composer sources. The unmodified runtime JAR and pinned upstream LICENSE/ThirdPartyNotices.txt are included in native packages. Review any additional platform-specific redistribution obligations before publishing.

Composer's original code remains MIT; the adapted Basic Pitch decoder retains applicable Apache 2.0 terms. No automatic GitHub Actions.


## Development history

The sections from BP4 through ACC7 describe the options and comparison
counts at each release. Use the four current menu entries above for
translation. To compare the individual stages, see the [ACC8 benchmark](#acc8-benchmark).

## Hybrid waveform attack refinement (BP4)

Choose **Basic Pitch + Composer attack refinement (experimental)** for the same neural candidate extraction and filters followed by an onset-only waveform pass. The DSP noise gate is enabled for this method (default .008); it does not affect neural candidate extraction. The original Basic Pitch method remains selectable. Minimum note duration applies to the neural decoder; after shifting starts, durations can differ.

The refiner consumes the very same 22.05 kHz selected/trimmed/resampled PCM array used for inference. It uses centered short-window spectral flux, pitch-associated harmonic energy and short-block RMS rise, searching within ±75 ms of each neural candidate's start. It preserves note count, pitches, velocities and original releases; no split or harmonic removal. If evidence is insufficient, retain the neural onset. Same-pitch previous ends constrain earlier moves, and monophonic mode constrains moves against all preceding note ends. No fixed timing offset, quantization, latency change or second inference. Progress is split 85% neural / 15% attack refinement. Cancellation and source-change checks remain in place.

The existing benchmark CLI accepts an optional ninth argument `hybrid` after the new output CSV path. For example, with the same MODEL and CP variables as above:

```sh
java -cp "$CP" com.digero.maestro.guitar.BasicPitchBenchmark \
  "$MODEL" "/path/to/basic-pitch-results/bass2_mono.wav" \
  "/path/to/bass-test-2(1).mid" 4 1.7075 0.50 127.7 bass2-java-hybrid.csv hybrid
```

Omit the final argument for pure Basic Pitch. Use a fresh CSV filename. Use the same settings for direct comparison with earlier outputs. The experimental method does not replace the current default.

## BP5 — experimental adaptive candidate admission

Select **Basic Pitch + adaptive admission (experimental)** in the translation
dialog. No launch parameter or restart is necessary. Pure Basic Pitch, BP4
attack refinement and the default native method remain selectable. For the
benchmark, use the final `adaptive` argument instead of `hybrid`. Use a new
output CSV. The old JVM-wide adaptive-admission property is no longer read.

The minimum note amplitude is now a reference threshold in this opt-in mode.
At .50, candidates down to .38 may be rescued by persistent fundamental
energy in two disjoint in-note windows, provided a stronger co-onset harmonic
parent does not explain them. In Bass and Voice only, an existing near-threshold
candidate (up to .56 at the default) may be rejected when a substantially
stronger lower candidate explains its pitch, onset, overlap and stable
waveform amplitude ratio. Guitar/General keep their baseline candidates.
Zero amplitude threshold bypasses adaptive admission. Profile constraints,
monophonic selection, original velocity and release, and the BP4 timing pass
remain in place. No extra inference or model download is performed.

These are initial heuristic settings, not fitted thresholds. A real simultaneous
octave can resemble a harmonic; short, very low and ambiguous notes may have
insufficient spectral resolution. This pass cannot recover a note absent from
the neural decoder, and the admission gate does not measure calibrated neural
confidence. Compare fixed-offset precision and recall on the original bass
recordings and held-out guitar/voice samples before enabling it by default.


## BP6 — profile spectral verification

Select **Basic Pitch + profile spectral verification (experimental)** in the
same translation-method menu. It includes BP5 admission and BP4 timing, but
adds profile-aware evidence for below-threshold candidates only:

- All profiles check whether a resolvable spectral peak belongs to a neighboring
  semitone. Unresolved low-frequency lobes are not treated as negative evidence.
- Bass accepts a weak/missing fundamental only if the second and third harmonics
  are persistent, locally tonal, centered and reasonably balanced in two disjoint
  windows. Voice also needs weak root or fourth-partial evidence.
- Guitar and General do not infer a missing fundamental. In polyphonic Bass/Voice,
  an already admitted overlapping upper neural note blocks missing-root recovery.
- BP5's baseline admission and conservative harmonic veto are unchanged. A zero
  amplitude threshold still bypasses the admission stage. No new pitches absent
  from the decoder, pitch bends, timing offsets, release or velocity changes.

The thresholds are heuristic and not tuned on held-out recordings. Real
simultaneous partial-related notes, vibrato, inharmonic strings, short notes and
very low roots can remain ambiguous. This phase changes candidate admission, not
the live translator or the default native method.

For CLI comparisons, the optional ninth argument is
`neural`, `hybrid`, `adaptive`, `spectral` or `boundaries`; an optional tenth argument is
`general`, `bass`, `guitar` or `voice`. Omission preserves the previous
General-profile behavior. Compare modes using the same profile, offsets,
duration and amplitude, and fresh CSV names. Example:

```sh
java -cp "$CP" com.digero.maestro.guitar.BasicPitchBenchmark \
  "$MODEL" "/path/to/basic-pitch-results/bass2_mono.wav" \
  "/path/to/bass-test-2(1).mid" 4 1.7075 0.50 127.7 bass2-bp6.csv spectral bass
```


## BP7 — repeated notes and release boundaries

Select **Basic Pitch + repeated notes / releases (experimental)** in the
existing translation dialog. This runs BP6, including the original BP4 attack
refinement, then a bounded pitch-local envelope pass on the same 22.05 kHz PCM.
Earlier modes and the native default are unchanged; no launch parameter is needed.

The pass estimates fundamental amplitude at the candidate frequency and nearby
detunings in centered Hann windows of roughly 46–93 ms, sampled about every
10 ms. A clear pitch-local dip lasting at least three envelope samples, followed
by sustained recovery to at least half the recent peak, can divide a merged
candidate. It preserves the intervening gap rather than filling it with a
continuous note. Resulting segments must be at least about 90 ms. A sufficiently
strong note with a persistent low-energy tail can have its last release
shortened by at most about 250 ms. The original release is never extended.
Pitch, velocity, initial attack, source audio and sample coordinates are retained.

Short or weak notes, overlapping candidates with potentially conflicting
fundamentals or low harmonics, and ambiguous evidence retain BP6 boundaries.
The pass has a 120-million window-sample work budget per clip; remaining notes
that do not fit the budget keep their BP6 boundaries. This is a conservative
initial version: legato repeats without a deep amplitude dip may be missed;
a deep expressive dip or quiet sustain could be misclassified. The neural
minimum duration applies to decoder candidates, not the post-refinement segments.
The existing noise gate also affects the minimum envelope strength. Zero neural
activation threshold bypasses admission, not boundary refinement.

The optional benchmark CLI mode is `boundaries`. Compare it with `spectral`
using the same profile and fixed reference offset; use fresh CSV names. CSV
includes start and end seconds for inspecting both repeat attacks and releases.
Current CLI F1 measures attacks only, not release accuracy.

Focused Java 21 synthetic boundary regression passed with minimal decoder and
settings/result interfaces; full Maven, UI, real ONNX and real-recording tests
remain pending. The regression is registered in the regular Maven suite.


## BP8 — recording-adaptive profile

Select **Basic Pitch + recording-adaptive profile (experimental)** in the
translation dialog. It includes BP7; the other methods and the native default
remain unchanged. The optional ninth CLI mode is `calibrated`.

Calibration uses the exact selected/trimmed 22.05 kHz inference PCM and decoded
candidate intervals, not a different channel or the full untrimmed recording.
It measures DC-removed RMS in 20 ms blocks. Candidate-free blocks exclude all
decoded notes plus 60 ms margins. Strong in-profile candidate interiors
(mean neural activation at least .55) supply signal statistics. The 75th
percentile of background RMS estimates noise; the 25th percentile of active
RMS anchors signal level. The active interquartile ratio is recorded for
diagnostics in the internal calibration result.

- At least six background and eight active blocks are required; active RMS must
  be at least .0005 and three times background RMS. Otherwise BP7 settings apply.
- Target DSP gate is max(3 x noise RMS, .08 x lower-quartile active RMS);
  Voice uses 3.5 and .06 instead. The effective gate is bounded between
  half and twice the manual gate (and below 1).
- The absolute spectral evidence floor for below-threshold candidate recovery
  is 1.5 x background RMS, limited to .0005–.006. This replaces BP6's fixed
  .001 floor only in BP8. Existing tonal contrast, pitch and harmonic checks
  remain; above-threshold admission and harmonic veto are unchanged.
- Neural activation threshold, minimum neural duration, pitch range, channel,
  polyphony, source audio and velocities are not recalibrated. The waveform
  gate affects the BP4 onset and BP7 boundary stages. A zero activation threshold
  still bypasses candidate admission.

These are recording-wide heuristics, not a trained profile or local
time-varying noise estimator. Candidate-free windows can contain missed notes,
and strongly compressed/continuous material may have no trustworthy background
samples. Calibration is not a measurement of SNR in individual spectral bins.
No gain normalization, extra inference, automatic profile selection or new
pitch-contour processing. The next phase is pitch contours, bends and slides.

Focused Java 21 calibration regression passed against minimal decoder and
settings interfaces. Integrated admission regression added; full Maven,
UI and real-model/recording comparison remain pending. Compare BP7
(`boundaries`) and BP8 (`calibrated`) with identical profile, offset, and
user thresholds; the CLI still measures attack F1, not release accuracy.


## BP9 — pitch contours and discrete slides

Select **Basic Pitch + pitch contours / slides (experimental)** in the
translation dialog, or use the optional CLI mode `contours`. BP8 and all
earlier modes remain selectable; no launch flag is necessary.

The verified Spotify Basic Pitch v0.4.0 model's third ONNX output,
`StatefulPartitionedCall:0`, has 264 pitch bins (three per semitone) and
172 time frames per inference window. The Java adapter requests it only
for BP9, checks the shape and finite activation range, and retains the same
central frames as the note/onset tensors. The contour is packed to unsigned
8-bit activation values (~20 MiB plus row overhead for the longest allowed
clip), with no extra inference pass. See upstream
[inference.py](https://github.com/spotify/basic-pitch/blob/v0.4.0/basic_pitch/inference.py)
and [constants.py](https://github.com/spotify/basic-pitch/blob/v0.4.0/basic_pitch/constants.py).

BP9 first runs the complete BP8 pipeline, then examines isolated admitted notes
using their refined boundaries and existing decoder sample-time mapping.
Only a continuous, monotonically moving local ridge with stable initial and
final plateaus (ten frames each, about 116 ms), sufficient activation (~.45)
and no nearby competing ridge can split a note. The displacement must be
exactly one or two semitones relative to the initial ridge, including
intermediate contour evidence. This avoids treating a static one-bin tuning
offset as a slide. Initial attack, final release and velocity are preserved;
the split occurs at the arrival of the destination plateau. Both resulting
notes must be at least 100 ms, and the destination must fit the analysis
profile and model range. Overlaps, weak/ambiguous evidence, short notes,
vibrato that returns to its origin, and abrupt jumps retain BP8 notes.
Only one transition is allowed per original note.

This is an intentionally conservative, discrete approximation for LOTRO/ABC,
not expressive MIDI pitch-bend generation. A held bend and a slide to the same
target may be indistinguishable; both may become two notes. Continuous bends,
multiple movements and rapid slides remain unrepresented. No automation or
project format changes, no channel-wide pitch bends, and no claim of continuous
pitch playback in ABC. Shape/activation errors in the requested ONNX contour
are explicit translation errors, while unavailable/ambiguous note-level
evidence leaves existing notes intact.

Focused Java 21 contour regression passed using the decoder's sample mapping
and minimal settings/result interfaces. Actual-model smoke now also exercises
BP9 if a model is supplied to the optional regression. Full Maven, real
ONNX and held-out recordings are not yet validated. Strict thresholds may
miss real slides, and an apparent smooth ridge can reflect model smoothing;
compare `calibrated` and `contours` on the same recording with identical
settings and fixed reference offsets. Attack F1 alone is not a measure of
expressive slide accuracy.


## BP10 — bundled runtime and comparison workflow

BP10 is an infrastructure improvement across all Basic Pitch modes, not an
eighth inference algorithm. The dialog remembers the last executed method,
profile, overlap setting, gate, minimum amplitude and duration, plus the
channel for browsed files. Existing recorded clips still use channel one.
Old custom-model preferences are intentionally not migrated so the bundled
model is the default; a new explicit selection can be reset with Use bundled.

A single dialog-local cache stores selected/resampled PCM, note/onset
posteriors and optionally packed contours, at an estimated 64 MiB maximum.
The source's real path, size, modified time, file key, channel and native
sample range must match. Every model selection is checksum verified; the
only accepted model is byte-identical to the bundled one. Changing mode,
profile, gate, amplitude, polyphony or duration reuses inference if compatible;
decoding still reruns for the selected minimum duration. First switching to
Contours requires one additional inference if contours were not retained;
the richer cache can serve earlier methods. The status reports reuse.
Browsing another file, changing channel, failed processing or dialog close
clears cached data. Larger takes use the existing uncached 15-minute limit.
File metadata is checked again after processing; edits that preserve all
metadata are not detected. No native session or static PCM cache is kept.
The budget is an estimate of retained arrays, not a bound on total JVM/native
memory. Full end-to-end memory and latency measurements remain outstanding.

Native packaging includes the unmodified ONNX Runtime 1.20.0 JAR (including
its supported JNI libraries), bundled model, upstream licenses/notices and
the existing jpackage Java runtime. The relocated package probe now runs
actual A3 inference with contours from the bundled resource, and a failed
probe prevents package publication. Maven also tests real model inference
and cache hits. No automatic workflows are run. Windows still requires
qualification on a clean supported machine: ONNX Runtime uses the Microsoft
Visual C++ runtime; the bundled JDK/OS DLL availability must be verified
rather than assuming an already configured development machine is clean.
Linux uses the host's normal compatible system libraries. No claim of
validated installers until these tests actually run.


Windows x64 package builds additionally inspect the normal PE imports of the
ONNX Runtime native DLLs and their Microsoft CRT dependencies. The packager
copies the needed redistributables alongside Composer.exe from the bundled
JDK, or from an explicitly supplied official x64 Microsoft.VC143.CRT directory
(`COMPOSER_MSVC_REDIST_DIR` on the build machine) when the JDK lacks a required
DLL. A missing import aborts packaging rather than depending on System32.
Use only redistributables you are licensed to distribute and retain the
associated notices. No runtime downloads or separate VC++ setup are intended.
The static import check does not replace a real clean-system installation test,
nor does it cover dynamically loaded/delay-load components.


## Unlabelled recording corpus benchmark

Keep private WAV recordings outside the repository. The local corpus runner
processes every .wav file directly in a supplied directory (not recursively),
using the bundled verified model. After `mvn clean test package`:

```sh
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchCorpusBenchmark \
  "/path/to/wav-recordings" "corpus-results-auto" auto
```

Use a new output directory in an existing parent. On Windows separate the
classpath with semicolons. Optional profile choice: auto (filenames containing
Live Bass MIDI -> Bass, Carvin -> Guitar, others -> General), or explicitly
general, bass, guitar, voice. Filename classification is an assumption,
not inferred instrument identity; use an explicit override where needed.
All runs use first audio channel, full untrimmed take, polyphony enabled,
gate .008, amplitude .50 and minimum duration 127.7 ms. CONTOURS runs first
to warm the dialog-equivalent cache for the other six modes. Elapsed times
include inference only when the cache is not reused, so do not compare cold
and cached timings as equal workloads.

The output contains summary.csv (source SHA-256, file, mode, note count,
elapsed time, reuse flag, same-pitch baseline attack matches at 25/50/125 ms,
symmetric 50 ms agreement) and per-mode note CSVs with full boundaries and
velocities. errors.csv records failed takes; the command exits nonzero if
any take fails. Source files are not copied or changed. Agreement with the
NEURAL baseline is not accuracy: no reference MIDI or annotated ground
truth is assumed. For scored precision, recall and F1, use the original
BasicPitchBenchmark with independently aligned reference MIDI. Do not fit
alignment separately for each mode. The corpus runner does not publish or
upload anything. Its model-free helper regression is registered; full
Maven and actual corpus execution require a local Composer build.


For parameter sweeps the runner also accepts `--amplitude`, `--minimum-ms`,
`--onset-threshold` (default 0.5) and `--frame-threshold` (default 0.3). The
two thresholds control note decoding only and are recorded in settings.txt;
the application always uses the defaults. See
[the direction assessment](Audio-to-MIDI-Assessment.md).

## ACC1 — opt-in transcription diagnostics

Run the same corpus command with a new output directory and a trailing
`--diagnostics` argument:

```sh
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchCorpusBenchmark \
  "/path/to/wav-recordings" "corpus-results-diagnostics" auto --diagnostics
```

The existing summary, errors and note CSV schemas are unchanged. Two new
files appear only with the flag:

- diagnostics.csv: recording id, mode, stage, reason, MIDI pitch,
  start/end samples (selected 22.05 kHz PCM coordinates), neural activation
  where available, related pitch where available, and semicolon-separated
  numerical evidence. Blank pitch denotes a clip-level event. Decoder
  candidate bounds are pre-refinement (and can precede end clamping);
  attack, repeat, release and contour rows use their own input boundaries.
  Do not assume a stable note ID across stages or modes.
- diagnostic-counts.csv: complete counts grouped by recording, mode, stage
  and reason, plus dropped_detail_rows. Details are capped at 50,000 per
  translation; counts continue. Counts of spectral windows are not counts
  of distinct notes.

Admission records thresholds, rescued/vetoed candidates, detected harmonic
parents, parent activation/overlap and actual tested spectral window peaks.
A parent veto is the existing conservative eligibility check, not proof of
a false note. BP4 records onset shifts and scores. BP7 reports overlapping
harmonic conflicts, short candidates, work-budget skips, valley and re-entry
failure counts, splits and release-tail evidence. BP8 reports effective
gate, noise/signal statistics and fallback. BP9 records its first decisive
rejection (including the blanket overlap guard, length, weak/competing
ridge, endpoint, displacement and continuity checks), or accepted split.
It does not analyse contours behind the overlap guard in ACC1.

Diagnostics are observational: no new admission or timing thresholds,
no changes to prior mode selection, no retained audio, no automatic uploads.
The sink is explicit, local to a translation and discarded after writing
each run. Timing with diagnostics includes diagnostic collection overhead,
and should not be treated as the original performance baseline. Partial
diagnostics for completed modes may exist for a take that subsequently fails;
check errors.csv before aggregating. This is a benchmark-only opt-in, not
a new dialog control. Model-free regression checks bounded details, counts,
reasons and output equality with diagnostics on/off; full Maven and real
corpus execution remain pending local validation.

ACC2 and ACC3 should use these data before changing harmonic or overlap rules.
Reference MIDI is still needed to determine musical accuracy.


## ACC2 and ACC3 — polyphonic refinements

Two additional in-dialog methods and CLI modes are available:
`harmonic_independence` (ACC2, cumulative with BP9) and `local_contours`
(ACC3, cumulative with ACC2). Previous modes and the native default are
unchanged. The corpus runner automatically includes both, retaining its
CONTOURS-first cache warmup. Compare CONTOURS vs HARMONIC_INDEPENDENCE for
ACC2 and HARMONIC_INDEPENDENCE vs LOCAL_CONTOURS for ACC3. No launch flags.

ACC2 only revisits below-threshold candidates blocked by the existing
harmonic-parent check, in polyphonic Guitar/General profiles. It requires a
measurable separate upper attack: at least 768 samples (~35 ms) of earlier
parent sound, and two consecutive 768-sample windows inside the overlap.
The lower fundamental must be tonal and relatively stable; the upper
pitch must be tonal after the attack, rise at least 2.5x above its prior
amplitude (and spectral floor), increase its upper/lower ratio at least
2.5x, and retain at least 65% of its post-attack energy in the next window.
The existing parent-selection rules remain unchanged; all original
above-threshold notes and Bass/Voice admission decisions remain unchanged.
Diagnostics record independence rejection or rescue and measured amplitudes.
This is a narrow positive-evidence experiment, not proof of separate strings:
changing harmonic timbre can imitate it, co-onset octaves remain ambiguous,
and low fundamentals may not be resolvable in the short windows. No
additional candidates are manufactured; existing neural identities only.

ACC3 replaces only BP9's blanket overlap exclusion. A sweep examines every
overlapping admitted input note. A pitch within four semitones, or a lower
note with its second through fifth partial within four semitones, blocks
the candidate. A distant higher pitch does not automatically block a
lower contour. Existing ridge, activation, plateau, displacement and
minimum-segment checks are unchanged. The guard checks input note intervals,
not every unadmitted pitch, and does not guarantee separation of all
possible harmonic or neural interference. No continuous pitch bends.
Diagnostics distinguish local interference from distant allowed overlap.

Synthetic regression covers independent versus coupled harmonics, co-onset
and mono preservation, old mode preservation, a distant overlap slide and
a later conflicting pitch. Full Maven and real-corpus accuracy remain
pending. Thresholds are initial heuristics, not tuned against reference
MIDI. Run both corpora again with --diagnostics and compare the two new
modes against their immediate predecessors.


## ACC4 — smoothed contours and reference scoring

The new selectable mode `SMOOTH_CONTOURS` (CLI `smooth_contours`) includes
ACC3. It retains the local interference guard, ten-frame endpoint plateaus,
one/two-semitone displacement and 100 ms minimum split durations. Interior
confidence dips down to 90/255 can be tolerated for at most two consecutive
frames, at most 10% of the ridge, with strong surrounding bins within two
bins and measured weak bins within one bin of the interpolated trajectory.
No weak endpoint, competing peak or invalid row is bridged. Isolated one-bin
jitter between identical strong neighbors is suppressed. Intermediate
movement must still have strong measured evidence; no synthetic pitch
points are generated. The original modes remain unchanged. Short neural
candidate recovery is not part of this increment.

The corpus benchmark now accepts optional flags in any order after the
optional profile: `--diagnostics`, `--references manifest.tsv`,
`--amplitude 0.45`, `--minimum-ms 60`. Defaults remain .50 and 127.7 ms.
settings.txt records the run settings. All ten modes run, with CONTOURS
first for cache reuse.

Reference TSV (literal tabs, paths relative to manifest, exact WAV
basename, zero-based MIDI track, seconds added to MIDI times):

```text
wav	midi	track	offset_seconds
example.wav	example.mid	1	0.000
```

Use one independently established offset per take, identical across methods.
Zero is an explicit unadjusted alignment, not verification of synchronization.
Partial manifests score mapped recordings only. Duplicate/unknown names,
empty references, invalid tracks, unmatched note-ons/offs or non-PPQ MIDI
are rejected. Tempo maps are honored; MIDI note-off defines release, not
the end of audible decay. Pitch bends are counted, not converted to
discrete notes; aggregates separate bend-containing takes.

```sh
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchCorpusBenchmark \
  "/path/to/refs" "corpus-acc4-guitar-127" guitar --diagnostics \
  --references "/path/to/refs/references.tsv" --minimum-ms 127.7
```

Outputs: reference-scores.csv per recording/mode/tolerance,
reference-aggregate.csv micro totals (all, with_pitch_bend,
without_pitch_bend), and reference-unmatched-125ms.csv. Matching uses
chronological one-to-one same-pitch attacks (maximum cardinality within
each pitch), not minimum-error alignment. Release is measured on those
same pairs with tolerance max(50 ms, 20% reference duration); combined
attack+release F1 uses all detected and reference notes as denominators.
MAE is conditional on matched attacks; blank if none. Raw bend-event
counts are not pitch accuracy. If any run fails, consult errors.csv;
partial results are not a complete comparison. No fitting or uploads.

Reference-scoring and synthetic confidence/jitter regression registered in
Maven; full build and real recordings still require local validation.


## ACC5a — false re-articulation correction

Select **Basic Pitch + false re-articulation correction (ACC5a)**, or
`merged_fragments` in the single-recording benchmark. This is cumulative
with ACC4, with all previous methods retained. The corpus runner now
automatically compares eleven modes. Compare MERGED_FRAGMENTS directly
with SMOOTH_CONTOURS, using identical profile, duration, amplitude and
reference offsets. No new application launch options.

Only polyphonic Guitar/General profiles are eligible. Adjacent same-pitch
fragments must each have at least 90 ms of context, with at most a 45 ms
gap or 20 ms overlap and a later ending second note. A fresh higher note
(at least five semitones away) must begin within 50 ms of the join, with
no preceding nearby upper pitch active or ending in the preceding 100 ms.
This protects upper slides/re-articulations. Five pitch-adaptive Hann
windows (768–2048 samples) test the lower fundamental, rejecting overlap
from other fundamentals or low partials. Energy must remain above the
waveform floor, with minimum/maximum ratio >= .72, post/pre <= 1.15 and
consecutive increases <= 1.20. Local complex phase continuity and
frequency consistency must also agree. Separately resolvable second to
fourth partials are checked for fresh attack energy (veto only).
The merged note retains the first attack and velocity and the last
existing release; no new pitch or extension beyond the fragments.
No change to isolated repetitions, mono, Bass or Voice. The original
manual gate anchors the waveform floor. Work and lookup caps preserve
remaining candidates if exceeded.

Diagnostics use stage fragment with merge, no_fresh_upper_attack,
short_context, spectral_interference, energy_discontinuity,
phase_discontinuity, partial_reattack and work_budget reasons; note-level
rows identify the later candidate and related upper/interfering pitch.
Early gap/duration ineligibility is not logged. Raw onset tensors are not
used directly in this first merge experiment; decoded note boundaries
provide the timing evidence. Neural-onset-assisted re-articulation and
independent release restoration are later ACC5 increments.

Focused Java 21 regression passed against minimal decoder/settings/
diagnostics interfaces. Development-set replay of the exact refiner on
the nine saved ACC4 Guitar 127.7 ms note CSVs and matching WAVs (SciPy
resampling to 22.05 kHz, not the integrated Composer resampler) removed
13 notes: 373 -> 360, 283 matched attacks retained, release matches
175 -> 183 at 125 ms onset tolerance with zero reference offsets.
Attack F1 78.50 -> 79.94%, combined F1 48.54 -> 51.69%.
No changed notes in the repeated, slides or single-string exercises.
The same references informed the safeguards, so this is not held-out
accuracy or fresh ONNX inference. Full Maven and integrated corpus runs
are pending. A soft re-pluck can still resemble sustained oscillation;
the rules are deliberately restrictive, and unresolved interference
or shorter fragments can prevent useful merges.


## ACC5b — conservative sustained note restoration

Select **Basic Pitch + sustained note restoration (ACC5b)** or
`restored_sustain` in the single-recording benchmark. Cumulative after
ACC5a; all earlier modes and existing preference names are retained.
The corpus runner automatically compares twelve modes.

Only polyphonic Guitar/General notes with adequate duration (150 ms),
resolvable fundamental (at least four periods in a 1024–2048 sample
Hann window), and pitch no higher than MIDI 88 are considered. A fresh
higher attack (at least five semitones away, within 70 ms of release)
or a separate note sustaining across release is required. Isolated
decays are not automatically lengthened. Three pre-release windows
establish amplitude and phase continuity; forward windows advance by
220 samples (~10 ms). A sustained-overlap-only candidate uses stricter
relative amplitude limits than a fresh-attack candidate.

Stop at weak fundamental energy, a new amplitude rise, phase/frequency
discontinuity, interfering fundamental/partials of other admitted notes
(including earlier restored lower notes), or a rise in a previously
resolvable partial. Partial vetoes are disabled when that partial becomes
confounded. Require at least 60 ms of additional supported duration;
never exceed the next detected same-pitch attack, source bounds, or
two seconds of extension. Only releases can change. Fully supported
window centres, not extrapolated tails, determine the endpoint; acoustic
release remains approximate. The manual gate anchors the amplitude floor.
Per-clip lookup and work budgets leave unprocessed notes unchanged.
Diagnostics use stage sustain: no_polyphonic_context, anchor_interference,
weak_or_unstable_anchor, retained, extended, work_budget; retained and
extended include stop reason and proposed endpoint. Early duration,
range and hard-limit ineligibility is not logged.

Focused Java 21 synthetic regression passed using minimal decoder,
settings and diagnostics interfaces. Development-set replay of the exact
refiner on the nine saved ACC5a Guitar 127.7 ms outputs and reference WAVs
(SciPy resampling, not Composer's integrated resampler) extended one
arpeggio note (MIDI 48, release 15.392 s) by 1908 samples (~86.5 ms).
At 125 ms attack tolerance, 360 detections, 283 matched attacks and 183
matched releases remained unchanged (79.94% attack F1, 51.69% combined
F1). This is not a measured F1 improvement. The replay logged 184
decisions: 117 no polyphonic context, 37 anchor interference, 23 weak or
unstable anchor, six retained and one extended. Most substantially early
matched releases in these references already have a following same-pitch
fragment, so they are not appropriate for independent extension. The
remaining fragmentation needs further merging or re-articulation work;
do not tune release extension to cross those boundaries. Pitch bends and
residual acoustic decay are not equivalent to MIDI note-offs. Integrated
Maven/ONNX execution and held-out accuracy remain pending.


## ACC5c — neural-assisted bidirectional note segmentation

The existing read-only cached note-activation and raw onset matrices are
passed to the new postprocessor; no second ONNX invocation, new model,
or persistent tensor export. Diagnostics report separate raw and inferred
onset maxima in a +/-75 ms window around decoded candidates and admitted
post-ACC5b attacks. The inferred value reproduces the globally normalized
positive two-frame activation rise; these local maxima do not identify
which individual decoder decision caused an attack. Missing matrices
(model-free legacy callers) retain ACC5b output.

Two additional in-dialog modes and CLI names:
* NEURAL_MERGES (neural_merges, ACC5c.2): cumulative after RESTORED_SUSTAIN.
  Revisit neighboring same-pitch fragments (gap <=45 ms, overlap <=20 ms).
  Require raw onset <=.25 and local minimum note activation >=.25 at the
  suspected false attack, plus a decoded attack of another pitch at
  least five semitones away within 60 ms with raw onset >=.45.
  Five pitch-adaptive waveform windows must support energy and phase
  continuity, without an independently measurable partial re-attack.
  Reject conflicting fundamentals or harmonics through harmonic eight.
  Preserve first attack/velocity and last existing release. Unlike ACC5a,
  another-pitch context is not restricted to a fresh higher attack.
* NEURAL_SEGMENTATION (neural_segmentation, ACC5c.3): cumulative after
  NEURAL_MERGES. Test internal same-pitch raw onset peaks >=.65, with
  post-onset note activation >=.35. Require a resolvable fundamental,
  pre-existing energy and a >=1.7x post-attack energy rise of at least
  half the manual gate, with >=65% persistence in the next window.
  No deep silence valley required. Reject pitch/harmonic interference.
  Both resulting segments must meet max(90 ms, requested minimum
  duration) and have sufficient waveform context. Split at the existing
  neural frame-time convention; pitch/velocity and outer bounds unchanged.

Both new passes initially apply only to polyphonic Guitar/General.
All older modes retained. Work and scan caps leave remaining candidates
unchanged. Candidate diagnostics: onset_evidence, neural_merge,
neural_split; evidence includes raw and inferred onset, activation,
interfering context, waveform continuity/attack and decision reasons.
No claim that raw onset is ground truth or a calibrated probability.
New splitting can only subdivide already detected notes, not recover a
missing pitch. ACC5a remains cumulative and is not retroactively vetoed;
ACC5c.3 can restore an internal attack when independently corroborated.

The corpus runner now automatically compares fourteen modes. Compare
RESTORED_SUSTAIN -> NEURAL_MERGES -> NEURAL_SEGMENTATION with identical
settings and fixed reference alignment. Focused synthetic Java 21
regression passed against minimal supporting interfaces. Full Maven
and integrated model/reference benchmark remain pending: old note and
diagnostic CSVs do not contain raw onset matrices. No measured corpus
accuracy improvement is claimed for this phase.

## ACC6 — Guitar and General attack recovery

The three new choices in Translate are cumulative. Start with
`NEURAL_SEGMENTATION` (ACC5c.3) and compare each row with the preceding
mode using the same audio, settings and reference alignment. The new
passes run only for polyphonic Guitar and General. Other profiles and
monophonic translation retain the ACC5c.3 result. The default selection,
live recording and LOTRO duration rules are unchanged.

| Mode and CLI name | Added processing | Diagnostic stages |
| --- | --- | --- |
| ACC6a `continuity_merges` | Recheck weak same-pitch boundaries without requiring a second pitch to start. | `continuity_merge` |
| ACC6b `short_transitions` | Recover brief pitch steps connected to retained notes. | `short_transition` |
| ACC6c `repeat_timing` | Move repeat boundaries and recover missed strikes from pitch-specific waveform rises. | `repeat_timing`, `repeat_split` |

**ACC6a.** The boundary must have at most 10 ms of gap or overlap,
a raw onset of at most 0.22 and minimum frame activation of at least
0.55 within 75 ms on either side. The ACC5c fundamental energy, phase,
interference and partial re-attack checks still apply. A merge keeps
the first attack and velocity and the last release.

**ACC6b.** The requested minimum still governs the primary decode. A
second pass reuses the frame and onset matrices without another ONNX
inference. It considers events of 2 to 12 frames that fall below the
primary decoder's length cutoff. They need mean activation at least
the larger of 0.40 and the selected amplitude, a peak of at least
0.55, two dominant frames, and a measurable fundamental close to the
predicted pitch. The pass rejects existing same-pitch events and
unresolved harmonic interference.

An anchor must be within 50 ms with at most one frame of overlap.
The pitch can move one or two semitones, or up to five for a strong
attack and high activation. A run can extend from either end by steps
of one or two semitones in the same direction, up to eight additions
per chain. Isolated short detections cannot start a chain. Recovered
notes retain their decoder timing and **can be shorter than 60 ms**.
Review these notes before LOTRO export. No minimum-length padding,
grid snapping or global offset is applied.

**ACC6c.** Search up to 70 ms on either side of a nearby same-pitch
repeat. Overlapping Hann windows track the fundamental. Require a
rapid level rise, persistent post-attack energy, compatible frequency
and neural pitch support. Leave adjustments under 5 ms alone. Moving
a shared boundary also moves the preceding release. A separate release
is preserved unless the new attack would overlap it. An internal split
requires a stronger rise and pitch activation on both sides of the edge.
It can succeed without a strong raw onset or a silent valley. Retimed
notes and both children of a split must meet the larger of 90 ms and
the requested minimum. Interference and exhausted analysis budgets
leave unsupported changes unapplied.

### Comparing the guitar reference set

At ACC6 the corpus runner included 17 modes. With nine successful recordings
it wrote 153 results. Use a new output directory on each run. For example,
from the project root on Linux, set REFS to the directory with the WAVs
and the reference manifest before running the following commands.

```sh
mvn clean test package
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchCorpusBenchmark \
  "$REFS" "corpus-acc6-guitar-127" guitar \
  --references "$REFS/acc4-references.tsv" --minimum-ms 127.7 \
  --amplitude 0.50 --diagnostics
```

With references, both `reference-scores.csv` and `reference-aggregate.csv`
append `attack_mean_signed_ms`, `attack_early`, `attack_exact` and
`attack_late`. Signed error is detected start minus aligned reference
start. Negative means early and positive means late. Aggregates weight
each matched note equally. A tolerance with no matches has a blank mean.
Compare the signed mean with `attack_mae_ms` because opposite errors
can cancel. `reference-matched-125ms.csv` gives the two start times
and signed error for each pair under the same 125 ms matching rule
used by the unmatched report. All tolerances keep their existing
one-to-one matching and fixed reference offsets.

Check extras and misses on the ringing arpeggios and muted notes,
then check short-note recall on slides and 25/50/75 ms matches on
repeated notes. Compare release error as well when boundaries move.
The previous CSV exports lack PCM and neural matrices, so these
experiments need a fresh run to establish their effect on accuracy.

## ACC7 benchmark

ACC7 adds three cumulative translation modes and a separate reference
diagnostic. The comparison starts from ACC6b (`SHORT_TRANSITIONS`).
ACC6c remains available as the unrestricted repeat comparison. Each run
reuses the secondary decoder output for short transitions. No additional
model inference or launch flags are required for the new stages.

| Stage | CLI mode | What to compare |
| --- | --- | --- |
| ACC7a | `rapid_repeats` | Same-pitch corrections within 300 ms between original attacks. Similar competing peaks leave the original boundary in place. Sustains longer than 600 ms are excluded from internal repeat splitting. |
| ACC7b | `context_transitions` | Reconsiders short decoder events with a strong onset and a retained note on each side. Allows a step between pitches or a supported excursion back to the starting pitch. |
| ACC7c | `pitch_trajectories` | Follows an ascending or descending contour between nearby retained notes. Each new pitch needs at least two measured frames and independent waveform support. |

ACC7b and ACC7c apply only to polyphonic Guitar and General, as does ACC7a.
They check for competing pitches and harmonic interference. If a measured
transition overlaps an anchor, only its adjacent boundary can be shortened.
The algorithm preserves the outer edges, pitches and velocities of the
anchors. It never fills an unobserved step by interpolation. Inspect
`repeat_timing`, `repeat_split`, `context_transition` and `pitch_trajectory`
in the diagnostic output. Earlier stages are still logged independently.

The ACC7 run covered 20 modes and 180 translations for nine recordings.
For the current comparison command, see the [ACC8 benchmark](#acc8-benchmark).

### ACC7d alignment diagnostics

Use `reference-scores.csv` and `reference-aggregate.csv` for the primary
fixed-offset scores. The original matched and unmatched reports also keep
their fixed alignment. The additional reports run whenever a reference
manifest is supplied.

- `reference-alignment.csv` reports median signed attack error, median
  absolute deviation (MAD) and population standard deviation in ms per
  recording and mode, using the original 125 ms matches. Positive is late.
- `reference-adjusted-scores.csv` rescans all tolerances after subtracting
  one common correction from detected starts and ends for the recording.
  The correction is the ACC6b median signed error for that take. With fewer
  than five ACC6b matches it is zero and the status is `insufficient_matches`.
- `reference-adjusted-aggregate.csv` summarizes those diagnostic scores
  across the same groups as the primary aggregate.

The estimated correction uses the reference being scored. It can help
distinguish consistent offsets from variable timing errors. It cannot
establish hardware latency or independently verify an accuracy gain.
No correction is applied to translated notes, playback, or source files.

## ACC8 benchmark

The three additional modes build on ACC7c. They reuse the existing
analysis and only affect polyphonic Guitar and General. The latest
menu entry runs ACC8c. The intermediate names below are available to
`BasicPitchBenchmark` and the corpus runner.

| Stage | CLI mode | Behavior |
| --- | --- | --- |
| ACC8a | `ringing_strings` | Fit a candidate together with one separable harmonic of a sustained lower note. Test a temporary signal with only the competing component removed. Reject unresolved coincidences. |
| ACC8b | `bend_guard` | For a one-semitone excursion between anchors of the same pitch, require a waveform RMS rise of at least 1.45×. A soft hammer-on can also fail this test. |
| ACC8c | `local_steps` | When a complete contour cannot be followed, consider a measured step lasting 2–8 consecutive frames. Require movement in the same direction on both sides and independent waveform support. |

### Run the nine-take comparison

From the repository root on Linux, set `REFS` to a local directory
containing only the nine [reference WAV/MIDI pairs](Audio-to-MIDI-Roadmap.md#guitar-reference-pairs)
and a copy of [acc4-references.tsv](acc4-references.tsv). MIDI paths
are relative to the manifest. The [recording inventory](Audio-to-MIDI-Recordings.tsv)
is for verifying WAV identity and cannot be used as a reference manifest.
Choose a fresh output directory. The following command runs all 23
ONNX modes and produces 207 translations when all nine takes succeed.

```sh
mvn clean test package
CP="target/classes:target/test-classes:target/lib/onnxruntime.jar"
java -cp "$CP" com.digero.maestro.guitar.BasicPitchCorpusBenchmark \
  "$REFS" "corpus-acc8-guitar-127" guitar \
  --references "$REFS/acc4-references.tsv" --minimum-ms 127.7 \
  --amplitude 0.50 --diagnostics
```

Check the reported source hashes, profile, model and reference counts
before comparing stages. At 125 ms the supplied ACC8 run matched 300 of
348 notes with 76 extras and 48 misses. See the [fixed results](Audio-to-MIDI-Roadmap.md#fixed-results)
for earlier modes, strict tolerances and release errors. The [ACC7d reports](#acc7d-alignment-diagnostics)
remain diagnostic. ACC9 is still in planning.
