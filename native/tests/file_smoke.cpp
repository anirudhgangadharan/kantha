#include "file_inference.h"

#include <cstdint>
#include <fstream>
#include <iostream>
#include <vector>

int main(int argc, char** argv) {
    if (argc != 4) {
        std::cerr << "Usage: file_smoke model.tzf vad.onnx audio.pcm (mono, 16 kHz, signed LE PCM16)\n";
        return 2;
    }
    std::ifstream input(argv[3], std::ios::binary);
    if (!input) return 2;
    std::vector<float> samples;
    char bytes[2];
    while (input.read(bytes, sizeof(bytes))) {
        if (samples.size() >= kMaxAudioSamples) return 2;
        const auto low = static_cast<std::uint8_t>(bytes[0]);
        const auto high = static_cast<std::uint8_t>(bytes[1]);
        const auto sample = static_cast<std::int16_t>(low | (high << 8));
        samples.push_back(sample / 32768.0f);
    }
    if (!input.eof() || input.gcount() != 0) return 2;
    std::string batches;
    std::string error;
    if (!transcribe_file(argv[1], argv[2], samples.data(), samples.size(), batches, error)) {
        std::cerr << error << '\n';
        return 1;
    }
    std::cout << batches << '\n';
}
