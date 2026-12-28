// Host test for the native core logic (same source the APK ships).
// Build and run: native-tests/run.sh
#include <cstdio>
#include <cstdint>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include "../app/src/main/cpp/wiccan_core.h"

namespace {

int failures = 0;
int checks = 0;

void expectEqual(const std::string& label, const std::string& actual,
                 const std::string& expected) {
    ++checks;
    if (actual != expected) {
        ++failures;
        std::printf("FAIL %s: got \"%s\", expected \"%s\"\n", label.c_str(), actual.c_str(),
                    expected.c_str());
    } else {
        std::printf("ok   %s\n", label.c_str());
    }
}

void expectTrue(const std::string& label, bool condition) {
    ++checks;
    if (!condition) {
        ++failures;
        std::printf("FAIL %s\n", label.c_str());
    } else {
        std::printf("ok   %s\n", label.c_str());
    }
}

std::string readFile(const std::string& path) {
    std::ifstream in(path);
    std::ostringstream buffer;
    buffer << in.rdbuf();
    return buffer.str();
}

}  // namespace

int main(int argc, char** argv) {
    const std::string root = argc > 1 ? argv[1] : ".";

    expectEqual("core version", wiccan::coreVersion(), "wiccan-core 0.5.1");
    expectEqual("empty shader rejected", wiccan::checkShaderSource(""),
                "empty shader source");
    expectEqual("missing version rejected",
                wiccan::checkShaderSource("void main() {}"),
                "missing #version directive");
    expectEqual("missing main rejected",
                wiccan::checkShaderSource("#version 300 es\n"),
                "missing main function");
    expectEqual("unbalanced braces rejected",
                wiccan::checkShaderSource("#version 300 es\nvoid main() {\n"),
                "unbalanced braces");
    expectEqual("minimal shader accepted",
                wiccan::checkShaderSource("#version 300 es\nvoid main() {}\n"), "ok");
    expectEqual(
        "bundled vertex shader accepted",
        wiccan::checkShaderSource(
            readFile(root + "/app/src/main/assets/shaders/sanctuary_glow.vert")),
        "ok");
    expectEqual(
        "bundled fragment shader accepted",
        wiccan::checkShaderSource(
            readFile(root + "/app/src/main/assets/shaders/sanctuary_glow.frag")),
        "ok");

    // Zerocoding: the protocol layer's native codec.
    const std::vector<std::uint8_t> data = {1, 0, 0, 0, 2, 0, 3};
    const auto encoded = wiccan::zerocodeEncode(data);
    expectTrue("zerocode encode shape",
               encoded == std::vector<std::uint8_t>({1, 0, 3, 2, 0, 1, 3}));
    const auto decoded = wiccan::zerocodeDecode(encoded);
    expectTrue("zerocode roundtrip", decoded.has_value() && *decoded == data);
    expectTrue("zerocode truncated rejected",
               !wiccan::zerocodeDecode({1, 0}).has_value());
    expectTrue("zerocode zero run rejected",
               !wiccan::zerocodeDecode({0, 0}).has_value());
    const std::vector<std::uint8_t> zeros(600, 0);
    const auto zerosRoundtrip = wiccan::zerocodeDecode(wiccan::zerocodeEncode(zeros));
    expectTrue("zerocode long run roundtrip",
               zerosRoundtrip.has_value() && *zerosRoundtrip == zeros);
    expectTrue("zerocode empty roundtrip",
               wiccan::zerocodeDecode(wiccan::zerocodeEncode({})).has_value());
    expectTrue("zerocode encode empty is empty",
               wiccan::zerocodeEncode({}).empty());
    const std::vector<std::uint8_t> smallZeros = {0, 0, 0};
    const auto smallZerosRoundtrip =
        wiccan::zerocodeDecode(wiccan::zerocodeEncode(smallZeros));
    expectTrue("zerocode all-zero roundtrip",
               smallZerosRoundtrip.has_value() &&
                   *smallZerosRoundtrip == smallZeros);
    expectTrue("zerocode lone marker rejected",
               !wiccan::zerocodeDecode({0}).has_value());
    // A run claiming more than the 1 MiB cap is rejected, not
    // allocated: 5000 max runs would decode past the cap.
    std::vector<std::uint8_t> oversize;
    for (int i = 0; i < 5000; ++i) {
        oversize.push_back(0);
        oversize.push_back(255);
    }
    expectTrue("zerocode oversize rejected",
               !wiccan::zerocodeDecode(oversize).has_value());

    std::printf("%d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
