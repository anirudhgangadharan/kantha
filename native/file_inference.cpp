#include "file_inference.h"
#include "tinyasr.h"

#include <algorithm>
#include <array>
#include <memory>

bool transcribe_file(const char* model_path, const char* vad_path, const float* samples,
                     std::size_t count, std::string& batches, std::string& error) {
    if (tinyasr_version() != kTinyAsrApi) {
        error = "Incompatible TinyASR runtime.";
        return false;
    }
    if (count == 0 || count > kMaxAudioSamples) {
        error = "Choose an audio clip between 1 sample and 5 minutes.";
        return false;
    }

    std::array<char, 512> detail{};
    std::unique_ptr<tinyasr_models, decltype(&tinyasr_free)> model(
        tinyasr_load_file(model_path, vad_path, detail.data(), detail.size()), tinyasr_free);
    if (!model) {
        error = detail.data();
        return false;
    }
    std::unique_ptr<tinyasr_file, decltype(&tinyasr_file_free)> file(
        tinyasr_file_new(model.get(), "en", 4, detail.data(), detail.size()), tinyasr_file_free);
    if (!file) {
        error = detail.data();
        return false;
    }

    batches = "[";
    const auto drain = [&] {
        while (const char* next = tinyasr_file_next(file.get())) {
            if (batches.size() > 1) batches += ',';
            batches += next;
        }
    };
    constexpr std::size_t chunk_samples = kSampleRate;
    for (std::size_t offset = 0; offset < count; offset += chunk_samples) {
        tinyasr_file_push(file.get(), samples + offset, std::min(chunk_samples, count - offset));
        drain();
    }
    tinyasr_file_finish(file.get());
    drain();
    batches += ']';
    return true;
}
