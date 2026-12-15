// Host test and benchmark for aasdk's DataSink, the buffer every USB read
// goes through. Built and run by datasink_test.sh (CI runs it with the unit
// tests); "--bench" also times it against the boost::circular_buffer version
// it replaced.
#include <boost/circular_buffer.hpp>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <random>
#include <vector>

#include <error/Error.hpp>
#include <transport/DataSink.hpp>

using aasdk::common::Data;
using aasdk::common::DataBuffer;
using aasdk::transport::DataSink;

namespace {

int failures = 0;

#define CHECK(cond)                                                                  \
    do {                                                                             \
        if (!(cond)) {                                                               \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #cond); \
            ++failures;                                                              \
        }                                                                            \
    } while (0)

// The receive loop of Transport::distributeReceivedData over a byte stream
// that "USB" delivers in transfers of the given sizes: consume() what the
// messenger asks for (frame header, size, payload) while it is there, fill()
// and commit() a transfer when it is not.
void replay(const std::vector<uint8_t>& stream, const std::vector<size_t>& asks,
            const std::vector<size_t>& transfers) {
    DataSink sink;
    std::deque<uint8_t> model;
    size_t delivered = 0;
    size_t consumed = 0;
    size_t transfer = 0;
    for (size_t ask : asks) {
        while (sink.getAvailableSize() < ask) {
            CHECK(transfer < transfers.size());
            if (transfer >= transfers.size()) {
                return;
            }
            const size_t size = transfers[transfer++];
            DataBuffer buffer = sink.fill();
            CHECK(buffer.data != nullptr);
            CHECK(buffer.size == DataSink::cChunkSize);
            CHECK(size <= buffer.size);
            // The transfer may write the whole chunk; only size bytes count.
            std::memset(buffer.data, 0xA5, buffer.size);
            std::memcpy(buffer.data, stream.data() + delivered, size);
            sink.commit(size);
            model.insert(model.end(), stream.begin() + delivered, stream.begin() + delivered + size);
            delivered += size;
            CHECK(sink.getAvailableSize() == model.size());
        }
        const Data data = sink.consume(ask);
        CHECK(data.size() == ask);
        CHECK(std::equal(data.begin(), data.end(), stream.begin() + consumed));
        for (size_t i = 0; i < ask; ++i) {
            model.pop_front();
        }
        consumed += ask;
        CHECK(sink.getAvailableSize() == model.size());
    }
}

// An Android Auto-like stream: 2-byte header, 2-byte size, payload; most
// payloads up to 16 KB, now and then a large one (the size field allows
// 64 KB). USB cuts it anywhere, at most a chunk per transfer.
void randomStreams() {
    std::mt19937 random(12345);
    for (int round = 0; round < 300; ++round) {
        std::vector<size_t> asks;
        size_t total = 0;
        const int frames = 1 + static_cast<int>(random() % 200);
        for (int f = 0; f < frames; ++f) {
            const size_t payload = random() % 20 == 0 ? 1 + random() % 65535
                                                      : 1 + random() % DataSink::cChunkSize;
            asks.push_back(2);
            asks.push_back(2);
            asks.push_back(payload);
            total += 4 + payload;
        }
        std::vector<uint8_t> stream(total);
        for (auto& b : stream) {
            b = static_cast<uint8_t>(random());
        }
        std::vector<size_t> transfers;
        for (size_t left = total; left > 0;) {
            const size_t pick = random() % 4 == 0 ? DataSink::cChunkSize : 1 + random() % DataSink::cChunkSize;
            const size_t size = std::min(left, pick);
            transfers.push_back(size);
            left -= size;
        }
        replay(stream, asks, transfers);
    }
}

void limits() {
    DataSink sink;
    CHECK(sink.getAvailableSize() == 0);
    DataBuffer buffer = sink.fill();
    bool threw = false;
    try {
        sink.commit(DataSink::cChunkSize + 1);
    } catch (const aasdk::error::Error&) {
        threw = true;
    }
    CHECK(threw);
    sink.commit(DataSink::cChunkSize);  // a full chunk is fine
    CHECK(sink.getAvailableSize() == DataSink::cChunkSize);
    threw = false;
    try {
        sink.consume(DataSink::cChunkSize + 1);
    } catch (const aasdk::error::Error&) {
        threw = true;
    }
    CHECK(threw);
    CHECK(sink.getAvailableSize() == DataSink::cChunkSize);
    CHECK(sink.consume(0).empty());
    CHECK(sink.consume(DataSink::cChunkSize).size() == DataSink::cChunkSize);
    CHECK(sink.getAvailableSize() == 0);
    (void)buffer;
}

// What DataSink was until December 2026, for the benchmark.
class CircularSink {
public:
    CircularSink() : data_(aasdk::common::cStaticDataSize) {}
    DataBuffer fill() {
        const auto offset = data_.size();
        data_.resize(data_.size() + DataSink::cChunkSize);
        auto ptr = data_.is_linearized() ? &data_[offset] : data_.linearize() + offset;
        return DataBuffer(ptr, DataSink::cChunkSize);
    }
    void commit(size_t size) { data_.erase_end(DataSink::cChunkSize - size); }
    size_t getAvailableSize() { return data_.size(); }
    Data consume(size_t size) {
        Data data(size, 0);
        std::copy(data_.begin(), data_.begin() + size, data.begin());
        data_.erase_begin(size);
        return data;
    }
private:
    boost::circular_buffer<Data::value_type> data_;
};

volatile uint64_t sinkHole;

template <class Sink>
double timeTransfers(const std::vector<size_t>& transfers, int rounds, const uint8_t* source) {
    Sink sink;
    uint64_t check = 0;
    const auto start = std::chrono::steady_clock::now();
    for (int r = 0; r < rounds; ++r) {
        for (size_t size : transfers) {
            DataBuffer buffer = sink.fill();
            std::memcpy(buffer.data, source, size);
            sink.commit(size);
            const Data header = sink.consume(2);
            const Data length = sink.consume(2);
            const Data payload = sink.consume(size - 4);
            check += header[0] + length[1] + payload[payload.size() / 2];
        }
    }
    const auto end = std::chrono::steady_clock::now();
    sinkHole = check;
    return std::chrono::duration<double, std::micro>(end - start).count()
           / (static_cast<double>(rounds) * transfers.size());
}

void bench() {
    std::vector<uint8_t> source(DataSink::cChunkSize);
    for (size_t i = 0; i < source.size(); ++i) {
        source[i] = static_cast<uint8_t>(i * 31 + 7);
    }
    struct Case {
        const char* name;
        std::vector<size_t> transfers;
    };
    const Case cases[] = {
        {"video, 16 KB transfers", {16384, 16384, 16384, 9000}},
        {"audio, 2-4 KB packets", {2052, 4100, 2052, 4100}},
        {"control and acks, 64 B", {64, 40, 120, 64}},
    };
    std::printf("per USB transfer (fill, commit, header + size + payload):\n");
    for (const Case& c : cases) {
        timeTransfers<CircularSink>(c.transfers, 500, source.data());
        timeTransfers<DataSink>(c.transfers, 500, source.data());
        const double before = timeTransfers<CircularSink>(c.transfers, 20000, source.data());
        const double after = timeTransfers<DataSink>(c.transfers, 20000, source.data());
        std::printf("  %-24s circular_buffer %7.2f us | flat %6.2f us | x%.0f\n", c.name, before, after,
                    before / after);
    }
}

} // namespace

int main(int argc, char** argv) {
    limits();
    randomStreams();
    if (failures > 0) {
        std::fprintf(stderr, "DataSink: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("DataSink: all checks passed\n");
    if (argc > 1 && std::strcmp(argv[1], "--bench") == 0) {
        bench();
    }
    return 0;
}
