#include "colorimetry.hpp"

#include <algorithm>
#include <cmath>
#include <mutex>

namespace patchy {

namespace {

constexpr double kPi = 3.14159265358979323846;

constexpr double kD50[3] = {0.96422, 1.00000, 0.82521};
constexpr double kD65[3] = {0.95047, 1.00000, 1.08883};

constexpr double kSrgbToXyzD65[9] = {
    0.4124564, 0.3575761, 0.1804375,
    0.2126729, 0.7151522, 0.0721750,
    0.0193339, 0.1191920, 0.9503041
};

constexpr double kBradford[9] = {
     0.8951,  0.2664, -0.1614,
    -0.7502,  1.7135,  0.0367,
     0.0389, -0.0685,  1.0296
};

struct RawLabEntry {
    double L, a, b;
};

constexpr RawLabEntry kRawRefLab[24] = {
    {38.0,  14.0,  16.0}, // 0  Dark Skin
    {66.0,  16.0,  18.0}, // 1  Light Skin
    {50.0,  -5.0, -22.0}, // 2  Blue Sky
    {43.0, -14.0,  21.0}, // 3  Foliage
    {55.0,   9.0, -25.0}, // 4  Blue Flower
    {71.0, -32.0,   0.0}, // 5  Bluish Green
    {62.0,  34.0,  60.0}, // 6  Orange
    {40.0,   9.0, -43.0}, // 7  Purplish Blue
    {52.0,  48.0,  17.0}, // 8  Moderate Red
    {31.0,  21.0, -21.0}, // 9  Purple
    {72.0, -23.0,  57.0}, // 10 Yellow Green
    {73.0,  19.0,  68.0}, // 11 Orange Yellow
    {29.0,  19.0, -54.0}, // 12 Dark Blue
    {55.0, -39.0,  33.0}, // 13 Green
    {42.0,  57.0,  29.0}, // 14 Red
    {82.0,   4.0,  79.0}, // 15 Yellow
    {51.0,  50.0, -13.0}, // 16 Magenta
    {50.0, -28.0, -29.0}, // 17 Cyan
    {96.0,   0.0,   0.0}, // 18 White
    {81.0,   0.0,   0.0}, // 19 Neutral 8
    {66.0,   0.0,   0.0}, // 20 Neutral 6.5
    {52.0,   0.0,   0.0}, // 21 Neutral 5
    {35.0,   0.0,   0.0}, // 22 Neutral 3.5
    {20.0,   0.0,   0.0}  // 23 Black
};

void invert3x3(const double m[9], double inv[9]) {
    const double a00 = m[0], a01 = m[1], a02 = m[2];
    const double a10 = m[3], a11 = m[4], a12 = m[5];
    const double a20 = m[6], a21 = m[7], a22 = m[8];

    const double c00 = a11 * a22 - a12 * a21;
    const double c01 = -(a10 * a22 - a12 * a20);
    const double c02 = a10 * a21 - a11 * a20;
    const double c10 = -(a01 * a22 - a02 * a21);
    const double c11 = a00 * a22 - a02 * a20;
    const double c12 = -(a00 * a21 - a01 * a20);
    const double c20 = a01 * a12 - a02 * a11;
    const double c21 = -(a00 * a12 - a02 * a10);
    const double c22 = a00 * a11 - a01 * a10;

    const double det = a00 * c00 + a01 * c01 + a02 * c02;
    const double invDet = 1.0 / det;

    inv[0] = c00 * invDet; inv[1] = c10 * invDet; inv[2] = c20 * invDet;
    inv[3] = c01 * invDet; inv[4] = c11 * invDet; inv[5] = c21 * invDet;
    inv[6] = c02 * invDet; inv[7] = c12 * invDet; inv[8] = c22 * invDet;
}

void mul3x3(const double a[9], const double b[9], double out[9]) {
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            out[r * 3 + c] = a[r * 3 + 0] * b[0 * 3 + c]
                           + a[r * 3 + 1] * b[1 * 3 + c]
                           + a[r * 3 + 2] * b[2 * 3 + c];
        }
    }
}

Vec3 mul3x3Vec(const double m[9], const Vec3& v) {
    return {
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z
    };
}

double gXyzD65ToSrgb[9];
double gD50ToD65[9];
double gD65ToD50[9];
std::array<RefPatch, 24> gStandardPatches;
std::array<RefPatch, 24> gFlippedPatches;
std::once_flag gInitFlag;

void ensureInitialized() {
    std::call_once(gInitFlag, []() {
        invert3x3(kSrgbToXyzD65, gXyzD65ToSrgb);

        double bradfordInv[9];
        invert3x3(kBradford, bradfordInv);

        const Vec3 rho50 = mul3x3Vec(kBradford, {kD50[0], kD50[1], kD50[2]});
        const Vec3 rho65 = mul3x3Vec(kBradford, {kD65[0], kD65[1], kD65[2]});

        const double diag50to65[9] = {
            rho65.x / rho50.x, 0.0, 0.0,
            0.0, rho65.y / rho50.y, 0.0,
            0.0, 0.0, rho65.z / rho50.z
        };
        double tmp[9];
        mul3x3(diag50to65, kBradford, tmp);
        mul3x3(bradfordInv, tmp, gD50ToD65);
        invert3x3(gD50ToD65, gD65ToD50);

        for (int i = 0; i < 24; ++i) {
            const RawLabEntry& raw = kRawRefLab[i];
            RefPatch patch;
            patch.lab = {raw.L, raw.a, raw.b};
            const Vec3 xyz50 = labToXyzD50(patch.lab);
            const Vec3 xyz65 = mul3x3Vec(gD50ToD65, xyz50);
            patch.targetLinearRgb = mul3x3Vec(gXyzD65ToSrgb, xyz65);
            patch.targetSrgb = {
                255.0 * linearToSrgb(std::clamp(patch.targetLinearRgb.x, 0.0, 1.0)),
                255.0 * linearToSrgb(std::clamp(patch.targetLinearRgb.y, 0.0, 1.0)),
                255.0 * linearToSrgb(std::clamp(patch.targetLinearRgb.z, 0.0, 1.0))
            };
            gStandardPatches[i] = patch;
        }

        for (int row = 0; row < 4; ++row) {
            for (int col = 0; col < 6; ++col) {
                const int dstIdx = row * 6 + col;
                const int srcCol = (row == 0 || row == 2) ? (5 - col) : col;
                const int srcIdx = row * 6 + srcCol;
                gFlippedPatches[dstIdx] = gStandardPatches[srcIdx];
            }
        }
    });
}

inline double labF(double t) {
    constexpr double eps = 216.0 / 24389.0;
    constexpr double kappa = 24389.0 / 27.0;
    return (t > eps) ? std::cbrt(t) : (kappa * t + 16.0) / 116.0;
}

inline double labFInv(double f) {
    constexpr double eps = 216.0 / 24389.0;
    constexpr double kappa = 24389.0 / 27.0;
    const double f3 = f * f * f;
    return (f3 > eps) ? f3 : (116.0 * f - 16.0) / kappa;
}

} // namespace

double srgbToLinear(double c) {
    if (c <= 0.0) return 0.0;
    if (c <= 0.04045) return c / 12.92;
    return std::pow((c + 0.055) / 1.055, 2.4);
}

double linearToSrgb(double c) {
    if (c <= 0.0) return 0.0;
    if (c <= 0.0031308) return 12.92 * c;
    return std::min(1.0, 1.055 * std::pow(c, 1.0 / 2.4) - 0.055);
}

double softClipLinear(double x) {
    if (x <= 0.0) return 0.0;
    if (x <= 0.94) return x;
    return 0.94 + 0.06 * std::tanh((x - 0.94) / 0.06);
}

Vec3 linearRgbToXyzD65(const Vec3& rgb) {
    return mul3x3Vec(kSrgbToXyzD65, rgb);
}

Vec3 xyzD65ToLinearRgb(const Vec3& xyz) {
    ensureInitialized();
    return mul3x3Vec(gXyzD65ToSrgb, xyz);
}

Vec3 xyzD50ToXyzD65(const Vec3& xyz50) {
    ensureInitialized();
    return mul3x3Vec(gD50ToD65, xyz50);
}

Vec3 xyzD65ToXyzD50(const Vec3& xyz65) {
    ensureInitialized();
    return mul3x3Vec(gD65ToD50, xyz65);
}

Lab xyzD50ToLab(const Vec3& xyz50) {
    const double fx = labF(xyz50.x / kD50[0]);
    const double fy = labF(xyz50.y / kD50[1]);
    const double fz = labF(xyz50.z / kD50[2]);
    return {
        116.0 * fy - 16.0,
        500.0 * (fx - fy),
        200.0 * (fy - fz)
    };
}

Vec3 labToXyzD50(const Lab& lab) {
    const double fy = (lab.L + 16.0) / 116.0;
    const double fx = lab.a / 500.0 + fy;
    const double fz = fy - lab.b / 200.0;
    return {
        labFInv(fx) * kD50[0],
        labFInv(fy) * kD50[1],
        labFInv(fz) * kD50[2]
    };
}

Lab linearRgbToLabD50(const Vec3& rgb) {
    const Vec3 xyz65 = linearRgbToXyzD65(rgb);
    const Vec3 xyz50 = xyzD65ToXyzD50(xyz65);
    return xyzD50ToLab(xyz50);
}

Lab srgb255ToLabD50(const Vec3& srgb255) {
    return linearRgbToLabD50({
        srgbToLinear(srgb255.x / 255.0),
        srgbToLinear(srgb255.y / 255.0),
        srgbToLinear(srgb255.z / 255.0)
    });
}

Vec3 labD50ToLinearRgb(const Lab& lab) {
    const Vec3 xyz50 = labToXyzD50(lab);
    const Vec3 xyz65 = xyzD50ToXyzD65(xyz50);
    return xyzD65ToLinearRgb(xyz65);
}

double ciede2000(const Lab& lab1, const Lab& lab2) {
    constexpr double kPow25_7 = 6103515625.0; // 25^7
    constexpr double degToRad = kPi / 180.0;
    constexpr double radToDeg = 180.0 / kPi;

    const double c1 = std::hypot(lab1.a, lab1.b);
    const double c2 = std::hypot(lab2.a, lab2.b);
    const double cBar = 0.5 * (c1 + c2);
    const double cBar7 = std::pow(cBar, 7.0);
    const double g = 0.5 * (1.0 - std::sqrt(cBar7 / (cBar7 + kPow25_7)));

    const double a1p = (1.0 + g) * lab1.a;
    const double a2p = (1.0 + g) * lab2.a;
    const double c1p = std::hypot(a1p, lab1.b);
    const double c2p = std::hypot(a2p, lab2.b);

    auto hueAngle = [&](double b, double ap, double cp) -> double {
        if (cp == 0.0) return 0.0;
        double h = std::atan2(b, ap) * radToDeg;
        if (h < 0.0) h += 360.0;
        return h;
    };

    const double h1p = hueAngle(lab1.b, a1p, c1p);
    const double h2p = hueAngle(lab2.b, a2p, c2p);

    const double dLp = lab2.L - lab1.L;
    const double dCp = c2p - c1p;

    double dhp = 0.0;
    const double c1c2p = c1p * c2p;
    if (c1c2p != 0.0) {
        double diff = h2p - h1p;
        if (diff > 180.0) diff -= 360.0;
        else if (diff < -180.0) diff += 360.0;
        dhp = diff;
    }
    const double dHp = 2.0 * std::sqrt(c1c2p) * std::sin(0.5 * dhp * degToRad);

    const double lBarP = 0.5 * (lab1.L + lab2.L);
    const double cBarP = 0.5 * (c1p + c2p);

    double hBarP = 0.0;
    if (c1c2p == 0.0) {
        hBarP = h1p + h2p;
    } else if (std::abs(h1p - h2p) <= 180.0) {
        hBarP = 0.5 * (h1p + h2p);
    } else if (h1p + h2p < 360.0) {
        hBarP = 0.5 * (h1p + h2p + 360.0);
    } else {
        hBarP = 0.5 * (h1p + h2p - 360.0);
    }

    const double t = 1.0
        - 0.17 * std::cos((hBarP - 30.0) * degToRad)
        + 0.24 * std::cos((2.0 * hBarP) * degToRad)
        + 0.32 * std::cos((3.0 * hBarP + 6.0) * degToRad)
        - 0.20 * std::cos((4.0 * hBarP - 63.0) * degToRad);

    const double dTheta = 30.0 * std::exp(-std::pow((hBarP - 275.0) / 25.0, 2.0));
    const double cBarP7 = std::pow(cBarP, 7.0);
    const double rC = 2.0 * std::sqrt(cBarP7 / (cBarP7 + kPow25_7));
    const double rT = -std::sin(2.0 * dTheta * degToRad) * rC;

    const double lDiff50 = lBarP - 50.0;
    const double sL = 1.0 + (0.015 * lDiff50 * lDiff50) / std::sqrt(20.0 + lDiff50 * lDiff50);
    const double sC = 1.0 + 0.045 * cBarP;
    const double sH = 1.0 + 0.015 * cBarP * t;

    const double termL = dLp / sL;
    const double termC = dCp / sC;
    const double termH = dHp / sH;

    const double de2 = termL * termL + termC * termC + termH * termH + rT * termC * termH;
    return std::sqrt(std::max(0.0, de2));
}

const RefPatch& getRefPatch(int idx, CardLayout layout) {
    ensureInitialized();
    if (layout == CardLayout::FLIPPED_1_3) {
        return gFlippedPatches[idx];
    }
    return gStandardPatches[idx];
}

} // namespace patchy
