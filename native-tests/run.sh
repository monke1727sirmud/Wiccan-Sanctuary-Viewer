#!/bin/sh
# Builds and runs the native core host test with zero warnings allowed.
set -eu
cd "$(dirname "$0")/.."
CXX="${CXX:-clang++}"
if ! command -v "$CXX" >/dev/null 2>&1; then
    CXX="clang -x c++"
fi
# shellcheck disable=SC2086
$CXX -std=c++17 -Wall -Wextra -Werror \
    native-tests/wiccan_core_test.cpp \
    app/src/main/cpp/wiccan_core.cpp \
    -o native-tests/wiccan_core_test -lstdc++
./native-tests/wiccan_core_test .
