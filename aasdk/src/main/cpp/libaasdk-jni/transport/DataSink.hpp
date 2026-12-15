/*
*  This file is part of aasdk library project.
*  Copyright (C) 2018 f1x.studio (Michal Szwaj)
*
*  aasdk is free software: you can redistribute it and/or modify
*  it under the terms of the GNU General Public License as published by
*  the Free Software Foundation; either version 3 of the License, or
*  (at your option) any later version.

*  aasdk is distributed in the hope that it will be useful,
*  but WITHOUT ANY WARRANTY; without even the implied warranty of
*  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
*  GNU General Public License for more details.
*
*  You should have received a copy of the GNU General Public License
*  along with aasdk. If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <common/Data.hpp>



namespace aasdk
{
namespace transport
{

/**
 * The bytes read from USB, waiting for the messenger to take them.
 *
 * Every USB read lands here: fill() lends cChunkSize bytes for one transfer,
 * commit() keeps what it wrote, consume() hands out frame headers, sizes and
 * payloads in order. Between fill() and commit() nothing else touches the
 * buffer (Transport fills only while a receive waits and consumes only after
 * the transfer completed), so the lent pointer stays valid.
 *
 * It used to be a boost::circular_buffer: each fill() resized it by 16 KB,
 * zero-filling the chunk byte by byte, and each consume() copied byte by byte
 * through wrapping iterators. That cost 12-30 us a transfer on a desktop CPU
 * whatever its size (the zero fill dominates), about 70-180 times this flat
 * buffer (tools/native/datasink_test.sh --bench). The unread bytes now sit
 * in one vector between begin_ and end_: fill() does not initialise the
 * chunk, consume() is one memcpy, and the vector is compacted only when the
 * tail runs short.
 */
class DataSink
{
public:
    DataSink();

    common::DataBuffer fill();
    void commit(common::Data::size_type size);

    common::Data::size_type getAvailableSize();
    common::Data consume(common::Data::size_type size);

    static constexpr common::Data::size_type cChunkSize = 16384;

private:
    common::Data data_;
    common::Data::size_type begin_ = 0;
    common::Data::size_type end_ = 0;
};

}
}
