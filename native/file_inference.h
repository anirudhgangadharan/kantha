#pragma once

#include <cstddef>
#include <string>

constexpr unsigned kTinyAsrApi = 10;
constexpr int kSampleRate = 16000;
constexpr int kMaxAudioSamples = 5 * 60 * kSampleRate;

// Returns TinyASR word events as an array of batches, or an error message.
bool transcribe_file(const char* model_path, const char* vad_path, const float* samples,
                     std::size_t count, std::string& batches, std::string& error);
