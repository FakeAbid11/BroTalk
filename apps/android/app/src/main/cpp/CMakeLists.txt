cmake_minimum_required(VERSION 3.22.1)
project(brotalk_noise LANGUAGES C)

set(RNNOISE_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../../../packages/audio/rnnoise")
add_library(brotalk_noise SHARED
    rnnoise_jni.c
    "${RNNOISE_ROOT}/src/denoise.c"
    "${RNNOISE_ROOT}/src/rnn.c"
    "${RNNOISE_ROOT}/src/rnn_data.c"
    "${RNNOISE_ROOT}/src/pitch.c"
    "${RNNOISE_ROOT}/src/kiss_fft.c"
    "${RNNOISE_ROOT}/src/celt_lpc.c")
target_include_directories(brotalk_noise PRIVATE "${RNNOISE_ROOT}/include" "${RNNOISE_ROOT}/src")
target_compile_definitions(brotalk_noise PRIVATE RNNOISE_BUILD)
target_compile_options(brotalk_noise PRIVATE -O2 -fvisibility=hidden)
target_link_options(brotalk_noise PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(brotalk_noise PRIVATE m)
