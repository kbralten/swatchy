#include "solver.hpp"

#include <algorithm>
#include <cmath>
#include <numeric>
#include <utility>
#include <vector>

namespace patchy {

namespace {

constexpr double kWbWeights[6] = {0.6, 1.0, 1.2, 1.2, 1.0, 0.4};

bool solve3x3System(double a[3][3], const double b[3], double x[3]) {
    double m[3][4];
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) m[r][c] = a[r][c];
        m[r][3] = b[r];
    }

    for (int col = 0; col < 3; ++col) {
        int pivotRow = col;
        double maxVal = std::abs(m[col][col]);
        for (int r = col + 1; r < 3; ++r) {
            if (std::abs(m[r][col]) > maxVal) {
                maxVal = std::abs(m[r][col]);
                pivotRow = r;
            }
        }
        if (maxVal < 1e-12) return false;
        if (pivotRow != col) {
            for (int c = col; c < 4; ++c) {
                std::swap(m[col][c], m[pivotRow][c]);
            }
        }
        const double invPivot = 1.0 / m[col][col];
        for (int r = col + 1; r < 3; ++r) {
            const double factor = m[r][col] * invPivot;
            for (int c = col; c < 4; ++c) {
                m[r][c] -= factor * m[col][c];
            }
        }
    }

    for (int r = 2; r >= 0; --r) {
        double sum = m[r][3];
        for (int c = r + 1; c < 3; ++c) {
            sum -= m[r][c] * x[c];
        }
        x[r] = sum / m[r][r];
    }
    return true;
}

Vec3 applyTone5050ToLinear(
    const Vec3& postWbLinear,
    const std::array<double, 256>& lut
) {
    const double wbR = linearToSrgb(softClipLinear(postWbLinear.x));
    const double wbG = linearToSrgb(softClipLinear(postWbLinear.y));
    const double wbB = linearToSrgb(softClipLinear(postWbLinear.z));

    const double yIn = 0.2126 * wbR + 0.7152 * wbG + 0.0722 * wbB;
    const double yOut = sampleToneLut(lut, yIn);
    const double sc = (yIn > 1e-4) ? (yOut / yIn) : 1.0;

    const double lumaR = std::clamp(wbR * sc, 0.0, 1.0);
    const double lumaG = std::clamp(wbG * sc, 0.0, 1.0);
    const double lumaB = std::clamp(wbB * sc, 0.0, 1.0);

    const double perR = sampleToneLut(lut, wbR);
    const double perG = sampleToneLut(lut, wbG);
    const double perB = sampleToneLut(lut, wbB);

    return {
        srgbToLinear(0.5 * lumaR + 0.5 * perR),
        srgbToLinear(0.5 * lumaG + 0.5 * perG),
        srgbToLinear(0.5 * lumaB + 0.5 * perB)
    };
}

} // namespace

std::array<double, 3> computeNeutralWhiteBalance(
    const std::array<Vec3, 24>& sampledSrgb,
    CardLayout layout
) {
    double num[3] = {0.0, 0.0, 0.0};
    double den[3] = {0.0, 0.0, 0.0};

    for (int k = 0; k < 6; ++k) {
        const int idx = 18 + k;
        const double w = kWbWeights[k];
        const Vec3& srgb = sampledSrgb[idx];
        const Vec3& refLin = getRefPatch(idx, layout).targetLinearRgb;

        const double xs[3] = {
            srgbToLinear(srgb.x / 255.0),
            srgbToLinear(srgb.y / 255.0),
            srgbToLinear(srgb.z / 255.0)
        };
        const double ys[3] = {refLin.x, refLin.y, refLin.z};

        for (int c = 0; c < 3; ++c) {
            num[c] += w * xs[c] * ys[c];
            den[c] += w * xs[c] * xs[c];
        }
    }

    std::array<double, 3> gains = {1.0, 1.0, 1.0};
    for (int c = 0; c < 3; ++c) {
        if (den[c] > 1e-8) {
            gains[c] = std::clamp(num[c] / den[c], 0.1, 10.0);
        }
    }
    return gains;
}

double sampleToneLut(const std::array<double, 256>& lut, double x) {
    const double p = std::clamp(x, 0.0, 1.0) * 255.0;
    const int lo = static_cast<int>(std::floor(p));
    const int hi = std::min(255, lo + 1);
    const double f = p - static_cast<double>(lo);
    return lut[lo] * (1.0 - f) + lut[hi] * f;
}

std::array<double, 256> buildToneLut(
    const std::array<Vec3, 24>& sampledSrgb,
    const std::array<double, 3>& wb,
    CardLayout layout
) {
    std::vector<std::pair<double, double>> pairs;
    pairs.reserve(6);

    for (int k = 5; k >= 0; --k) {
        const int idx = 18 + k;
        const Vec3& srgb = sampledSrgb[idx];
        const double wbR = linearToSrgb(softClipLinear(srgbToLinear(srgb.x / 255.0) * wb[0]));
        const double wbG = linearToSrgb(softClipLinear(srgbToLinear(srgb.y / 255.0) * wb[1]));
        const double wbB = linearToSrgb(softClipLinear(srgbToLinear(srgb.z / 255.0) * wb[2]));
        const double x = std::clamp(0.2126 * wbR + 0.7152 * wbG + 0.0722 * wbB, 0.005, 0.995);

        const Vec3& refT = getRefPatch(idx, layout).targetSrgb;
        const double y = std::clamp((0.2126 * refT.x + 0.7152 * refT.y + 0.0722 * refT.z) / 255.0, 0.0, 1.0);
        pairs.emplace_back(x, y);
    }

    std::sort(pairs.begin(), pairs.end(), [](const auto& a, const auto& b) {
        return a.first < b.first;
    });

    constexpr int n = 8;
    double xs[n], ys[n];
    xs[0] = 0.0; ys[0] = 0.0;
    for (int i = 0; i < 6; ++i) {
        xs[i + 1] = pairs[i].first;
        ys[i + 1] = pairs[i].second;
    }
    xs[7] = 1.0; ys[7] = 1.0;

    // Monotonicity enforcement on knots
    for (int i = 1; i < n; ++i) {
        if (xs[i] <= xs[i - 1]) {
            xs[i] = std::min(1.0, xs[i - 1] + 1e-4);
        }
        if (ys[i] < ys[i - 1]) {
            ys[i] = ys[i - 1];
        }
    }

    double h[n - 1];
    double delta[n - 1];
    for (int i = 0; i < n - 1; ++i) {
        h[i] = xs[i + 1] - xs[i];
        delta[i] = (h[i] > 1e-8) ? ((ys[i + 1] - ys[i]) / h[i]) : 0.0;
    }

    double m[n];
    m[0] = delta[0];
    m[n - 1] = delta[n - 2];
    for (int i = 1; i < n - 1; ++i) {
        if (delta[i - 1] * delta[i] <= 0.0) {
            m[i] = 0.0;
        } else {
            const double w1 = 2.0 * h[i] + h[i - 1];
            const double w2 = h[i] + 2.0 * h[i - 1];
            m[i] = (w1 + w2) / (w1 / delta[i - 1] + w2 / delta[i]);
        }
    }

    // Fritsch-Carlson constraint
    for (int i = 0; i < n - 1; ++i) {
        if (std::abs(delta[i]) < 1e-12) {
            m[i] = 0.0;
            m[i + 1] = 0.0;
        } else {
            const double alpha = m[i] / delta[i];
            const double beta = m[i + 1] / delta[i];
            const double r2 = alpha * alpha + beta * beta;
            if (r2 > 9.0) {
                const double tau = 3.0 / std::sqrt(r2);
                m[i] = tau * alpha * delta[i];
                m[i + 1] = tau * beta * delta[i];
            }
        }
    }

    std::array<double, 256> lut{};
    int seg = 0;
    for (int idx = 0; idx < 256; ++idx) {
        const double x = static_cast<double>(idx) / 255.0;
        while (seg < n - 2 && x > xs[seg + 1]) {
            ++seg;
        }
        const double hSeg = h[seg];
        const double t = (hSeg > 1e-8) ? ((x - xs[seg]) / hSeg) : 0.0;
        const double t2 = t * t;
        const double t3 = t2 * t;
        const double h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
        const double h10 = t3 - 2.0 * t2 + t;
        const double h01 = -2.0 * t3 + 3.0 * t2;
        const double h11 = t3 - t2;
        const double val = h00 * ys[seg] + h10 * hSeg * m[seg] + h01 * ys[seg + 1] + h11 * hSeg * m[seg + 1];
        lut[idx] = std::clamp(val, 0.0, 1.0);
    }
    lut[0] = 0.0;
    lut[255] = 1.0;
    return lut;
}

CalibrationProfile solveCalibrationProfile(
    const std::array<Vec3, 24>& sampledSrgb,
    CardLayout layout
) {
    CalibrationProfile profile;
    profile.layout = layout;

    const std::array<double, 3> wb = computeNeutralWhiteBalance(sampledSrgb, layout);
    const std::array<double, 256> lut = buildToneLut(sampledSrgb, wb, layout);

    for (int c = 0; c < 3; ++c) profile.whiteBalance[c] = static_cast<float>(wb[c]);
    for (int i = 0; i < 256; ++i) profile.toneLut[i] = static_cast<float>(lut[i]);

    // Stage 3C: Ridge-regularized weighted 3x3 CCM (lambda = 0.002 toward I_3)
    constexpr double kLambda = 0.002;
    double xtwx[3][3] = {};
    double xtwy[3][3] = {};
    for (int i = 0; i < 3; ++i) {
        xtwx[i][i] = kLambda;
        xtwy[i][i] = kLambda;
    }

    std::array<Vec3, 24> postWbLinear{};
    std::array<Vec3, 24> ccmIn{};

    for (int i = 0; i < 24; ++i) {
        const Vec3& srgb = sampledSrgb[i];
        postWbLinear[i] = {
            srgbToLinear(srgb.x / 255.0) * wb[0],
            srgbToLinear(srgb.y / 255.0) * wb[1],
            srgbToLinear(srgb.z / 255.0) * wb[2]
        };
        ccmIn[i] = applyTone5050ToLinear(postWbLinear[i], lut);

        const double w = (i >= 18) ? 2.0 : 1.0;
        const double x[3] = {ccmIn[i].x, ccmIn[i].y, ccmIn[i].z};
        const Vec3& refLin = getRefPatch(i, layout).targetLinearRgb;
        const double y[3] = {refLin.x, refLin.y, refLin.z};

        for (int r = 0; r < 3; ++r) {
            for (int c = 0; c < 3; ++c) {
                xtwx[r][c] += w * x[r] * x[c];
                xtwy[r][c] += w * x[r] * y[c];
            }
        }
    }

    double ccm[9] = {1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0};
    bool ok = true;
    for (int row = 0; row < 3; ++row) {
        double rhs[3] = {xtwy[0][row], xtwy[1][row], xtwy[2][row]};
        double sol[3] = {0.0, 0.0, 0.0};
        if (!solve3x3System(xtwx, rhs, sol)) {
            ok = false;
            break;
        }
        ccm[row * 3 + 0] = sol[0];
        ccm[row * 3 + 1] = sol[1];
        ccm[row * 3 + 2] = sol[2];
    }

    if (!ok) {
        ccm[0] = 1.0; ccm[1] = 0.0; ccm[2] = 0.0;
        ccm[3] = 0.0; ccm[4] = 1.0; ccm[5] = 0.0;
        ccm[6] = 0.0; ccm[7] = 0.0; ccm[8] = 1.0;
    }

    for (int i = 0; i < 9; ++i) profile.ccm[i] = static_cast<float>(ccm[i]);

    // Diagnostic metrics (§5.6)
    double sumBefore = 0.0, maxBefore = 0.0;
    double sumAfter = 0.0, maxAfter = 0.0;
    double sumMatrix = 0.0, maxMatrix = 0.0;

    for (int i = 0; i < 24; ++i) {
        const Lab& refLab = getRefPatch(i, layout).lab;

        const Lab labBefore = srgb255ToLabD50(sampledSrgb[i]);
        const double deBefore = ciede2000(labBefore, refLab);
        sumBefore += deBefore;
        maxBefore = std::max(maxBefore, deBefore);

        auto applyCcmSoftClip = [&](const Vec3& inLin) -> Vec3 {
            return {
                softClipLinear(ccm[0] * inLin.x + ccm[1] * inLin.y + ccm[2] * inLin.z),
                softClipLinear(ccm[3] * inLin.x + ccm[4] * inLin.y + ccm[5] * inLin.z),
                softClipLinear(ccm[6] * inLin.x + ccm[7] * inLin.y + ccm[8] * inLin.z)
            };
        };

        const Lab labAfter = linearRgbToLabD50(applyCcmSoftClip(ccmIn[i]));
        const double deAfter = ciede2000(labAfter, refLab);
        sumAfter += deAfter;
        maxAfter = std::max(maxAfter, deAfter);

        const Lab labMatrix = linearRgbToLabD50(applyCcmSoftClip(postWbLinear[i]));
        const double deMatrix = ciede2000(labMatrix, refLab);
        sumMatrix += deMatrix;
        maxMatrix = std::max(maxMatrix, deMatrix);
    }

    profile.meanDeltaEBefore = static_cast<float>(sumBefore / 24.0);
    profile.maxDeltaEBefore = static_cast<float>(maxBefore);
    profile.meanDeltaEAfter = static_cast<float>(sumAfter / 24.0);
    profile.maxDeltaEAfter = static_cast<float>(maxAfter);
    profile.meanDeltaEMatrixOnly = static_cast<float>(sumMatrix / 24.0);
    profile.maxDeltaEMatrixOnly = static_cast<float>(maxMatrix);
    return profile;
}

void correctRgbaBuffer(
    const uint8_t* srcRgba,
    uint8_t* dstRgba,
    int pixelCount,
    const CalibrationProfile& profile,
    bool applyToneCurve,
    float strength
) {
    const double s = std::clamp(static_cast<double>(strength), 0.0, 1.0);
    if (s <= 0.0) {
        if (srcRgba != dstRgba) {
            std::copy(srcRgba, srcRgba + pixelCount * 4, dstRgba);
        }
        return;
    }

    std::array<double, 256> lut{};
    for (int i = 0; i < 256; ++i) lut[i] = static_cast<double>(profile.toneLut[i]);

    const double wbR = profile.whiteBalance[0];
    const double wbG = profile.whiteBalance[1];
    const double wbB = profile.whiteBalance[2];

    const double m0 = profile.ccm[0], m1 = profile.ccm[1], m2 = profile.ccm[2];
    const double m3 = profile.ccm[3], m4 = profile.ccm[4], m5 = profile.ccm[5];
    const double m6 = profile.ccm[6], m7 = profile.ccm[7], m8 = profile.ccm[8];

    for (int i = 0; i < pixelCount; ++i) {
        const int off = i * 4;
        const double origR = srcRgba[off + 0] / 255.0;
        const double origG = srcRgba[off + 1] / 255.0;
        const double origB = srcRgba[off + 2] / 255.0;

        Vec3 lin = {
            srgbToLinear(origR) * wbR,
            srgbToLinear(origG) * wbG,
            srgbToLinear(origB) * wbB
        };

        if (applyToneCurve) {
            lin = applyTone5050ToLinear(lin, lut);
        }

        const double cR = softClipLinear(m0 * lin.x + m1 * lin.y + m2 * lin.z);
        const double cG = softClipLinear(m3 * lin.x + m4 * lin.y + m5 * lin.z);
        const double cB = softClipLinear(m6 * lin.x + m7 * lin.y + m8 * lin.z);

        const double calR = linearToSrgb(cR);
        const double calG = linearToSrgb(cG);
        const double calB = linearToSrgb(cB);

        const double outR = origR * (1.0 - s) + calR * s;
        const double outG = origG * (1.0 - s) + calG * s;
        const double outB = origB * (1.0 - s) + calB * s;

        dstRgba[off + 0] = static_cast<uint8_t>(std::clamp(std::llround(outR * 255.0), 0LL, 255LL));
        dstRgba[off + 1] = static_cast<uint8_t>(std::clamp(std::llround(outG * 255.0), 0LL, 255LL));
        dstRgba[off + 2] = static_cast<uint8_t>(std::clamp(std::llround(outB * 255.0), 0LL, 255LL));
        dstRgba[off + 3] = srcRgba[off + 3];
    }
}

ReticleAggregate aggregateReticleRgba(const uint8_t* rgba, int pixelCount) {
    if (pixelCount <= 0 || rgba == nullptr) {
        return {};
    }

    struct LumaSample {
        double luma;
        double r, g, b;
    };

    std::vector<LumaSample> samples;
    samples.reserve(static_cast<size_t>(pixelCount));
    for (int i = 0; i < pixelCount; ++i) {
        const int off = i * 4;
        const double r = rgba[off + 0];
        const double g = rgba[off + 1];
        const double b = rgba[off + 2];
        const double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        samples.push_back({luma, r, g, b});
    }

    std::sort(samples.begin(), samples.end(), [](const LumaSample& a, const LumaSample& b) {
        return a.luma < b.luma;
    });

    const int n = static_cast<int>(samples.size());
    const int trim = static_cast<int>(std::floor(n * 0.2));
    const int start = std::min(trim, n - 1);
    const int end = std::max(start + 1, n - trim);
    const int kept = end - start;

    double sumR = 0.0, sumG = 0.0, sumB = 0.0;
    for (int i = start; i < end; ++i) {
        sumR += samples[i].r;
        sumG += samples[i].g;
        sumB += samples[i].b;
    }
    const double meanR = sumR / kept;
    const double meanG = sumG / kept;
    const double meanB = sumB / kept;

    double varR = 0.0, varG = 0.0, varB = 0.0;
    for (int i = start; i < end; ++i) {
        const double dr = samples[i].r - meanR;
        const double dg = samples[i].g - meanG;
        const double db = samples[i].b - meanB;
        varR += dr * dr;
        varG += dg * dg;
        varB += db * db;
    }

    const double pooledStd = std::sqrt((varR + varG + varB) / (3.0 * kept));
    return {
        static_cast<float>(meanR),
        static_cast<float>(meanG),
        static_cast<float>(meanB),
        static_cast<float>(pooledStd)
    };
}

} // namespace patchy
