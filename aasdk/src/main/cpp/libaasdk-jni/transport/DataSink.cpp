#include <cstring>
#include <transport/DataSink.hpp>
#include <error/Error.hpp>

namespace aasdk
{
namespace transport
{

DataSink::DataSink()
    : data_(2 * cChunkSize)
{
}

common::DataBuffer DataSink::fill()
{
    if(data_.size() - end_ < cChunkSize)
    {
        // Move the unread bytes (at most a frame in progress) to the front.
        const auto unread = end_ - begin_;
        if(begin_ > 0)
        {
            std::memmove(data_.data(), data_.data() + begin_, unread);
            begin_ = 0;
            end_ = unread;
        }
        if(data_.size() - end_ < cChunkSize)
        {
            data_.resize(end_ + cChunkSize);
        }
    }

    return common::DataBuffer(data_.data() + end_, cChunkSize);
}

void DataSink::commit(common::Data::size_type size)
{
    if(size > cChunkSize || size > data_.size() - end_)
    {
        throw error::Error(error::ErrorCode::DATA_SINK_COMMIT_OVERFLOW);
    }

    end_ += size;
}

common::Data::size_type DataSink::getAvailableSize()
{
    return end_ - begin_;
}

common::Data DataSink::consume(common::Data::size_type size)
{
    if(size > end_ - begin_)
    {
        throw error::Error(error::ErrorCode::DATA_SINK_CONSUME_UNDERFLOW);
    }

    const auto* from = data_.data() + begin_;
    common::Data data(from, from + size);
    begin_ += size;
    if(begin_ == end_)
    {
        // Empty: the next transfer starts at the front, no compaction needed.
        begin_ = 0;
        end_ = 0;
    }

    return data;
}

}
}
