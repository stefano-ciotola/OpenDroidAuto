#include "channel/av/SpeechAudioServiceChannel.hpp"
#include "service/SpeechAudioService.h"

namespace service
{

SpeechAudioService::SpeechAudioService(aasdk::io::ioService& ioService, aasdk::messenger::IMessenger::Pointer messenger, projection::IAudioOutput::Pointer audioOutput, IServiceEventHandler::Pointer serviceEventHandler)
        : AudioService(ioService, std::make_shared<aasdk::channel::av::SpeechAudioServiceChannel>(strand_, std::move(messenger)), std::move(audioOutput), std::move(serviceEventHandler))
{
}

void SpeechAudioService::start() {
    AudioService::start();
    std::lock_guard<std::mutex> lock(hintMutex_);
    acceptHints_ = true;
}

void SpeechAudioService::stop() {
    {
        std::lock_guard<std::mutex> lock(hintMutex_);
        acceptHints_ = false;
    }
    AudioService::stop();
}

void SpeechAudioService::voiceSession(bool active) {
    std::lock_guard<std::mutex> lock(hintMutex_);
    if (acceptHints_) audioOutput_->voiceSession(active);
}

SpeechAudioService::~SpeechAudioService(){
    if (Log::isVerbose()) Log_v("destructor");
    channel_.reset();
}

}