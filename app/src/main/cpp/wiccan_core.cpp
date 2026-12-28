#include "wiccan_core.h"

namespace wiccan {

std::string coreVersion() {
    return "wiccan-core 0.5.1";
}

std::string checkShaderSource(const std::string& source) {
    if (source.empty()) {
        return "empty shader source";
    }
    if (source.find("#version") == std::string::npos) {
        return "missing #version directive";
    }
    if (source.find("void main") == std::string::npos) {
        return "missing main function";
    }
    int depth = 0;
    for (char c : source) {
        if (c == '{') {
            ++depth;
        } else if (c == '}') {
            --depth;
            if (depth < 0) {
                return "unbalanced braces";
            }
        }
    }
    if (depth != 0) {
        return "unbalanced braces";
    }
    return "ok";
}

std::vector<std::uint8_t> zerocodeEncode(const std::vector<std::uint8_t>& data) {
    std::vector<std::uint8_t> out;
    out.reserve(data.size());
    std::size_t i = 0;
    while (i < data.size()) {
        if (data[i] == 0) {
            std::size_t run = 0;
            while (i + run < data.size() && data[i + run] == 0 && run < 255) {
                ++run;
            }
            out.push_back(0);
            out.push_back(static_cast<std::uint8_t>(run));
            i += run;
        } else {
            out.push_back(data[i]);
            ++i;
        }
    }
    return out;
}

std::optional<std::vector<std::uint8_t>> zerocodeDecode(
    const std::vector<std::uint8_t>& data) {
    std::vector<std::uint8_t> out;
    out.reserve(data.size() * 2);
    std::size_t i = 0;
    while (i < data.size()) {
        if (data[i] == 0) {
            if (i + 1 >= data.size()) {
                return std::nullopt;
            }
            const std::size_t run = data[i + 1];
            if (run == 0 || out.size() + run > 1024 * 1024) {
                return std::nullopt;
            }
            out.resize(out.size() + run, 0);
            i += 2;
        } else {
            out.push_back(data[i]);
            ++i;
        }
    }
    return out;
}

}  // namespace wiccan
