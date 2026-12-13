#include "homography.hpp"

#include <algorithm>
#include <cmath>

namespace patchy {

namespace {

struct NormResult {
    std::vector<Point2d> pts;
    double scale = 1.0;
    double meanX = 0.0;
    double meanY = 0.0;
};

NormResult normalizePoints(const std::vector<Point2d>& pts) {
    const size_t n = pts.size();
    NormResult res;
    res.pts.resize(n);

    double sumX = 0.0, sumY = 0.0;
    for (const auto& p : pts) {
        sumX += p.x;
        sumY += p.y;
    }
    res.meanX = sumX / static_cast<double>(n);
    res.meanY = sumY / static_cast<double>(n);

    double sumDist = 0.0;
    for (const auto& p : pts) {
        sumDist += std::hypot(p.x - res.meanX, p.y - res.meanY);
    }
    const double meanDist = sumDist / static_cast<double>(n);
    res.scale = (meanDist > 1e-8) ? (std::sqrt(2.0) / meanDist) : 1.0;

    for (size_t i = 0; i < n; ++i) {
        res.pts[i] = {
            (pts[i].x - res.meanX) * res.scale,
            (pts[i].y - res.meanY) * res.scale
        };
    }
    return res;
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

} // namespace

bool computeHomographyDlt(
    const std::vector<Point2d>& src,
    const std::vector<Point2d>& dst,
    Homography& outH
) {
    const size_t n = src.size();
    if (n < 4 || dst.size() != n) return false;

    const NormResult ns = normalizePoints(src);
    const NormResult nd = normalizePoints(dst);

    // Accumulate symmetric 9x9 matrix S = A^T A
    double S[9][9] = {};
    for (size_t k = 0; k < n; ++k) {
        const double sx = ns.pts[k].x;
        const double sy = ns.pts[k].y;
        const double dx = nd.pts[k].x;
        const double dy = nd.pts[k].y;

        const double r1[9] = {-sx, -sy, -1.0, 0.0, 0.0, 0.0, dx * sx, dx * sy, dx};
        const double r2[9] = {0.0, 0.0, 0.0, -sx, -sy, -1.0, dy * sx, dy * sy, dy};

        for (int i = 0; i < 9; ++i) {
            for (int j = i; j < 9; ++j) {
                S[i][j] += r1[i] * r1[j] + r2[i] * r2[j];
            }
        }
    }
    for (int i = 0; i < 9; ++i) {
        for (int j = 0; j < i; ++j) {
            S[i][j] = S[j][i];
        }
    }

    // 25 sweeps of cyclic Jacobi rotations to find eigenvalues & eigenvectors of S
    double V[9][9] = {};
    for (int i = 0; i < 9; ++i) V[i][i] = 1.0;

    for (int sweep = 0; sweep < 25; ++sweep) {
        double maxOff = 0.0;
        for (int p = 0; p < 8; ++p) {
            for (int q = p + 1; q < 9; ++q) {
                maxOff = std::max(maxOff, std::abs(S[p][q]));
            }
        }
        if (maxOff < 1e-12) break;

        for (int p = 0; p < 8; ++p) {
            for (int q = p + 1; q < 9; ++q) {
                const double apq = S[p][q];
                if (std::abs(apq) < 1e-12) continue;

                const double tau = (S[q][q] - S[p][p]) / (2.0 * apq);
                const double t = (tau >= 0.0)
                    ? (1.0 / (tau + std::sqrt(1.0 + tau * tau)))
                    : (-1.0 / (-tau + std::sqrt(1.0 + tau * tau)));
                const double c = 1.0 / std::sqrt(1.0 + t * t);
                const double s = t * c;

                const double app = S[p][p];
                const double aqq = S[q][q];
                S[p][p] = app - t * apq;
                S[q][q] = aqq + t * apq;
                S[p][q] = 0.0;
                S[q][p] = 0.0;

                for (int r = 0; r < 9; ++r) {
                    if (r == p || r == q) continue;
                    const double srp = S[r][p];
                    const double srq = S[r][q];
                    S[r][p] = S[p][r] = c * srp - s * srq;
                    S[r][q] = S[q][r] = s * srp + c * srq;
                }

                for (int r = 0; r < 9; ++r) {
                    const double vrp = V[r][p];
                    const double vrq = V[r][q];
                    V[r][p] = c * vrp - s * vrq;
                    V[r][q] = s * vrp + c * vrq;
                }
            }
        }
    }

    int minIdx = 0;
    double minVal = S[0][0];
    for (int i = 1; i < 9; ++i) {
        if (S[i][i] < minVal) {
            minVal = S[i][i];
            minIdx = i;
        }
    }

    double hNorm[9];
    for (int i = 0; i < 9; ++i) {
        hNorm[i] = V[i][minIdx];
    }

    const double tSrc[9] = {
        ns.scale, 0.0, -ns.scale * ns.meanX,
        0.0, ns.scale, -ns.scale * ns.meanY,
        0.0, 0.0, 1.0
    };
    const double invSd = 1.0 / nd.scale;
    const double tDstInv[9] = {
        invSd, 0.0, nd.meanX,
        0.0, invSd, nd.meanY,
        0.0, 0.0, 1.0
    };

    double tmp[9], h[9];
    mul3x3(hNorm, tSrc, tmp);
    mul3x3(tDstInv, tmp, h);

    if (std::abs(h[8]) > 1e-8) {
        const double invH22 = 1.0 / h[8];
        for (int i = 0; i < 9; ++i) h[i] *= invH22;
    }

    for (int i = 0; i < 9; ++i) outH[i] = h[i];
    return true;
}

Point2d applyHomography(const Homography& h, double x, double y) {
    const double w = h[6] * x + h[7] * y + h[8];
    const double wSafe = (std::abs(w) > 1e-8) ? w : 1e-8;
    return {
        (h[0] * x + h[1] * y + h[2]) / wSafe,
        (h[3] * x + h[4] * y + h[5]) / wSafe
    };
}

} // namespace patchy
