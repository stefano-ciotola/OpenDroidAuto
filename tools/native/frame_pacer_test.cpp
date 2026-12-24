// c++ -std=c++14 -pthread -Iomxvideocodec/src/main/cpp/libomxvideocodec-jni tools/native/frame_pacer_test.cpp -o /tmp/frame_pacer_test && /tmp/frame_pacer_test
#include "FramePacer.h"
#include "FrameIntervals.h"
#include "FrameWake.h"
#include "H264NalParser.h"
#include <thread>
#include <initializer_list>
#include <cassert>
#include <cmath>
#include <cstdio>

static void testWake(bool stop) {
    using Clock = FrameWake::Clock;
    FrameWake wake;
    std::mutex mutex;
    std::unique_lock<std::mutex> lock(mutex);
    wake.arrived(100);
    // The producer cannot acquire the source mutex until waitUntil releases it.
    std::thread producer([&] {
        std::lock_guard<std::mutex> guard(mutex);
        if (stop) wake.stop();
        else wake.arrived(200);
    });
    assert(wake.waitUntil(lock, 100, Clock::now() + std::chrono::seconds(2)));
    lock.unlock();
    producer.join();
    lock.lock();
    assert(wake.waitUntil(lock, 100, Clock::now()));
    if (stop) {
        wake.arrived(200);
        assert(wake.waitUntil(lock, 200, Clock::now()));
    } else {
        // With no new picture, the normal deadline still applies.
        assert(!wake.waitUntil(lock, 200, Clock::now() + std::chrono::milliseconds(1)));
    }
}

static void testPictureTypes() {
    const uint8_t config[] = {0,0,1,0x67,0x42,0,0,1,0x68,0x21};
    const uint8_t frame[] = {0,0,0,1,0x67,0x42,0,0,1,0x65,0x80};
    const uint8_t delta[] = {0,0,1,0x41,0x80};
    auto sps = h264::inspectNalUnits(config, sizeof(config));
    assert(sps.hasSps && sps.hasCodecConfig && !sps.hasSlice);
    auto idr = h264::inspectNalUnits(frame, sizeof(frame));
    assert(idr.hasSps && idr.hasIdr && idr.hasSlice);
    auto p = h264::inspectNalUnits(delta, sizeof(delta));
    assert(!p.hasSps && !p.hasIdr && p.hasSlice);
}

static void testMotionReport() {
    FrameIntervals w;
    w.record(0, 33333, 33000);
    w.record(33333, 33333, 100000);
    w.record(33333, 233333, 200000);
    w.record(233333, 33333, 33000);
    assert(!w.count && !w.worst);
    w.record(33333, 66666, 120000);
    for (int i = 1; i < 100; ++i) {
        w.record(33333, 66666, i < 94 ? 33000 : (i < 99 ? 45000 : 55000));
    }
    w.sort();
    assert(w.count == 100 && w.late == 2 && w.worst == 120000);
    assert(w.percentile(50) == 33000 && w.percentile(95) == 45000);
    assert(w.percentile(99) == 55000 && w.percentile(100) == 120000);
    for (int i = 0; i < 200; ++i) w.record(33333, 66666, 150000);
    assert(w.count == FrameIntervals::capacity && w.worst == 150000);
}

static void testAlternatingSender() {
    FramePacer live;
    int64_t previous = 0, added = 0, raw = 0, paced = 0;
    int64_t pts = 100000;
    for (int i = 0; i < 3000; ++i) {
        int64_t delta = i % 2 ? 28000 : 38666;
        pts += delta;
        int64_t wait = live.waitUs(pts, pts);
        assert(wait >= 0 && wait <= FramePacer::kMaxWaitUs);
        if (previous) {
            raw += std::abs(delta - 33333);
            paced += std::abs(pts + wait - previous - 33333);
        }
        added += wait;
        previous = pts + wait;
        live.shown(pts, previous);
    }
    printf("Alternating PTS, mean absolute interval error %.2f -> %.2f ms, added wait %.2f ms\n",
           raw / 2999000.0, paced / 2999000.0, added / 3000000.0);
    assert(paced < raw / 3 && added <= 2000 * 3000);
    FramePacer steady;
    for (int i = 1; i <= 200; ++i) {
        assert(steady.waitUs(i * 28000, i * 28000) == 0);
        steady.shown(i * 28000, i * 28000);
    }
}

int main() {
    testMotionReport();
    testAlternatingSender();
    testPictureTypes();
    testWake(false);
    testWake(true);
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
