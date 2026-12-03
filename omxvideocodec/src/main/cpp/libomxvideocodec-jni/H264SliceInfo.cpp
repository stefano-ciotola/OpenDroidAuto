#include "H264SliceInfo.h"

#include <algorithm>

namespace h264 {
namespace {

// The RBSP of a NAL payload (after its header byte) without the emulation
// prevention bytes, up to kMaxBytes: more than any slice header needs.
class RbspReader {
public:
    static constexpr std::size_t kMaxBytes = 1024;

    RbspReader(const uint8_t* payload, std::size_t size) {
        int zeros = 0;
        for (std::size_t i = 0; i < size && length_ < kMaxBytes; ++i) {
            const uint8_t byte = payload[i];
            if (zeros >= 2 && byte == 3) {
                zeros = 0;
                continue;
            }
            zeros = byte == 0 ? zeros + 1 : 0;
            data_[length_++] = byte;
        }
    }

    uint32_t bit() {
        if (position_ >= length_ * 8) {
            ok_ = false;
            return 0;
        }
        const uint32_t value = (data_[position_ >> 3] >> (7 - (position_ & 7))) & 1u;
        ++position_;
        return value;
    }

    uint32_t bits(int count) {
        uint32_t value = 0;
        for (int i = 0; i < count; ++i) {
            value = (value << 1) | bit();
        }
        return value;
    }

    uint32_t ue() {
        int leadingZeros = 0;
        while (bit() == 0) {
            if (!ok_ || ++leadingZeros > 31) {
                ok_ = false;
                return 0;
            }
        }
        return leadingZeros == 0 ? 0 : ((1u << leadingZeros) - 1u) + bits(leadingZeros);
    }

    int32_t se() {
        const uint32_t k = ue();
        return (k & 1u) ? static_cast<int32_t>((k + 1) / 2) : -static_cast<int32_t>(k / 2);
    }

    bool ok() const { return ok_; }

private:
    uint8_t data_[kMaxBytes];
    std::size_t length_ = 0;
    std::size_t position_ = 0;
    bool ok_ = true;
};

std::size_t findStartCode(const uint8_t* data, std::size_t size, std::size_t from) {
    for (std::size_t i = from; i + 2 < size; ++i) {
        if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {
            return i;
        }
    }
    return size;
}

constexpr int kNalSlice = 1;
constexpr int kNalIdr = 5;
constexpr int kNalSps = 7;
constexpr int kNalPps = 8;
constexpr int kMaxLoop = 64;

} // namespace

bool SliceQpReader::onNal(const uint8_t* nal, std::size_t size, Slice* slice) {
    if (nal == nullptr || size < 2 || (nal[0] & 0x80) != 0) {
        return false;
    }
    const int type = nal[0] & 0x1f;
    if (type == kNalSps) {
        SpsInfo info;
        if (parseSps(nal, size, &info) && info.spsId >= 0 && info.spsId < 32) {
            sps_[info.spsId] = info;
            spsValid_[info.spsId] = true;
        }
        return false;
    }
    if (type == kNalPps) {
        parsePps(nal, size);
        return false;
    }
    if ((type == kNalSlice || type == kNalIdr) && slice != nullptr) {
        return parseSlice(nal, size, slice);
    }
    return false;
}

bool SliceQpReader::onAccessUnit(const uint8_t* data, std::size_t size, Slice* slice) {
    if (data == nullptr) {
        return false;
    }
    std::size_t at = findStartCode(data, size, 0);
    while (at + 3 < size) {
        const std::size_t nal = at + 3;
        const int type = data[nal] & 0x1f;
        if (type == kNalSlice || type == kNalIdr) {
            // Only the header is read: no need to find where the slice ends.
            return onNal(data + nal, std::min<std::size_t>(size - nal, RbspReader::kMaxBytes + 64), slice);
        }
        const std::size_t next = findStartCode(data, size, nal);
        onNal(data + nal, next - nal, nullptr);
        at = next;
    }
    return false;
}

// 7.3.2.1: the fields before the ones the slice header does not need.
void SliceQpReader::parsePps(const uint8_t* nal, std::size_t size) {
    RbspReader r(nal + 1, size - 1);
    const uint32_t ppsId = r.ue();
    const uint32_t spsId = r.ue();
    if (!r.ok() || ppsId > 255 || spsId > 31) {
        return;
    }
    pps_[ppsId].valid = false;
    Pps pps;
    pps.spsId = static_cast<int>(spsId);
    pps.cabac = r.bit() != 0;
    pps.bottomFieldPicOrderPresent = r.bit() != 0;
    const uint32_t sliceGroupsMinus1 = r.ue();
    if (sliceGroupsMinus1 > 7) {
        return;
    }
    if (sliceGroupsMinus1 > 0) { // slice groups (FMO, Baseline only)
        const uint32_t mapType = r.ue();
        if (mapType == 0) {
            for (uint32_t i = 0; i <= sliceGroupsMinus1; ++i) {
                r.ue(); // run_length_minus1
            }
        } else if (mapType == 2) {
            for (uint32_t i = 0; i < sliceGroupsMinus1; ++i) {
                r.ue(); // top_left
                r.ue(); // bottom_right
            }
        } else if (mapType >= 3 && mapType <= 5) {
            r.bit(); // slice_group_change_direction_flag
            r.ue();  // slice_group_change_rate_minus1
        } else if (mapType == 6) {
            const uint32_t mapUnits = r.ue() + 1; // pic_size_in_map_units_minus1
            int idBits = 0;
            while ((1u << idBits) < sliceGroupsMinus1 + 1) {
                ++idBits;
            }
            for (uint32_t i = 0; i < mapUnits && r.ok(); ++i) {
                r.bits(idBits); // slice_group_id
            }
        } else if (mapType != 1) {
            return;
        }
    }
    const uint32_t l0 = r.ue();
    const uint32_t l1 = r.ue();
    pps.weightedPred = r.bit() != 0;
    pps.weightedBipredIdc = static_cast<int>(r.bits(2));
    const int32_t initQpMinus26 = r.se();
    r.se();  // pic_init_qs_minus26
    r.se();  // chroma_qp_index_offset
    r.bit(); // deblocking_filter_control_present_flag
    r.bit(); // constrained_intra_pred_flag
    pps.redundantPicCntPresent = r.bit() != 0;
    if (!r.ok() || l0 > 31 || l1 > 31 || pps.weightedBipredIdc > 2 || initQpMinus26 < -26 || initQpMinus26 > 25) {
        return;
    }
    pps.numRefIdxL0Default = static_cast<int>(l0) + 1;
    pps.numRefIdxL1Default = static_cast<int>(l1) + 1;
    pps.picInitQp = 26 + initQpMinus26;
    pps.valid = true;
    pps_[ppsId] = pps;
}

// 7.3.3 up to slice_qp_delta.
bool SliceQpReader::parseSlice(const uint8_t* nal, std::size_t size, Slice* slice) const {
    const bool idr = (nal[0] & 0x1f) == kNalIdr;
    const int nalRefIdc = (nal[0] >> 5) & 3;
    RbspReader r(nal + 1, size - 1);
    r.ue(); // first_mb_in_slice
    const uint32_t sliceType = r.ue();
    const uint32_t ppsId = r.ue();
    if (!r.ok() || sliceType > 9 || ppsId > 255 || !pps_[ppsId].valid || !spsValid_[pps_[ppsId].spsId]) {
        return false;
    }
    const Pps& pps = pps_[ppsId];
    const SpsInfo& sps = sps_[pps.spsId];
    const int type = static_cast<int>(sliceType % 5); // 0 P, 1 B, 2 I, 3 SP, 4 SI
    const bool b = type == 1;
    const bool p = type == 0 || type == 3;

    if (sps.separateColourPlane) {
        r.bits(2); // colour_plane_id
    }
    r.bits(sps.log2MaxFrameNum); // frame_num
    bool fieldPic = false;
    if (!sps.frameMbsOnly) {
        fieldPic = r.bit() != 0;
        if (fieldPic) {
            r.bit(); // bottom_field_flag
        }
    }
    if (idr) {
        r.ue(); // idr_pic_id
    }
    if (sps.pocType == 0) {
        r.bits(sps.log2MaxPocLsb); // pic_order_cnt_lsb
        if (pps.bottomFieldPicOrderPresent && !fieldPic) {
            r.se(); // delta_pic_order_cnt_bottom
        }
    } else if (sps.pocType == 1 && !sps.deltaPicOrderAlwaysZero) {
        r.se(); // delta_pic_order_cnt[0]
        if (pps.bottomFieldPicOrderPresent && !fieldPic) {
            r.se(); // delta_pic_order_cnt[1]
        }
    }
    if (pps.redundantPicCntPresent) {
        r.ue(); // redundant_pic_cnt
    }
    if (b) {
        r.bit(); // direct_spatial_mv_pred_flag
    }
    int refs[2] = {pps.numRefIdxL0Default, pps.numRefIdxL1Default};
    if ((p || b) && r.bit()) { // num_ref_idx_active_override_flag
        refs[0] = static_cast<int>(r.ue()) + 1;
        if (b) {
            refs[1] = static_cast<int>(r.ue()) + 1;
        }
    }
    if (!r.ok() || refs[0] > 32 || refs[1] > 32) {
        return false;
    }
    const int lists = b ? 2 : (p ? 1 : 0);
    for (int list = 0; list < lists; ++list) { // ref_pic_list_modification
        if (r.bit()) {
            for (int i = 0;; ++i) {
                const uint32_t idc = r.ue(); // modification_of_pic_nums_idc
                if (idc == 3) {
                    break;
                }
                if (idc > 3 || i > kMaxLoop || !r.ok()) {
                    return false;
                }
                r.ue(); // abs_diff_pic_num_minus1 or long_term_pic_num
            }
        }
    }
    if ((pps.weightedPred && p) || (pps.weightedBipredIdc == 1 && b)) { // pred_weight_table
        r.ue(); // luma_log2_weight_denom
        if (sps.chromaArrayType != 0) {
            r.ue(); // chroma_log2_weight_denom
        }
        for (int list = 0; list < lists; ++list) {
            for (int i = 0; i < refs[list] && r.ok(); ++i) {
                if (r.bit()) { // luma_weight_flag
                    r.se();
                    r.se();
                }
                if (sps.chromaArrayType != 0 && r.bit()) { // chroma_weight_flag
                    for (int j = 0; j < 4; ++j) {
                        r.se();
                    }
                }
            }
        }
    }
    if (nalRefIdc != 0) { // dec_ref_pic_marking
        if (idr) {
            r.bit(); // no_output_of_prior_pics_flag
            r.bit(); // long_term_reference_flag
        } else if (r.bit()) { // adaptive_ref_pic_marking_mode_flag
            for (int i = 0;; ++i) {
                const uint32_t mmco = r.ue();
                if (mmco == 0) {
                    break;
                }
                if (mmco > 6 || i > kMaxLoop || !r.ok()) {
                    return false;
                }
                if (mmco == 1 || mmco == 3) {
                    r.ue(); // difference_of_pic_nums_minus1
                }
                if (mmco == 2) {
                    r.ue(); // long_term_pic_num
                }
                if (mmco == 3 || mmco == 6) {
                    r.ue(); // long_term_frame_idx
                }
                if (mmco == 4) {
                    r.ue(); // max_long_term_frame_idx_plus1
                }
            }
        }
    }
    if (pps.cabac && type != 2 && type != 4) {
        r.ue(); // cabac_init_idc
    }
    const int qp = pps.picInitQp + r.se(); // slice_qp_delta
    if (!r.ok() || qp < 0 || qp > 51) {
        return false;
    }
    slice->kind = (type == 2 || type == 4) ? kIntra : (b ? kBidirectional : kPredicted);
    slice->qp = qp;
    return true;
}

} // namespace h264
