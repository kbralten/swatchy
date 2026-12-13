#pragma once

#include <array>
#include <vector>

namespace patchy {

struct Point2d {
    double x = 0.0;
    double y = 0.0;
};

using Homography = std::array<double, 9>;

bool computeHomographyDlt(
    const std::vector<Point2d>& src,
    const std::vector<Point2d>& dst,
    Homography& outH
);

Point2d applyHomography(const Homography& h, double x, double y);

} // namespace patchy
