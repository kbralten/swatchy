#pragma once

#include <array>
#include <cstdint>

namespace patchy {

enum class CardLayout : int {
    AUTO = 0,
    STANDARD = 1,
    FLIPPED_1_3 = 2
};

struct Vec3 {
    double x = 0.0;
    double y = 0.0;
    double z = 0.0;
};

struct Lab {
    double L = 0.0;
    double a = 0.0;
    double b = 0.0;
};

struct RefPatch {
    Lab lab;
    Vec3 targetLinearRgb; // Unclamped linear RGB for unbiased CCM regression
    Vec3 targetSrgb;      // Clamped [0..255] sRGB
};

// Inverse / forward sRGB companding
double srgbToLinear(double c);
double linearToSrgb(double c);

// C1 highlight soft-clipping (T = 0.94, H = 0.06)
double softClipLinear(double x);

// Conversions
Vec3 linearRgbToXyzD65(const Vec3& rgb);
Vec3 xyzD65ToLinearRgb(const Vec3& xyz);
Vec3 xyzD50ToXyzD65(const Vec3& xyz50);
Vec3 xyzD65ToXyzD50(const Vec3& xyz65);
Lab xyzD50ToLab(const Vec3& xyz50);
Vec3 labToXyzD50(const Lab& lab);

Lab linearRgbToLabD50(const Vec3& rgb);
Lab srgb255ToLabD50(const Vec3& srgb255);
Vec3 labD50ToLinearRgb(const Lab& lab);

// Exact CIEDE2000 (Sharma, Wu, Dalal 2005, kL=kC=kH=1)
double ciede2000(const Lab& lab1, const Lab& lab2);

// Reference 24-patch table lookup with layout mapping
const RefPatch& getRefPatch(int idx, CardLayout layout);

} // namespace patchy
