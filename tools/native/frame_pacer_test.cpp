// c++ -std=c++14 -Iomxvideocodec/src/main/cpp/libomxvideocodec-jni tools/native/frame_pacer_test.cpp -o /tmp/frame_pacer_test && /tmp/frame_pacer_test
#include "FramePacer.h"
#include <initializer_list>
#include <cassert>
#include <cmath>
#include <cstdio>

int main() {
    FramePacer pacer;
    const int64_t frame = 33333;
    for (int i = 1; i <= 300; ++i) {
        const auto now = frame * i;
        assert(pacer.waitUs(now, now) == 0);
        pacer.shown(now, now);
    }
    assert(pacer.waitUs(0, frame * 300 + 5000) == 0);
    assert(pacer.waitUs(frame * 300, frame * 300 + 5000) == 0);
    assert(pacer.waitUs(frame * 299, frame * 300 + 5000) == 0);
    assert(pacer.waitUs(frame * 301, frame * 300 + 5000) == 10000);
    assert(pacer.waitUs(frame * 301, frame * 300 + 40000) == 0);
    assert(pacer.waitUs(frame * 302, frame * 300 + 12000) == 0);
    pacer.shown(frame * 301, frame * 300 + 95000);
    assert(pacer.waitUs(frame * 302, frame * 300 + 96000) == 0);
    for (int period : {16667, 50000, 66667, 200000}) {
        FramePacer slow;
        for (int i = 1; i < 80; ++i) {
            assert(slow.waitUs(i * period, i * period + (i % 2) * 9000) == 0);
            slow.shown(i * period, i * period + (i % 2) * 9000);
        }
    }

    // At 30 Hz, inject deterministic arrival jitter (0..15 ms), without
    // assuming the source itself can be sped up. Compare interval errors.
    FramePacer live;
    double raw = 0, paced = 0, added = 0;
    int64_t lastReady = 0, lastShown = 0;
    uint32_t random = 1234;
    for (int i = 1; i <= 3000; ++i) {
        random = 1664525u * random + 1013904223u;
        const int64_t pts = i * frame;
        const int64_t ready = pts + random % 15001;
        const int64_t wait = live.waitUs(pts, ready);
        assert(wait >= 0 && wait <= FramePacer::kMaxWaitUs);
        const int64_t shown = ready + wait;
        assert(shown > lastShown);
        if (i > 1) {
            raw += std::abs(ready - lastReady - frame);
            paced += std::abs(shown - lastShown - frame);
        }
        live.shown(pts, shown);
        lastShown = shown;
        lastReady = ready;
        added += wait;
    }
    printf("30 Hz simulation, 3000 frames, mean absolute interval error %.2f -> %.2f ms, added wait %.2f ms\n",
           raw / 2999000, paced / 2999000, added / 3000000);
    assert(paced < 0.75 * raw);
    assert(added < 5000 * 3000);
}
