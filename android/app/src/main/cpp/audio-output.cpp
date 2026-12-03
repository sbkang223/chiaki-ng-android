// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "audio-output.h"

#include "circular-buf.hpp"

#include <chiaki/log.h>
#include <chiaki/thread.h>

#include <oboe/Oboe.h>

#include <atomic>
#include <memory>
#include <mutex>
#include <thread>

#define BUFFER_CHUNK_SIZE 1024
#define BUFFER_CHUNKS_COUNT 32

using AudioBuffer = CircularBuffer<BUFFER_CHUNKS_COUNT, BUFFER_CHUNK_SIZE>;

struct AudioOutput;

/**
 * Oboe may still run its callbacks (also the error callback, on its own thread) while the AudioOutput is being
 * freed. The callback therefore only holds a weak reference and gives up if the AudioOutput is already gone.
 */
class AudioOutputCallback: public oboe::AudioStreamCallback
{
private:
	std::weak_ptr<AudioOutput> audio_output;

public:
	explicit AudioOutputCallback(std::weak_ptr<AudioOutput> audio_output) : audio_output(std::move(audio_output)) {}
	oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) override;
	void onErrorBeforeClose(oboe::AudioStream *stream, oboe::Result error) override;
	void onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error) override;
};

struct AudioOutput
{
	ChiakiLog *log;
	std::shared_ptr<AudioOutputCallback> stream_callback;
	AudioBuffer buf;
	std::mutex stream_mutex; // protects stream; never held while a stream is destroyed
	oboe::ManagedStream stream;
	std::atomic<bool> closing { false };
	uint32_t channels = 0;
	uint32_t rate = 0;
};

static bool audio_output_open_stream(const std::shared_ptr<AudioOutput> &ao)
{
	if(ao->closing)
		return false;

	oboe::AudioStreamBuilder builder;
	builder.setPerformanceMode(oboe::PerformanceMode::LowLatency)
		->setSharingMode(oboe::SharingMode::Exclusive)
		->setFormat(oboe::AudioFormat::I16)
		->setChannelCount(ao->channels)
		->setSampleRate(ao->rate)
		->setDataCallback(ao->stream_callback)
		->setErrorCallback(ao->stream_callback);

	oboe::ManagedStream new_stream;
	auto result = builder.openManagedStream(new_stream);
	if(result != oboe::Result::OK || !new_stream)
	{
		CHIAKI_LOGE(ao->log, "Audio Output failed to open Oboe stream: %s", oboe::convertToText(result));
		return false;
	}
	CHIAKI_LOGI(ao->log, "Audio Output opened Oboe stream");

	result = new_stream->start();
	if(result != oboe::Result::OK)
	{
		CHIAKI_LOGE(ao->log, "Audio Output failed to start Oboe stream: %s", oboe::convertToText(result));
		return false;
	}
	CHIAKI_LOGI(ao->log, "Audio Output started Oboe stream");

	oboe::ManagedStream old_stream;
	{
		std::lock_guard<std::mutex> lock(ao->stream_mutex);
		if(ao->closing)
			old_stream = std::move(new_stream); // freed in the meantime, drop what we just opened
		else
		{
			old_stream = std::move(ao->stream);
			ao->stream = std::move(new_stream);
		}
	}
	// destroyed here, outside the lock
	return true;
}

extern "C" void *android_chiaki_audio_output_new(ChiakiLog *log)
{
	auto ao = std::make_shared<AudioOutput>();
	ao->log = log;
	ao->stream_callback = std::make_shared<AudioOutputCallback>(ao);
	return new std::shared_ptr<AudioOutput>(std::move(ao));
}

extern "C" void android_chiaki_audio_output_free(void *audio_output)
{
	if(!audio_output)
		return;
	auto handle = reinterpret_cast<std::shared_ptr<AudioOutput> *>(audio_output);
	std::shared_ptr<AudioOutput> ao = *handle;
	delete handle;

	oboe::ManagedStream old_stream;
	{
		std::lock_guard<std::mutex> lock(ao->stream_mutex);
		ao->closing = true;
		old_stream = std::move(ao->stream);
	}
	old_stream.reset(); // closes the stream outside the lock; callbacks that are still running keep `ao` alive
}

extern "C" void android_chiaki_audio_output_settings(uint32_t channels, uint32_t rate, void *audio_output)
{
	auto ao = *reinterpret_cast<std::shared_ptr<AudioOutput> *>(audio_output);
	ao->channels = channels;
	ao->rate = rate;
	audio_output_open_stream(ao);
}

extern "C" void android_chiaki_audio_output_frame(int16_t *buf, size_t samples_count, void *audio_output)
{
	auto &ao = *reinterpret_cast<std::shared_ptr<AudioOutput> *>(audio_output);

	if(ao->closing)
		return;
	size_t buf_size = samples_count * sizeof(int16_t);
	size_t pushed = ao->buf.Push(reinterpret_cast<uint8_t *>(buf), buf_size);
	if(pushed < buf_size)
		CHIAKI_LOGW(ao->log, "Audio Output Buffer Overflow!");
}

oboe::DataCallbackResult AudioOutputCallback::onAudioReady(oboe::AudioStream *stream, void *audio_data, int32_t num_frames)
{
	auto ao = audio_output.lock();
	if(!ao)
		return oboe::DataCallbackResult::Stop;

	if(stream->getFormat() != oboe::AudioFormat::I16)
	{
		CHIAKI_LOGE(ao->log, "Oboe stream has invalid format in callback");
		return oboe::DataCallbackResult::Stop;
	}

	int32_t bytes_per_frame = stream->getBytesPerFrame();
	size_t buf_size_requested = static_cast<size_t>(bytes_per_frame * num_frames);
	auto buf = reinterpret_cast<uint8_t *>(audio_data);

	size_t buf_size_delivered = ao->buf.Pop(buf, buf_size_requested);

	if(buf_size_delivered < buf_size_requested)
	{
		CHIAKI_LOGV(ao->log, "Audio Output Buffer Underflow!");
		memset(buf + buf_size_delivered, 0, buf_size_requested - buf_size_delivered);
	}

	return oboe::DataCallbackResult::Continue;
}

void AudioOutputCallback::onErrorBeforeClose(oboe::AudioStream *stream, oboe::Result error)
{
	if(auto ao = audio_output.lock())
		CHIAKI_LOGE(ao->log, "Oboe reported error before close: %s", oboe::convertToText(error));
}

void AudioOutputCallback::onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error)
{
	auto ao = audio_output.lock();
	if(!ao)
		return;
	CHIAKI_LOGE(ao->log, "Oboe reported error after close: %s", oboe::convertToText(error));
	// e.g. headphone/bluetooth route change: reopen on the default device. This runs on a separate thread so the
	// stream that reported the error is never destroyed from within its own error callback.
	if(error == oboe::Result::ErrorDisconnected && !ao->closing)
	{
		CHIAKI_LOGI(ao->log, "Audio Output reopening Oboe stream after disconnect");
		std::weak_ptr<AudioOutput> weak = ao;
		std::thread([weak]() {
			if(auto ao = weak.lock())
				audio_output_open_stream(ao);
		}).detach();
	}
}
