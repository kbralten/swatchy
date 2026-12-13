#pragma once

#include "colorimetry.hpp"
#include <array>
#include <cstdint>

namespace patchy {

struct CalibrationProfile {
    std::array<float, 3> whiteBalance = {1.0f, 1.0f, 1.0f};
    std::array<float, 256> toneLut{};
    std::array<float, 9> ccm = {1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f};
    CardLayout layout = CardLayout::STANDARD;

    float meanDeltaEBefore = 0.0f;
    float maxDeltaEBefore = 0.0f;
    float meanDeltaEAfter = 0.0f;
    float maxDeltaEAfter = 0.0f;
    float meanDeltaEMatrixOnly = 0.0f;
    float maxDeltaEMatrixOnly = 0.0f;
};

// Stage 3A: Weighted neutral white balance gains
std::array<double, 3> computeNeutralWhiteBalance(
    const std::array<Vec3, 24>& sampledSrgb,
    CardLayout layout
);

// Stage 3B: Fritsch-Carlson PCHIP 256-entry neutral tone LUT
std::array<double, 256> buildToneLut(
    const std::array<Vec3, 24>& sampledSrgb,
    const std::array<double, 3>& wb,
    CardLayout layout
);

double sampleToneLut(const std::array<double, 256>& lut, double x);

// Stage 3 + diagnostics
CalibrationProfile solveCalibrationProfile(
    const std::array<Vec3, 24>& sampledSrgb,
    CardLayout layout
);

// Stage 4 CPU pixel correction (RGBA8888)
void correctRgbaBuffer(
    const uint8_t* srcRgba,
    uint8_t* dstRgba,
    int pixelCount,
    const CalibrationProfile& profile,
    bool applyToneCurve,
    float strength
);

// FR-1.4: 20%/20% Rec.709 luma-trimmed mean and pooled RGB stdDev
struct ReticleAggregate {
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
    float stdDev = 0.0f;
};

ReticleAggregate aggregateReticleRgba(const uint8_t* rgba, int pixelCount);

} // namespace patchy
