#pragma once

#include "colorimetry.hpp"
#include "homography.hpp"
#include <array>
#include <cstdint>

namespace patchy {

struct DisambiguationResult {
    bool detected = false;
    float confidence = 0.0f;
    CardLayout layout = CardLayout::STANDARD;
    std::array<Point2d, 4> corners{}; // Normalized [TL, TR, BR, BL]
    std::array<Vec3, 24> sampledSrgb{};
    double bestCost = 1e9;
};

void samplePatches(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& normCorners,
    std::array<Vec3, 24>& outSampledSrgb,
    std::array<double, 24>& outStdDev
);

DisambiguationResult disambiguateAndScore(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& rawCorners,
    CardLayout preferredLayout,
    bool forceDetected = false
);

} // namespace patchy
