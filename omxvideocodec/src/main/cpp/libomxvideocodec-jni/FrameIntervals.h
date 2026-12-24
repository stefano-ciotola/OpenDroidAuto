#pragma once

#include <algorithm>
#include <cstdint>

// Debug reports cover about two seconds. Include only consecutive pictures
// whose source timestamps indicate live 30 Hz motion. A static map can pause
// for seconds. A real submission stall during motion must still be counted.
struct FrameIntervals {
    static constexpr unsigned capacity = 128;
    int64_t micros[capacity] = {};
    unsigned count = 0;
    unsigned late = 0;
    int64_t worst = 0;

    void record(int64_t previousPts, int64_t pts, int64_t gapUs) {
        if (previousPts <= 0 || pts <= previousPts || gapUs <= 0) return;
        const int64_t delta = pts - previousPts;
        if (delta < 27000 || delta > 40000) return;
        worst = std::max(worst, gapUs);
        if (gapUs > 50000) ++late;
        if (count < capacity) micros[count++] = gapUs;
    }

    // Sort only the report thread's snapshot, never the decoder's window.
    void sort() { std::sort(micros, micros + count); }

    int64_t percentile(unsigned p) const {
        return count && p && p <= 100 ? micros[(count * p - 1) / 100] : 0;
    }
};
