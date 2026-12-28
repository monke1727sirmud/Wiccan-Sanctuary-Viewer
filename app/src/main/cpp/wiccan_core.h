#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

namespace wiccan {

// Version string of the native core, shown on the Status tab.
std::string coreVersion();

// Lightweight GLSL ES source sanity check (not a full compiler):
// requires a #version directive, a main() function, and balanced braces.
// Returns "ok" or a short reason the check failed.
std::string checkShaderSource(const std::string& source);

// LLUDP zerocoding, used by the protocol layer on device.
// Encode replaces each run of zero bytes (max 255) with 0x00
// followed by the run length. Decode is bounds-checked and
// returns std::nullopt on malformed input (truncated run,
// zero-length run, or an implausibly large expansion).
std::vector<std::uint8_t> zerocodeEncode(const std::vector<std::uint8_t>& data);
std::optional<std::vector<std::uint8_t>> zerocodeDecode(
    const std::vector<std::uint8_t>& data);

}  // namespace wiccan
