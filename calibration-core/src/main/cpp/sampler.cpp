#include "sampler.hpp"
#include "solver.hpp"

#include <algorithm>
#include <cmath>
#include <vector>

namespace patchy {

namespace {

inline double signedArea2x(const std::array<Point2d, 4>& c) {
    return (c[1].x - c[0].x) * (c[2].y - c[0].y) - (c[1].y - c[0].y) * (c[2].x - c[0].x);
}

void bilinearSampleRgb(
    const uint8_t* rgba,
    int width,
    int height,
    double px,
    double py,
    double& outR,
    double& outG,
    double& outB
) {
    const double cx = std::clamp(px, 0.0, static_cast<double>(width) - 1.001);
    const double cy = std::clamp(py, 0.0, static_cast<double>(height) - 1.001);

    const int x0 = static_cast<int>(std::floor(cx));
    const int y0 = static_cast<int>(std::floor(cy));
    const int x1 = std::min(width - 1, x0 + 1);
    const int y1 = std::min(height - 1, y0 + 1);

    const double fx = cx - x0;
    const double fy = cy - y0;

    const int i00 = (y0 * width + x0) * 4;
    const int i10 = (y0 * width + x1) * 4;
    const int i01 = (y1 * width + x0) * 4;
    const int i11 = (y1 * width + x1) * 4;

    const double w00 = (1.0 - fx) * (1.0 - fy);
    const double w10 = fx * (1.0 - fy);
    const double w01 = (1.0 - fx) * fy;
    const double w11 = fx * fy;

    outR = rgba[i00 + 0] * w00 + rgba[i10 + 0] * w10 + rgba[i01 + 0] * w01 + rgba[i11 + 0] * w11;
    outG = rgba[i00 + 1] * w00 + rgba[i10 + 1] * w10 + rgba[i01 + 1] * w01 + rgba[i11 + 1] * w11;
    outB = rgba[i00 + 2] * w00 + rgba[i10 + 2] * w10 + rgba[i01 + 2] * w01 + rgba[i11 + 2] * w11;
}

} // namespace

void samplePatches(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& normCorners,
    std::array<Vec3, 24>& outSampledSrgb,
    std::array<double, 24>& outStdDev
) {
    const std::vector<Point2d> src = {
        {0.0, 0.0}, {6.0, 0.0}, {6.0, 4.0}, {0.0, 4.0}
    };
    const std::vector<Point2d> dst = {
        {normCorners[0].x * width, normCorners[0].y * height},
        {normCorners[1].x * width, normCorners[1].y * height},
        {normCorners[2].x * width, normCorners[2].y * height},
        {normCorners[3].x * width, normCorners[3].y * height}
    };

    Homography h;
    if (!computeHomographyDlt(src, dst, h)) {
        outSampledSrgb.fill({0.0, 0.0, 0.0});
        outStdDev.fill(255.0);
        return;
    }

    struct SamplePt {
        double luma;
        double r, g, b;
    };
    std::array<SamplePt, 169> gridSamples{};

    constexpr double step = 0.56 / 12.0;

    for (int row = 0; row < 4; ++row) {
        for (int col = 0; col < 6; ++col) {
            const int idx = row * 6 + col;
            int count = 0;
            for (int gy = 0; gy < 13; ++gy) {
                const double cy = static_cast<double>(row) + 0.22 + gy * step;
                for (int gx = 0; gx < 13; ++gx) {
                    const double cx = static_cast<double>(col) + 0.22 + gx * step;
                    const Point2d pxPt = applyHomography(h, cx, cy);
                    double r, g, b;
                    bilinearSampleRgb(rgba, width, height, pxPt.x, pxPt.y, r, g, b);
                    const double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
                    gridSamples[count++] = {luma, r, g, b};
                }
            }

            std::sort(gridSamples.begin(), gridSamples.end(), [](const SamplePt& a, const SamplePt& b) {
                return a.luma < b.luma;
            });

            // 20%/20% trimmed mean: floor(169 * 0.2) = 33 -> slice [33, 136) -> 103 samples
            constexpr int trimCount = 33;
            constexpr int endIdx = 169 - trimCount;
            constexpr int kept = endIdx - trimCount; // 103

            double sumR = 0.0, sumG = 0.0, sumB = 0.0;
            for (int i = trimCount; i < endIdx; ++i) {
                sumR += gridSamples[i].r;
                sumG += gridSamples[i].g;
                sumB += gridSamples[i].b;
            }
            const double mr = sumR / kept;
            const double mg = sumG / kept;
            const double mb = sumB / kept;

            double varR = 0.0, varG = 0.0, varB = 0.0;
            for (int i = trimCount; i < endIdx; ++i) {
                const double dr = gridSamples[i].r - mr;
                const double dg = gridSamples[i].g - mg;
                const double db = gridSamples[i].b - mb;
                varR += dr * dr;
                varG += dg * dg;
                varB += db * db;
            }

            outSampledSrgb[idx] = {mr, mg, mb};
            outStdDev[idx] = std::sqrt((varR + varG + varB) / (3.0 * kept));
        }
    }
}

DisambiguationResult disambiguateAndScore(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& rawCorners,
    CardLayout preferredLayout,
    bool forceDetected
) {
    DisambiguationResult best;
    best.bestCost = 1e18;
    best.corners = rawCorners;

    std::vector<std::array<Point2d, 4>> windings;
    const std::array<Point2d, 4> fwd = rawCorners;
    const std::array<Point2d, 4> rev = {rawCorners[0], rawCorners[3], rawCorners[2], rawCorners[1]};
    if (signedArea2x(fwd) >= 0.0) windings.push_back(fwd);
    if (signedArea2x(rev) >= 0.0) windings.push_back(rev);
    if (windings.empty()) {
        windings.push_back(fwd);
    }

    std::vector<CardLayout> layouts;
    if (preferredLayout == CardLayout::AUTO) {
        layouts = {CardLayout::STANDARD, CardLayout::FLIPPED_1_3};
    } else {
        layouts = {preferredLayout};
    }

    struct EvalCandidate {
        double cost = 1e18;
        CardLayout layout = CardLayout::STANDARD;
        double meanPostWbDeltaE = 100.0;
        int lumaInversions = 5;
        double meanStdDev = 255.0;
        std::array<Point2d, 4> corners{};
        std::array<Vec3, 24> sampledSrgb{};
    };

    std::vector<EvalCandidate> evals;
    evals.reserve(windings.size() * 4 * layouts.size());

    for (const auto& baseWinding : windings) {
        for (int shift = 0; shift < 4; ++shift) {
            const std::array<Point2d, 4> shifted = {
                baseWinding[(shift + 0) % 4],
                baseWinding[(shift + 1) % 4],
                baseWinding[(shift + 2) % 4],
                baseWinding[(shift + 3) % 4]
            };

            const double topLen = std::hypot((shifted[1].x - shifted[0].x) * width, (shifted[1].y - shifted[0].y) * height);
            const double leftLen = std::hypot((shifted[3].x - shifted[0].x) * width, (shifted[3].y - shifted[0].y) * height);
            if (topLen < 8.0 || leftLen < 8.0) continue;

            std::array<Vec3, 24> sampledSrgb{};
            std::array<double, 24> stdDevs{};
            samplePatches(rgba, width, height, shifted, sampledSrgb, stdDevs);

            double sumStd = 0.0;
            for (int i = 0; i < 24; ++i) sumStd += stdDevs[i];
            const double meanStdDev = sumStd / 24.0;

            const double ratio = topLen / leftLen;
            double aspectPenalty = 0.0;
            if (ratio < 0.9) aspectPenalty = 30.0 * (0.9 - ratio);
            else if (ratio > 2.2) aspectPenalty = 15.0 * (ratio - 2.2);

            for (CardLayout layout : layouts) {
                const std::array<double, 3> wb = computeNeutralWhiteBalance(sampledSrgb, layout);

                double sumDe = 0.0;
                double neutralChromaSum = 0.0;
                double neutralL[6] = {};

                for (int i = 0; i < 24; ++i) {
                    const Vec3 lin = {
                        srgbToLinear(sampledSrgb[i].x / 255.0) * wb[0],
                        srgbToLinear(sampledSrgb[i].y / 255.0) * wb[1],
                        srgbToLinear(sampledSrgb[i].z / 255.0) * wb[2]
                    };
                    // Note: Disambiguation scores post-WB Lab WITHOUT soft-clip or tone curve
                    const Lab lab = linearRgbToLabD50(lin);
                    const double de = ciede2000(lab, getRefPatch(i, layout).lab);
                    sumDe += de;
                    if (i >= 18) {
                        const int k = i - 18;
                        neutralL[k] = lab.L;
                        neutralChromaSum += std::hypot(lab.a, lab.b);
                    }
                }

                const double meanPostWbDeltaE = sumDe / 24.0;
                const double neutralChroma = neutralChromaSum / 6.0;
                int lumaInversions = 0;
                for (int k = 0; k < 5; ++k) {
                    if (neutralL[k] < neutralL[k + 1] - 2.0) {
                        ++lumaInversions;
                    }
                }
                const double spanPenalty = ((neutralL[0] - neutralL[5]) < 25.0) ? 25.0 : 0.0;

                const double cost = meanPostWbDeltaE
                    + 0.35 * neutralChroma
                    + 15.0 * lumaInversions
                    + spanPenalty
                    + 0.15 * meanStdDev
                    + aspectPenalty;

                evals.push_back({
                    cost, layout, meanPostWbDeltaE, lumaInversions, meanStdDev, shifted, sampledSrgb
                });
            }
        }
    }

    if (evals.empty()) {
        best.detected = forceDetected;
        return best;
    }

    size_t bestIdx = 0;
    for (size_t i = 1; i < evals.size(); ++i) {
        if (evals[i].cost < evals[bestIdx].cost) {
            bestIdx = i;
        }
    }

    const EvalCandidate& chosen = evals[bestIdx];
    double secondBestDiffLayoutCost = 1e18;
    bool hasOtherLayout = false;
    for (size_t i = 0; i < evals.size(); ++i) {
        if (evals[i].layout != chosen.layout) {
            hasOtherLayout = true;
            secondBestDiffLayoutCost = std::min(secondBestDiffLayoutCost, evals[i].cost);
        }
    }

    const double deScore = std::clamp(1.0 - (chosen.meanPostWbDeltaE - 3.0) / 22.0, 0.0, 1.0);
    const double monoScore = (chosen.lumaInversions == 0) ? 1.0 : 0.4;
    const double stdScore = std::clamp(1.0 - chosen.meanStdDev / 35.0, 0.0, 1.0);
    const double marginBonus = hasOtherLayout
        ? std::clamp((secondBestDiffLayoutCost - chosen.cost) / 40.0, 0.0, 0.1)
        : 0.05;

    const double confidence = std::clamp(
        0.65 * deScore + 0.20 * monoScore + 0.10 * stdScore + marginBonus,
        0.0, 1.0
    );

    const bool accepted = (confidence >= 0.45)
        && (chosen.meanPostWbDeltaE < 22.0)
        && (chosen.lumaInversions <= 1);

    best.detected = forceDetected || accepted;
    best.confidence = static_cast<float>(confidence);
    best.layout = chosen.layout;
    best.corners = chosen.corners;
    best.sampledSrgb = chosen.sampledSrgb;
    best.bestCost = chosen.cost;
    return best;
}

} // namespace patchy
