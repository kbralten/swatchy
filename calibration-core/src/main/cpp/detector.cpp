#include "detector.hpp"
#include "sampler.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <map>
#include <queue>
#include <set>
#include <tuple>
#include <vector>

namespace patchy {

namespace {

constexpr double kPi = 3.14159265358979323846;

struct IntPt {
    int x = 0;
    int y = 0;
};

struct PatchCandidate {
    double cx = 0.0;
    double cy = 0.0;
    double size = 0.0;
    double w = 0.0;
    double h = 0.0;
    double angle = 0.0;
    double sigmaMax = 0.0;
};

void areaBoxDownsample(
    const uint8_t* srcRgba,
    int srcW,
    int srcH,
    std::vector<uint8_t>& dstRgba,
    int& dstW,
    int& dstH
) {
    const int maxDim = std::max(srcW, srcH);
    if (maxDim <= 1200) {
        dstW = srcW;
        dstH = srcH;
        dstRgba.assign(srcRgba, srcRgba + static_cast<size_t>(srcW) * srcH * 4);
        return;
    }

    const double scale = 1200.0 / static_cast<double>(maxDim);
    dstW = std::max(1, static_cast<int>(std::llround(srcW * scale)));
    dstH = std::max(1, static_cast<int>(std::llround(srcH * scale)));
    dstRgba.resize(static_cast<size_t>(dstW) * dstH * 4);

    const double scaleX = static_cast<double>(srcW) / dstW;
    const double scaleY = static_cast<double>(srcH) / dstH;

    for (int dy = 0; dy < dstH; ++dy) {
        const int sy0 = static_cast<int>(std::floor(dy * scaleY));
        const int sy1 = std::min(srcH, std::max(sy0 + 1, static_cast<int>(std::ceil((dy + 1) * scaleY))));
        for (int dx = 0; dx < dstW; ++dx) {
            const int sx0 = static_cast<int>(std::floor(dx * scaleX));
            const int sx1 = std::min(srcW, std::max(sx0 + 1, static_cast<int>(std::ceil((dx + 1) * scaleX))));

            uint32_t sumR = 0, sumG = 0, sumB = 0, sumA = 0;
            uint32_t count = 0;
            for (int sy = sy0; sy < sy1; ++sy) {
                const uint8_t* rowPtr = srcRgba + static_cast<size_t>(sy) * srcW * 4;
                for (int sx = sx0; sx < sx1; ++sx) {
                    const int off = sx * 4;
                    sumR += rowPtr[off + 0];
                    sumG += rowPtr[off + 1];
                    sumB += rowPtr[off + 2];
                    sumA += rowPtr[off + 3];
                    ++count;
                }
            }
            const size_t dstOff = (static_cast<size_t>(dy) * dstW + dx) * 4;
            const double inv = 1.0 / static_cast<double>(count);
            dstRgba[dstOff + 0] = static_cast<uint8_t>(std::llround(sumR * inv));
            dstRgba[dstOff + 1] = static_cast<uint8_t>(std::llround(sumG * inv));
            dstRgba[dstOff + 2] = static_cast<uint8_t>(std::llround(sumB * inv));
            dstRgba[dstOff + 3] = static_cast<uint8_t>(std::llround(sumA * inv));
        }
    }
}

void buildGrayAndIntegral(
    const uint8_t* rgba,
    int w,
    int h,
    std::vector<uint8_t>& outGray,
    std::vector<double>& outIntegral
) {
    const size_t n = static_cast<size_t>(w) * h;
    outGray.resize(n);
    const int iw = w + 1;
    outIntegral.assign(static_cast<size_t>(iw) * (h + 1), 0.0);

    for (int y = 0; y < h; ++y) {
        double rowSum = 0.0;
        for (int x = 0; x < w; ++x) {
            const size_t off = (static_cast<size_t>(y) * w + x) * 4;
            const uint8_t g = static_cast<uint8_t>(std::clamp(
                std::llround(0.2126 * rgba[off] + 0.7152 * rgba[off + 1] + 0.0722 * rgba[off + 2]),
                0LL, 255LL
            ));
            outGray[static_cast<size_t>(y) * w + x] = g;
            rowSum += static_cast<double>(g);
            outIntegral[static_cast<size_t>(y + 1) * iw + (x + 1)] =
                outIntegral[static_cast<size_t>(y) * iw + (x + 1)] + rowSum;
        }
    }
}

void adaptiveThreshold(
    const std::vector<uint8_t>& gray,
    const std::vector<double>& integral,
    int w,
    int h,
    int radius,
    double offset,
    bool invert,
    std::vector<uint8_t>& outMask
) {
    const int iw = w + 1;
    outMask.resize(static_cast<size_t>(w) * h);

    for (int y = 0; y < h; ++y) {
        const int y0 = std::max(0, y - radius);
        const int y1 = std::min(h, y + radius + 1);
        const double* r0 = integral.data() + static_cast<size_t>(y0) * iw;
        const double* r1 = integral.data() + static_cast<size_t>(y1) * iw;

        for (int x = 0; x < w; ++x) {
            const int x0 = std::max(0, x - radius);
            const int x1 = std::min(w, x + radius + 1);
            const double area = static_cast<double>((x1 - x0) * (y1 - y0));
            const double sum = r1[x1] - r0[x1] - r1[x0] + r0[x0];
            const double mean = sum / area;
            const double g = static_cast<double>(gray[static_cast<size_t>(y) * w + x]);
            const bool fg = invert ? (g < mean - offset) : (g > mean - offset);
            outMask[static_cast<size_t>(y) * w + x] = fg ? 1 : 0;
        }
    }
}

void erode4Connected(const std::vector<uint8_t>& src, int w, int h, std::vector<uint8_t>& dst) {
    dst.assign(static_cast<size_t>(w) * h, 0);
    for (int y = 1; y < h - 1; ++y) {
        const size_t row = static_cast<size_t>(y) * w;
        for (int x = 1; x < w - 1; ++x) {
            const size_t idx = row + x;
            if (src[idx] && src[idx - 1] && src[idx + 1] && src[idx - w] && src[idx + w]) {
                dst[idx] = 1;
            }
        }
    }
}

struct UnionFind {
    std::vector<int> parent;

    int makeSet() {
        const int id = static_cast<int>(parent.size());
        parent.push_back(id);
        return id;
    }

    int find(int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    int unite(int a, int b) {
        int ra = find(a);
        int rb = find(b);
        if (ra == rb) return ra;
        if (ra > rb) std::swap(ra, rb);
        parent[rb] = ra;
        return ra;
    }
};

inline double cross2d(const Point2d& o, const Point2d& a, const Point2d& b) {
    return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
}

std::vector<Point2d> convexHullMonotoneChain(std::vector<Point2d>& pts) {
    const size_t n = pts.size();
    if (n < 3) return {};

    std::sort(pts.begin(), pts.end(), [](const Point2d& a, const Point2d& b) {
        return (a.x < b.x) || (a.x == b.x && a.y < b.y);
    });

    std::vector<Point2d> hull(2 * n);
    size_t k = 0;

    for (size_t i = 0; i < n; ++i) {
        while (k >= 2 && cross2d(hull[k - 2], hull[k - 1], pts[i]) <= 0.0) --k;
        hull[k++] = pts[i];
    }
    const size_t t = k + 1;
    for (size_t i = n; i-- > 0;) {
        while (k >= t && cross2d(hull[k - 2], hull[k - 1], pts[i]) <= 0.0) --k;
        hull[k++] = pts[i];
    }
    hull.resize(k > 0 ? k - 1 : 0);
    return hull;
}

double shoelaceArea(const std::vector<Point2d>& poly) {
    const size_t n = poly.size();
    if (n < 3) return 0.0;
    double area = 0.0;
    for (size_t i = 0; i < n; ++i) {
        const Point2d& a = poly[i];
        const Point2d& b = poly[(i + 1) % n];
        area += a.x * b.y - b.x * a.y;
    }
    return 0.5 * std::abs(area);
}

struct ObbResult {
    double w = 0.0;
    double h = 0.0;
    double angle = 0.0;
    double cx = 0.0;
    double cy = 0.0;
};

ObbResult minAreaObb(const std::vector<Point2d>& hull) {
    ObbResult best;
    double bestArea = 1e18;
    const size_t n = hull.size();

    for (size_t i = 0; i < n; ++i) {
        const Point2d& p0 = hull[i];
        const Point2d& p1 = hull[(i + 1) % n];
        const double ex = p1.x - p0.x;
        const double ey = p1.y - p0.y;
        const double len = std::hypot(ex, ey);
        if (len < 1e-8) continue;

        const double ux = ex / len;
        const double uy = ey / len;
        const double vx = -uy;
        const double vy = ux;

        double minU = 1e18, maxU = -1e18;
        double minV = 1e18, maxV = -1e18;
        for (const Point2d& p : hull) {
            const double pu = p.x * ux + p.y * uy;
            const double pv = p.x * vx + p.y * vy;
            minU = std::min(minU, pu);
            maxU = std::max(maxU, pu);
            minV = std::min(minV, pv);
            maxV = std::max(maxV, pv);
        }

        const double w = maxU - minU;
        const double h = maxV - minV;
        const double area = w * h;
        if (area < bestArea) {
            bestArea = area;
            const double cu = 0.5 * (minU + maxU);
            const double cv = 0.5 * (minV + maxV);
            best.w = w;
            best.h = h;
            best.angle = std::atan2(uy, ux);
            best.cx = cu * ux + cv * vx;
            best.cy = cu * uy + cv * vy;
        }
    }
    return best;
}

bool checkTrimmedUniformity(
    const uint8_t* rgba,
    int w,
    int h,
    double cx,
    double cy,
    double size,
    double& outSigmaMax
) {
    const double halfSize = 0.35 * size;
    const double step = std::max(1.0, halfSize / 4.0);

    struct Sample {
        double luma, r, g, b;
    };
    std::vector<Sample> samples;
    samples.reserve(25);

    for (int dy = -2; dy <= 2; ++dy) {
        for (int dx = -2; dx <= 2; ++dx) {
            const int px = static_cast<int>(std::llround(cx + dx * step * 0.6));
            const int py = static_cast<int>(std::llround(cy + dy * step * 0.6));
            if (px < 0 || px >= w || py < 0 || py >= h) continue;
            const size_t off = (static_cast<size_t>(py) * w + px) * 4;
            const double r = rgba[off + 0];
            const double g = rgba[off + 1];
            const double b = rgba[off + 2];
            const double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            samples.push_back({luma, r, g, b});
        }
    }

    if (samples.empty()) return false;

    std::sort(samples.begin(), samples.end(), [](const Sample& a, const Sample& b) {
        return a.luma < b.luma;
    });

    const int n = static_cast<int>(samples.size());
    const int trim = static_cast<int>(std::floor(n * 0.2));
    const int start = std::min(trim, n - 1);
    const int end = std::max(start + 1, n - trim);
    const int kept = std::max(1, end - start);

    double sr = 0.0, sg = 0.0, sb = 0.0;
    for (int i = start; i < end; ++i) {
        sr += samples[i].r;
        sg += samples[i].g;
        sb += samples[i].b;
    }
    const double mr = sr / kept;
    const double mg = sg / kept;
    const double mb = sb / kept;

    double vr = 0.0, vg = 0.0, vb = 0.0;
    for (int i = start; i < end; ++i) {
        const double dr = samples[i].r - mr;
        const double dg = samples[i].g - mg;
        const double db = samples[i].b - mb;
        vr += dr * dr;
        vg += dg * dg;
        vb += db * db;
    }

    outSigmaMax = std::sqrt(std::max({vr, vg, vb}) / static_cast<double>(kept));
    return outSigmaMax <= 32.0;
}

std::vector<PatchCandidate> extractScaleCandidates(
    const uint8_t* proxyRgba,
    const std::vector<uint8_t>& mask,
    int w,
    int h,
    int minArea,
    int maxArea
) {
    const size_t total = static_cast<size_t>(w) * h;
    std::vector<int> labels(total, 0);
    UnionFind uf;
    uf.makeSet(); // 0 = background

    // Pass 1: 4-connected labeling
    for (int y = 0; y < h; ++y) {
        const size_t row = static_cast<size_t>(y) * w;
        for (int x = 0; x < w; ++x) {
            const size_t idx = row + x;
            if (!mask[idx]) continue;

            const int left = (x > 0) ? labels[idx - 1] : 0;
            const int up = (y > 0) ? labels[idx - w] : 0;
            if (left == 0 && up == 0) {
                labels[idx] = uf.makeSet();
            } else if (left != 0 && up == 0) {
                labels[idx] = left;
            } else if (left == 0 && up != 0) {
                labels[idx] = up;
            } else {
                labels[idx] = uf.unite(left, up);
            }
        }
    }

    // Pass 2: resolve roots and remap sequentially
    const int numLabels = static_cast<int>(uf.parent.size());
    std::vector<int> rootToComp(numLabels, -1);
    int compCount = 0;
    for (int id = 1; id < numLabels; ++id) {
        const int r = uf.find(id);
        if (rootToComp[r] < 0) {
            rootToComp[r] = compCount++;
        }
        rootToComp[id] = rootToComp[r];
    }

    if (compCount == 0) return {};

    struct CompStats {
        int count = 0;
        int minX = 1e9, maxX = -1;
        int minY = 1e9, maxY = -1;
        std::vector<IntPt> perimeter;
    };
    std::vector<CompStats> comps(compCount);

    for (int y = 0; y < h; ++y) {
        const size_t row = static_cast<size_t>(y) * w;
        for (int x = 0; x < w; ++x) {
            const size_t idx = row + x;
            const int lbl = labels[idx];
            if (lbl == 0) continue;

            const int cid = rootToComp[lbl];
            CompStats& c = comps[cid];
            ++c.count;
            c.minX = std::min(c.minX, x);
            c.maxX = std::max(c.maxX, x);
            c.minY = std::min(c.minY, y);
            c.maxY = std::max(c.maxY, y);

            const bool onBoundary = (x == 0 || x == w - 1 || y == 0 || y == h - 1);
            const bool adjZero = onBoundary
                || !mask[idx - 1] || !mask[idx + 1]
                || !mask[idx - w] || !mask[idx + w];
            if (adjZero) {
                c.perimeter.push_back({x, y});
            }
        }
    }

    std::vector<PatchCandidate> candidates;
    for (const CompStats& c : comps) {
        if (c.count < minArea || c.count > maxArea) continue;
        const int bw = c.maxX - c.minX + 1;
        const int bh = c.maxY - c.minY + 1;
        if (std::min(bw, bh) < 6) continue;
        if (c.perimeter.size() < 4) continue;

        const size_t pLen = c.perimeter.size();
        const size_t step = std::max<size_t>(1, (pLen + 399) / 400);
        std::vector<Point2d> subPts;
        subPts.reserve(std::min<size_t>(400, pLen));
        for (size_t i = 0; i < pLen; i += step) {
            subPts.push_back({static_cast<double>(c.perimeter[i].x), static_cast<double>(c.perimeter[i].y)});
        }

        std::vector<Point2d> hull = convexHullMonotoneChain(subPts);
        if (hull.size() < 4) continue;

        const double hullArea = shoelaceArea(hull);
        if (hullArea < minArea) continue;

        const ObbResult obb = minAreaObb(hull);
        if (std::min(obb.w, obb.h) < 6.0) continue;
        const double aspect = std::max(obb.w, obb.h) / std::min(obb.w, obb.h);
        if (aspect > 1.55) continue;

        const double rect = hullArea / (obb.w * obb.h);
        if (rect < 0.78) continue;

        const double solidity = static_cast<double>(c.count) / hullArea;
        if (solidity < 0.56) continue;

        const double size = 0.5 * (obb.w + obb.h);
        double sigmaMax = 0.0;
        if (!checkTrimmedUniformity(proxyRgba, w, h, obb.cx, obb.cy, size, sigmaMax)) continue;

        candidates.push_back({obb.cx, obb.cy, size, obb.w, obb.h, obb.angle, sigmaMax});
    }

    return candidates;
}

struct LatticeHypothesis {
    int inlierCount = 0;
    double meanResidual = 1e9;
    std::array<Point2d, 4> normCorners{};
};

std::vector<std::array<Point2d, 4>> buildLatticeHypotheses(
    const std::vector<PatchCandidate>& cands,
    int proxyW,
    int proxyH
) {
    const int n = static_cast<int>(cands.size());
    if (n < 6) return {};

    // 1. Neighbor Graph
    std::vector<std::vector<int>> adj(n);
    for (int i = 0; i < n; ++i) {
        for (int j = i + 1; j < n; ++j) {
            const double minS = std::min(cands[i].size, cands[j].size);
            const double maxS = std::max(cands[i].size, cands[j].size);
            if (maxS / minS > 1.55) continue;
            const double avgS = 0.5 * (cands[i].size + cands[j].size);
            const double d = std::hypot(cands[i].cx - cands[j].cx, cands[i].cy - cands[j].cy);
            if (d >= 1.02 * avgS && d <= 1.95 * avgS) {
                adj[i].push_back(j);
                adj[j].push_back(i);
            }
        }
    }

    // 2. Orthogonal Seed Triplets
    struct SeedTriplet {
        int i, u, v;
        double score;
    };
    std::vector<SeedTriplet> seeds;

    for (int i = 0; i < n; ++i) {
        const auto& nbrs = adj[i];
        if (nbrs.size() < 2) continue;
        for (size_t a = 0; a < nbrs.size(); ++a) {
            const int u = nbrs[a];
            const double dxu = cands[u].cx - cands[i].cx;
            const double dyu = cands[u].cy - cands[i].cy;
            const double du = std::hypot(dxu, dyu);
            const double thu = std::atan2(dyu, dxu);

            for (size_t b = a + 1; b < nbrs.size(); ++b) {
                const int v = nbrs[b];
                const double dxv = cands[v].cx - cands[i].cx;
                const double dyv = cands[v].cy - cands[i].cy;
                const double dv = std::hypot(dxv, dyv);
                const double thv = std::atan2(dyv, dxv);

                double dTheta = std::abs(thv - thu);
                if (dTheta > kPi) dTheta = 2.0 * kPi - dTheta;
                const double dThetaDeg = dTheta * 180.0 / kPi;
                if (dThetaDeg < 55.0 || dThetaDeg > 125.0) continue;

                const double pitchRatio = std::max(du, dv) / std::min(du, dv);
                if (pitchRatio > 1.4) continue;

                const double score = static_cast<double>(adj[i].size() + adj[u].size() + adj[v].size())
                    - 2.0 * std::abs(dTheta - 0.5 * kPi);
                seeds.push_back({i, u, v, score});
            }
        }
    }

    std::sort(seeds.begin(), seeds.end(), [](const SeedTriplet& a, const SeedTriplet& b) {
        return a.score > b.score;
    });
    if (seeds.size() > 50) seeds.resize(50);

    std::vector<LatticeHypothesis> hypotheses;
    std::set<std::array<int, 8>> seenSignatures;

    const int dirs[4][2] = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    // 3. BFS Lattice Growth
    for (const SeedTriplet& seed : seeds) {
        const Point2d ci{cands[seed.i].cx, cands[seed.i].cy};
        const Point2d cu{cands[seed.u].cx, cands[seed.u].cy};
        const Point2d cv{cands[seed.v].cx, cands[seed.v].cy};

        const double cross = (cu.x - ci.x) * (cv.y - ci.y) - (cu.y - ci.y) * (cv.x - ci.x);
        const int xNbr = (cross >= 0.0) ? seed.u : seed.v;
        const int yNbr = (cross >= 0.0) ? seed.v : seed.u;

        const Point2d baseVecX{cands[xNbr].cx - ci.x, cands[xNbr].cy - ci.y};
        const Point2d baseVecY{cands[yNbr].cx - ci.x, cands[yNbr].cy - ci.y};
        const double basePitch = 0.5 * (std::hypot(baseVecX.x, baseVecX.y) + std::hypot(baseVecY.x, baseVecY.y));
        if (basePitch < 4.0) continue;

        std::map<std::pair<int, int>, int> placedMap;
        std::vector<bool> usedCand(n, false);
        std::queue<std::pair<int, int>> bfs;

        auto placeNode = [&](int gx, int gy, int cid) {
            placedMap[{gx, gy}] = cid;
            usedCand[cid] = true;
            bfs.push({gx, gy});
        };

        placeNode(0, 0, seed.i);
        placeNode(1, 0, xNbr);
        placeNode(0, 1, yNbr);

        while (!bfs.empty() && placedMap.size() < 32) {
            const auto [gx, gy] = bfs.front();
            bfs.pop();
            const int curCid = placedMap[{gx, gy}];
            const Point2d pCur{cands[curCid].cx, cands[curCid].cy};

            for (const auto& d : dirs) {
                if (placedMap.size() >= 32) break;
                const int dx = d[0], dy = d[1];
                const int ngx = gx + dx;
                const int ngy = gy + dy;
                if (placedMap.count({ngx, ngy})) continue;

                Point2d pPred{};
                auto itPrev = placedMap.find({gx - dx, gy - dy});
                if (itPrev != placedMap.end()) {
                    const Point2d pPrev{cands[itPrev->second].cx, cands[itPrev->second].cy};
                    pPred = {2.0 * pCur.x - pPrev.x, 2.0 * pCur.y - pPrev.y};
                } else {
                    auto itA = placedMap.find({gx + dy, gy - dx});
                    auto itB = placedMap.find({ngx + dy, ngy - dx});
                    if (itA != placedMap.end() && itB != placedMap.end()) {
                        const Point2d pA{cands[itA->second].cx, cands[itA->second].cy};
                        const Point2d pB{cands[itB->second].cx, cands[itB->second].cy};
                        pPred = {pCur.x + (pB.x - pA.x), pCur.y + (pB.y - pA.y)};
                    } else {
                        pPred = {
                            pCur.x + dx * baseVecX.x + dy * baseVecY.x,
                            pCur.y + dx * baseVecX.y + dy * baseVecY.y
                        };
                    }
                }

                int bestCid = -1;
                double bestDist = 0.38 * basePitch;
                for (int cid = 0; cid < n; ++cid) {
                    if (usedCand[cid]) continue;
                    const double sizeRatio = std::max(cands[cid].size, cands[curCid].size)
                        / std::min(cands[cid].size, cands[curCid].size);
                    if (sizeRatio > 1.55) continue;
                    const double dist = std::hypot(cands[cid].cx - pPred.x, cands[cid].cy - pPred.y);
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestCid = cid;
                    }
                }
                if (bestCid >= 0) {
                    placeNode(ngx, ngy, bestCid);
                }
            }
        }

        if (placedMap.size() < 8) continue;

        int minGx = 1e9, maxGx = -1e9, minGy = 1e9, maxGy = -1e9;
        for (const auto& kv : placedMap) {
            minGx = std::min(minGx, kv.first.first);
            maxGx = std::max(maxGx, kv.first.first);
            minGy = std::min(minGy, kv.first.second);
            maxGy = std::max(maxGy, kv.first.second);
        }
        const int spanX = maxGx - minGx + 1;
        const int spanY = maxGy - minGy + 1;

        std::vector<std::pair<int, int>> configs;
        if (spanX <= 6 && spanY <= 4) configs.emplace_back(6, 4);
        if (spanX <= 4 && spanY <= 6) configs.emplace_back(4, 6);
        if (configs.empty()) {
            if (spanX >= 5 && spanY >= 3) configs.emplace_back(6, 4);
            if (spanX >= 3 && spanY >= 5) configs.emplace_back(4, 6);
        }

        for (const auto& [cols, rows] : configs) {
            std::vector<int> shiftsX = {0};
            if (spanX < cols) shiftsX.push_back(cols - spanX);
            std::vector<int> shiftsY = {0};
            if (spanY < rows) shiftsY.push_back(rows - spanY);

            for (int sx : shiftsX) {
                for (int sy : shiftsY) {
                    std::vector<Point2d> srcPts, dstPts;
                    for (const auto& kv : placedMap) {
                        const int gx = kv.first.first - minGx + sx;
                        const int gy = kv.first.second - minGy + sy;
                        if (gx >= 0 && gx < cols && gy >= 0 && gy < rows) {
                            srcPts.push_back({gx + 0.5, gy + 0.5});
                            dstPts.push_back({cands[kv.second].cx, cands[kv.second].cy});
                        }
                    }
                    if (srcPts.size() < 8) continue;

                    Homography hInit;
                    if (!computeHomographyDlt(srcPts, dstPts, hInit)) continue;

                    // Inlier re-association across all cols*rows cells
                    std::vector<bool> reUsed(n, false);
                    std::vector<Point2d> refSrc, refDst;
                    double residualSum = 0.0;
                    const double reAssocMax = 0.35 * basePitch;

                    for (int gy = 0; gy < rows; ++gy) {
                        for (int gx = 0; gx < cols; ++gx) {
                            const Point2d proj = applyHomography(hInit, gx + 0.5, gy + 0.5);
                            int bestCid = -1;
                            double bestDist = reAssocMax;
                            for (int cid = 0; cid < n; ++cid) {
                                if (reUsed[cid]) continue;
                                const double d = std::hypot(cands[cid].cx - proj.x, cands[cid].cy - proj.y);
                                if (d < bestDist) {
                                    bestDist = d;
                                    bestCid = cid;
                                }
                            }
                            if (bestCid >= 0) {
                                reUsed[bestCid] = true;
                                refSrc.push_back({gx + 0.5, gy + 0.5});
                                refDst.push_back({cands[bestCid].cx, cands[bestCid].cy});
                                residualSum += bestDist;
                            }
                        }
                    }

                    if (refSrc.size() < 8) continue;

                    Homography hRefined;
                    if (!computeHomographyDlt(refSrc, refDst, hRefined)) continue;

                    const double invW = 1.0 / static_cast<double>(proxyW);
                    const double invH = 1.0 / static_cast<double>(proxyH);
                    const Point2d p0 = applyHomography(hRefined, 0.0, 0.0);
                    const Point2d p1 = applyHomography(hRefined, static_cast<double>(cols), 0.0);
                    const Point2d p2 = applyHomography(hRefined, static_cast<double>(cols), static_cast<double>(rows));
                    const Point2d p3 = applyHomography(hRefined, 0.0, static_cast<double>(rows));

                    std::array<Point2d, 4> normCorners = {{
                        {p0.x * invW, p0.y * invH},
                        {p1.x * invW, p1.y * invH},
                        {p2.x * invW, p2.y * invH},
                        {p3.x * invW, p3.y * invH}
                    }};

                    bool outOfRange = false;
                    for (const auto& c : normCorners) {
                        if (c.x < -0.25 || c.x > 1.25 || c.y < -0.25 || c.y > 1.25) {
                            outOfRange = true;
                            break;
                        }
                    }
                    if (outOfRange) continue;

                    const double areaCross = std::abs(
                        (normCorners[1].x - normCorners[0].x) * (normCorners[2].y - normCorners[0].y)
                        - (normCorners[1].y - normCorners[0].y) * (normCorners[2].x - normCorners[0].x)
                    );
                    if (areaCross < 0.002) continue;

                    // Deduplicate by sorted quantized corners
                    std::array<Point2d, 4> sortedCorners = normCorners;
                    std::sort(sortedCorners.begin(), sortedCorners.end(), [](const Point2d& a, const Point2d& b) {
                        return (a.x < b.x) || (a.x == b.x && a.y < b.y);
                    });
                    std::array<int, 8> sig{};
                    for (int k = 0; k < 4; ++k) {
                        sig[k * 2 + 0] = static_cast<int>(std::llround(sortedCorners[k].x * 40.0));
                        sig[k * 2 + 1] = static_cast<int>(std::llround(sortedCorners[k].y * 40.0));
                    }
                    if (!seenSignatures.insert(sig).second) continue;

                    const int inlierCount = static_cast<int>(refSrc.size());
                    const double meanRes = residualSum / static_cast<double>(inlierCount);
                    hypotheses.push_back({inlierCount, meanRes, normCorners});
                }
            }
        }
    }

    std::sort(hypotheses.begin(), hypotheses.end(), [](const LatticeHypothesis& a, const LatticeHypothesis& b) {
        if (a.inlierCount != b.inlierCount) return a.inlierCount > b.inlierCount;
        return a.meanResidual < b.meanResidual;
    });
    if (hypotheses.size() > 12) hypotheses.resize(12);

    std::vector<std::array<Point2d, 4>> out;
    out.reserve(hypotheses.size());
    for (const auto& h : hypotheses) out.push_back(h.normCorners);
    return out;
}

std::vector<std::array<Point2d, 4>> buildDarkBorderFallbackQuads(
    const std::vector<uint8_t>& gray,
    const std::vector<double>& integral,
    int w,
    int h
) {
    const int radius = std::max(40, static_cast<int>(std::llround(0.14 * std::max(w, h))));
    std::vector<uint8_t> mask;
    adaptiveThreshold(gray, integral, w, h, radius, 8.0, true, mask);

    const size_t total = static_cast<size_t>(w) * h;
    std::vector<uint8_t> visited(total, 0);
    const double minArea = 0.04 * total;
    const double maxArea = 0.85 * total;

    std::vector<std::array<Point2d, 4>> quads;
    std::vector<IntPt> queue;
    queue.reserve(4096);

    for (size_t start = 0; start < total; start += 4) {
        if (!mask[start] || visited[start]) continue;

        queue.clear();
        size_t head = 0;
        visited[start] = 1;
        queue.push_back({static_cast<int>(start % w), static_cast<int>(start / w)});

        int minX = w, maxX = -1, minY = h, maxY = -1;
        while (head < queue.size()) {
            const IntPt p = queue[head++];
            minX = std::min(minX, p.x);
            maxX = std::max(maxX, p.x);
            minY = std::min(minY, p.y);
            maxY = std::max(maxY, p.y);

            const int nx[4] = {p.x - 1, p.x + 1, p.x, p.x};
            const int ny[4] = {p.y, p.y, p.y - 1, p.y + 1};
            for (int k = 0; k < 4; ++k) {
                if (nx[k] < 0 || nx[k] >= w || ny[k] < 0 || ny[k] >= h) continue;
                const size_t nIdx = static_cast<size_t>(ny[k]) * w + nx[k];
                if (mask[nIdx] && !visited[nIdx]) {
                    visited[nIdx] = 1;
                    queue.push_back({nx[k], ny[k]});
                }
            }
        }

        const double count = static_cast<double>(queue.size());
        if (count < minArea || count > maxArea) continue;

        const double bw = static_cast<double>(maxX - minX + 1);
        const double bh = static_cast<double>(maxY - minY + 1);
        const double aspect = std::max(bw, bh) / std::max(1.0, std::min(bw, bh));
        if (aspect < 1.2 || aspect > 1.9) continue;

        const double fill = count / (bw * bh);
        if (fill < 0.55) continue;

        const double margins[2] = {0.05, 0.09};
        for (double m : margins) {
            if (quads.size() >= 6) break;
            const double x0 = (minX + bw * m) / w;
            const double x1 = (maxX - bw * m) / w;
            const double y0 = (minY + bh * m) / h;
            const double y1 = (maxY - bh * m) / h;
            quads.push_back({{
                {x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}
            }});
        }
        if (quads.size() >= 6) break;
    }

    return quads;
}

} // namespace

void rotateRgbaClockwise(
    const uint8_t* srcRgba,
    int srcW,
    int srcH,
    int rotationDegrees,
    std::vector<uint8_t>& outRgba,
    int& outW,
    int& outH
) {
    const int rot = ((rotationDegrees % 360) + 360) % 360;
    if (rot == 0) {
        outW = srcW;
        outH = srcH;
        outRgba.assign(srcRgba, srcRgba + static_cast<size_t>(srcW) * srcH * 4);
        return;
    }

    if (rot == 90) {
        outW = srcH;
        outH = srcW;
        outRgba.resize(static_cast<size_t>(outW) * outH * 4);
        for (int y = 0; y < srcH; ++y) {
            for (int x = 0; x < srcW; ++x) {
                const int dx = srcH - 1 - y;
                const int dy = x;
                const size_t srcOff = (static_cast<size_t>(y) * srcW + x) * 4;
                const size_t dstOff = (static_cast<size_t>(dy) * outW + dx) * 4;
                outRgba[dstOff + 0] = srcRgba[srcOff + 0];
                outRgba[dstOff + 1] = srcRgba[srcOff + 1];
                outRgba[dstOff + 2] = srcRgba[srcOff + 2];
                outRgba[dstOff + 3] = srcRgba[srcOff + 3];
            }
        }
    } else if (rot == 180) {
        outW = srcW;
        outH = srcH;
        outRgba.resize(static_cast<size_t>(outW) * outH * 4);
        for (int y = 0; y < srcH; ++y) {
            for (int x = 0; x < srcW; ++x) {
                const int dx = srcW - 1 - x;
                const int dy = srcH - 1 - y;
                const size_t srcOff = (static_cast<size_t>(y) * srcW + x) * 4;
                const size_t dstOff = (static_cast<size_t>(dy) * outW + dx) * 4;
                outRgba[dstOff + 0] = srcRgba[srcOff + 0];
                outRgba[dstOff + 1] = srcRgba[srcOff + 1];
                outRgba[dstOff + 2] = srcRgba[srcOff + 2];
                outRgba[dstOff + 3] = srcRgba[srcOff + 3];
            }
        }
    } else { // 270
        outW = srcH;
        outH = srcW;
        outRgba.resize(static_cast<size_t>(outW) * outH * 4);
        for (int y = 0; y < srcH; ++y) {
            for (int x = 0; x < srcW; ++x) {
                const int dx = y;
                const int dy = srcW - 1 - x;
                const size_t srcOff = (static_cast<size_t>(y) * srcW + x) * 4;
                const size_t dstOff = (static_cast<size_t>(dy) * outW + dx) * 4;
                outRgba[dstOff + 0] = srcRgba[srcOff + 0];
                outRgba[dstOff + 1] = srcRgba[srcOff + 1];
                outRgba[dstOff + 2] = srcRgba[srcOff + 2];
                outRgba[dstOff + 3] = srcRgba[srcOff + 3];
            }
        }
    }
}

DetectAndSolveOutput detectAndSolveUpright(
    const uint8_t* rgba,
    int width,
    int height,
    CardLayout preferredLayout
) {
    DetectAndSolveOutput out;
    if (rgba == nullptr || width < 16 || height < 16) return out;

    // 1. Proxy downsample & integral image
    std::vector<uint8_t> proxyRgba;
    int pw = 0, ph = 0;
    areaBoxDownsample(rgba, width, height, proxyRgba, pw, ph);

    std::vector<uint8_t> gray;
    std::vector<double> integral;
    buildGrayAndIntegral(proxyRgba.data(), pw, ph, gray, integral);

    // 2. Multi-scale candidate extraction
    const int maxDim = std::max(pw, ph);
    const int minArea = std::max(45, static_cast<int>(std::llround(0.00004 * pw * ph)));
    const int maxArea = static_cast<int>(std::llround(0.06 * pw * ph));

    struct ScaleSpec {
        int radius;
        double offset;
        bool erode;
    };
    const ScaleSpec scales[3] = {
        {std::max(10, static_cast<int>(std::llround(0.015 * maxDim))), 5.0, false},
        {std::max(24, static_cast<int>(std::llround(0.042 * maxDim))), 6.0, true},
        {std::max(52, static_cast<int>(std::llround(0.100 * maxDim))), 7.0, true}
    };

    std::vector<PatchCandidate> allCandidates;
    std::vector<uint8_t> maskRaw, maskEroded;

    for (const auto& sc : scales) {
        adaptiveThreshold(gray, integral, pw, ph, sc.radius, sc.offset, false, maskRaw);
        const std::vector<uint8_t>* activeMask = &maskRaw;
        if (sc.erode) {
            erode4Connected(maskRaw, pw, ph, maskEroded);
            activeMask = &maskEroded;
        }
        auto scaleCands = extractScaleCandidates(proxyRgba.data(), *activeMask, pw, ph, minArea, maxArea);
        allCandidates.insert(allCandidates.end(), scaleCands.begin(), scaleCands.end());
    }

    // Cross-scale deduplication
    std::sort(allCandidates.begin(), allCandidates.end(), [](const PatchCandidate& a, const PatchCandidate& b) {
        return a.sigmaMax < b.sigmaMax;
    });

    std::vector<PatchCandidate> deduped;
    deduped.reserve(allCandidates.size());
    for (const auto& c : allCandidates) {
        bool dup = false;
        for (const auto& k : deduped) {
            const double dist = std::hypot(c.cx - k.cx, c.cy - k.cy);
            const double minS = std::min(c.size, k.size);
            const double maxS = std::max(c.size, k.size);
            if (dist < 0.45 * minS && (maxS / minS) < 1.55) {
                dup = true;
                break;
            }
        }
        if (!dup) deduped.push_back(c);
    }

    // 3. Projective lattice hypotheses
    DisambiguationResult bestDisambig;
    bool hasAnyEval = false;

    if (deduped.size() >= 6) {
        const auto hypotheses = buildLatticeHypotheses(deduped, pw, ph);
        for (const auto& quad : hypotheses) {
            DisambiguationResult res = disambiguateAndScore(rgba, width, height, quad, preferredLayout, false);
            if (!hasAnyEval || (res.detected && !bestDisambig.detected) ||
                (res.detected == bestDisambig.detected && res.confidence > bestDisambig.confidence)) {
                bestDisambig = res;
                hasAnyEval = true;
            }
            if (res.detected && res.confidence > 0.88f) {
                break;
            }
        }
    }

    // 4. Fallback dark-border detector if no lattice hypothesis succeeded
    if (!bestDisambig.detected) {
        const auto fallbackQuads = buildDarkBorderFallbackQuads(gray, integral, pw, ph);
        for (const auto& quad : fallbackQuads) {
            DisambiguationResult res = disambiguateAndScore(rgba, width, height, quad, preferredLayout, false);
            if (!hasAnyEval || (res.detected && !bestDisambig.detected) ||
                (res.detected == bestDisambig.detected && res.confidence > bestDisambig.confidence)) {
                bestDisambig = res;
                hasAnyEval = true;
            }
            if (res.detected && res.confidence > 0.88f) {
                break;
            }
        }
    }

    if (hasAnyEval) {
        out.detected = bestDisambig.detected;
        out.confidence = bestDisambig.confidence;
        out.layout = bestDisambig.layout;
        out.corners = bestDisambig.corners;
        out.sampledSrgb = bestDisambig.sampledSrgb;
    }

    if (out.detected) {
        out.hasProfile = true;
        out.profile = solveCalibrationProfile(out.sampledSrgb, out.layout);
    }

    return out;
}

DetectAndSolveOutput solveWithManualCornersUpright(
    const uint8_t* rgba,
    int width,
    int height,
    const std::array<Point2d, 4>& normCorners,
    CardLayout preferredLayout
) {
    DetectAndSolveOutput out;
    if (rgba == nullptr || width < 16 || height < 16) return out;

    const DisambiguationResult res = disambiguateAndScore(rgba, width, height, normCorners, preferredLayout, true);
    out.detected = true;
    out.confidence = res.confidence;
    out.layout = res.layout;
    out.corners = res.corners;
    out.sampledSrgb = res.sampledSrgb;
    out.hasProfile = true;
    out.profile = solveCalibrationProfile(out.sampledSrgb, out.layout);
    return out;
}

} // namespace patchy
