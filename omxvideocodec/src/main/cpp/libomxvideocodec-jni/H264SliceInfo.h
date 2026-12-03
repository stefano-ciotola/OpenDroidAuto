#pragma once

#include "SpsPatcher.h"

#include <cstddef>
#include <cstdint>

namespace h264 {

// The QP of a slice, read from its header (H.264 7.3.3) with the parameter
// sets seen before it: SliceQPY = 26 + pic_init_qp_minus26 + slice_qp_delta.
// Changes the encoder makes per macroblock are not seen. As a rule of thumb
// below 28 the picture is clean, above 36 blocky, 45-51 very poor.
class SliceQpReader {
public:
    enum Kind { kIntra = 0, kPredicted = 1, kBidirectional = 2 };

    struct Slice {
        Kind kind = kIntra;
        int qp = 0;
    };

    // One NAL unit from its header byte (no start code). SPS and PPS are
    // remembered; for a slice whose header can be read, fills *slice and
    // returns true.
    bool onNal(const uint8_t* nal, std::size_t size, Slice* slice);

    // The NAL units of an Annex B buffer up to its first slice: one sample
    // per picture. Returns whether that slice could be read.
    bool onAccessUnit(const uint8_t* data, std::size_t size, Slice* slice);

private:
    struct Pps {
        bool valid = false;
        int spsId = 0;
        bool cabac = false;
        bool bottomFieldPicOrderPresent = false;
        int numRefIdxL0Default = 1;
        int numRefIdxL1Default = 1;
        bool weightedPred = false;
        int weightedBipredIdc = 0;
        int picInitQp = 26;
        bool redundantPicCntPresent = false;
    };

    void parsePps(const uint8_t* nal, std::size_t size);
    bool parseSlice(const uint8_t* nal, std::size_t size, Slice* slice) const;

    SpsInfo sps_[32];
    bool spsValid_[32] = {};
    Pps pps_[256];
};

} // namespace h264
