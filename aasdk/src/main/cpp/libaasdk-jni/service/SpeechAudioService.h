#pragma once

#include "messenger/IMessenger.hpp"
#include "AudioService.hpp"
#include <mutex>

namespace service
{

    class SpeechAudioService: public AudioService
    {
    public:
        SpeechAudioService(aasdk::io::ioService& ioService, aasdk::messenger::IMessenger::Pointer messenger, projection::IAudioOutput::Pointer audioOutput, IServiceEventHandler::Pointer serviceEventHandler);
        ~SpeechAudioService();
        void start() override;
        void stop() override;
        void voiceSession(bool active) override;
        void audioFocusHint(int request, int response) override;
        bool allowAudioRefresh(int request) override;
    private:
        // Control and speech use separate strands. Stop must fence hints
        // before the Java owner deletes its JNI audio output.
        std::mutex hintMutex_;
        bool acceptHints_ = false;
    };

}