#pragma once

#include "colorimetry.hpp"
#include "homography.hpp"
#include "solver.hpp"
#include <array>
#include <cstdint>
#include <vector>

namespace patchy {

struct DetectAndSolveOutput {
    bool detected = false;
    float confidence = 0.0f;
    CardLayout layout = CardLayout::STANDARD;
    std::array<Point2d, 4> corners = {
        Point2d{0.2, 0.25}, Point2d{0.8, 0.25}, Point2d{0.8, 0.75}, Point2d{0.2, 0.75}
    };
    std::array<Vec3, 24> sampledSrgb{};
    bool hasProfile = false;
    CalibrationProfile profile{};
};

// Rotates RGBA8888 clockwise by 0, 90, 180, or 270 degrees to make image upright.
void rotateRgbaClockwise(
    const uint8_t* srcRgba,
    int srcW,
    int srcH,
    int rotationDegrees,
    std::vector<uint8_t>& outRgba,
    int& outW,
    int& outH
);

// Runs Stage 1 -> Stage 2 -> Stage 3 on an already upright RGBA8888 image.
DetectAndSolveOutput detectAndSolveUpright(
    const uint8_t* rgba,
    int width,
    int height,
    CardLayout preferredLayout
);

// Runs Stage 2 (disambiguateAndScore with forceDetected=true) -> Stage 3 using user-supplied normalized corners.
DetectAndSolveOutput solveWithManualCornersUpright(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& normCorners,
    CardLayout preferredLayout
);

} // namespace patchy
