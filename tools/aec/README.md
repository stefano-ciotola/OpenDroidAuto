# Trying the echo canceller without the car

The echo canceller (`common/src/main/cpp/aec`, `EchoCanceller.java`; Impostazioni > Prove, enabled on Honda) was written before it could be tried in the car. These tools make up what the car
might send and run the real code over it. **Nothing here was measured in the car**: the delays,
the echo's loudness, the noise and the room are guesses, swept over a range.

| Tool | What it runs | What it tells |
| --- | --- | --- |
| `honda_sim.py make / score` with `tools/native/aec_sim.c` | the C core alone, on files | how much echo is left and what happens to the driver's voice, per scenario |
| `call_sim.sh` (`CallSim.java`) | the app's `EchoCanceller` and the JNI library, built for the PC | the two threads, their jitter, an AudioTrack that starts late and plays sooner after it ran empty |
| `tools/native/aec_test.sh` | the C core on signals it makes itself, with the sanitizers | the gate in CI |

```
python3 tools/aec/honda_sim.py make /tmp/run --scenario typical --seed 1
cc -O2 -DHAVE_CONFIG_H -Icommon/src/main/cpp/aec -Icommon/src/main/cpp/aec/speexdsp \
   tools/native/aec_sim.c common/src/main/cpp/aec/aec.c common/src/main/cpp/aec/speexdsp/*.c -lm -o /tmp/aec_sim
/tmp/aec_sim /tmp/run/mic.raw /tmp/run/ref.raw /tmp/run/out.raw 6 -v
python3 tools/aec/honda_sim.py score /tmp/run
CLASSES=<compiled app classes> tools/aec/call_sim.sh /tmp/run stall
```

## What came out (17 December, three made-up calls per scenario, medians)

Echo taken out where only the far end talks, by time since the call began; the driver's voice
is what is left of it while both talk (0 dB: untouched).

| Scenario | Delay, true → found | Echo 0-3 s | 3-8 s | after 8 s | Driver's voice |
| --- | --- | --- | --- | --- | --- |
| typical (echo as loud as the voice, some noise) | 380 → 379-382 ms | 0 dB | 15 dB | 34 dB | -0.6 dB |
| loud echo, speaker pushed | 420 → 420-423 ms | 0 dB | 12 dB | 22 dB | -1.1 dB |
| motorway (voice only 6 dB over the noise) | 300 → 297-303 ms | 0 dB | 17 dB | 40 dB | -0.6 dB |
| short delay | 70 → 70-71 ms | 1 dB | 33 dB | 32 dB | -0.5 dB |
| long delay | 700 → 698-702 ms | 0 dB | 21 dB | 36 dB | -0.5 dB |
| playback moves at 30 s (390 → 170 ms) | found again, once | 0 dB | 18 dB | 15 dB | -0.5 dB |
| nothing played (Siri listening) | none, as it should | - | - | - | -0.1 dB |
| the speakers play something JazzPlay did not | none kept | 0 dB | 0 dB | 0 dB | -0.4 dB |
| steady music with a beat | none: the delay cannot be told | 2 dB | 3 dB | 2 dB | -0.8 dB |

What to read in it:

- A call's first two or three seconds are not cancelled: the delay has to be found (twice, 0.5 s
  apart, before it is believed) and the filter has to learn the car. From the second call on
  the delay of the one before is tried first, and the echo drops in the first second.
- After the playback moves (an underrun) the echo is back for two or three seconds.
- With nothing to cancel, the microphone is left alone.
- It costs about 0.5% of one core of the PC it was tried on; on the head unit's Cortex-A9 a
  few per cent is the guess. If it ever took more than 60% of real time for three seconds in a
  row, the app turns it off for that call and says so in the statistics.

What only the car can tell: the real delay and how often it moves, how loud and how distorted
the echo is, whether the two microphone channels differ, and the processor's real load. The
Audio statistics have a line for it (`mic-aec ...`, see `EchoCanceller.Session.describe`).

## Quiet microphone and simultaneous speech

Run `bash tools/native/aec_test.sh --matrix` for 72 synthetic 40-second calls.
The sweep combines delays of 70, 190, 380 and 700 ms, two signal-to-noise
ratios (6 and 18 dB), three capture levels and three random seeds. It applies
the same 12 dB gain as the Honda preset before Speex. The regular CI test
runs one of these cases.

The test measures output power relative to microphone power while only
the far end speaks. During simultaneous speech it compares the component
correlated with the driver's original signal, accounting for the 10 ms
preprocessor delay. Both measurements use seconds 10–40, after adaptation.
These results cannot establish which route the hardware will open or how
the real speakers and microphone sound.
