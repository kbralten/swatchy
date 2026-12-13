cmake_minimum_required(VERSION 3.22.1)
project(patchy_calibration LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(patchy_calibration SHARED
    colorimetry.cpp
    homography.cpp
    detector.cpp
    sampler.cpp
    solver.cpp
    jni_bridge.cpp
)

target_compile_options(patchy_calibration PRIVATE
    -O2
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(patchy_calibration PRIVATE
    "-Wl,-z,max-page-size=16384"
)

find_library(log-lib log)

target_link_libraries(patchy_calibration
    ${log-lib}
)
