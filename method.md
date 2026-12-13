# Calibration Card Detection & Color Correction Methodology

This document specifies the core computer-vision, colorimetric, solver, and per-pixel image-correction algorithms implemented in Patchy. It is written for an experienced developer re-implementing the pipeline in another language or framework, omitting UI, file-format, and browser-runtime plumbing.

---

## 1. Architectural Overview & Conventions

Patchy splits color calibration into two decoupled stages:

1. **Target Detection, Sampling, and Disambiguation:** Takes an 8-bit sRGB RGBA image (already normalized for EXIF orientation) and locates a 24-patch (`6 × 4`) color calibration card, returning canonical normalized corners `[TL, TR, BR, BL]`, the detected patch layout (`standard` or `flipped-1-3`), a detection confidence score, and 24 trimmed-mean sRGB `[0..255]` patch measurements.
2. **Profile Solving and Pixel Correction:** Takes the 24 sampled sRGB measurements and layout, fits a 3-channel linear white-balance gain vector, a 256-entry 1D neutral tone-curve LUT, and a `3 × 3` ridge-regularized Color Correction Matrix (CCM), and applies the resulting transform per pixel on CPU or GPU.

```
RGBA Image (EXIF-oriented, 8-bit sRGB)
  │
  ▼
[1. Proxy Downsample <= 1200px & Rec.709 Gray + Integral Image]
  │
  ├─► [Multi-Scale Adaptive Threshold + Erosion]
  │       └─► [4-CC Labeling -> Hull/OBB/Solidity -> 5x5 Trimmed Uniformity]
  │               └─► [Neighbor Graph -> Orthogonal Seeds -> BFS Lattice Growth]
  │                       └─► [Hartley DLT Homography + Inlier Re-association]
  │
  └─► (Fallback if no lattice succeeds) [Inverted Threshold Dark-Region Quads]
          │
          ▼
[2. Canonical Corner Disambiguation (4 Rotations × 2 Layouts)]
  │   └─► [13x13 Interior Grid Sampling (20%/20% Luma-Trimmed Mean)]
  │       └─► [Quick Neutral WB -> Post-WB CIEDE2000 + Gray Ramp Cost]
  │
  ▼  (24 sampled sRGB [0..255] patches + detected layout)
[3. Color Profile Solver]
  │   ├─► [A. Weighted Neutral White Balance Gains (gR, gG, gB)]
  │   ├─► [B. Fritsch-Carlson PCHIP 1D Neutral Tone LUT (256 entries)]
  │   └─► [C. Ridge-Regularized Weighted 3x3 CCM (lambda = 0.002)]
  │
  ▼  (CalibrationProfile: WB, Tone LUT, CCM)
[4. Per-Pixel Correction (CPU / GPU Fragment Shader)]
      sRGB -> Linear -> * WB -> [Optional 50/50 Tone LUT] -> CCM -> Soft-Clip -> sRGB -> Strength Blend
```

### Coordinate & Indexing Conventions

- **Pixel space:** Top-left origin `(0, 0)`, `+x` right, `+y` down, spanning `[0, W) × [0, H)`.
- **Normalized image space:** `[0, 1] × [0, 1]` where `(x_norm, y_norm) = (x_px / W, y_px / H)`.
- **Canonical card space:** `[0, 6] × [0, 4]` (6 columns × 4 rows). Cell `(col, row)` for `col ∈ {0..5}`, `row ∈ {0..3}` spans `[col, col + 1] × [row, row + 1]` with center `(col + 0.5, row + 0.5)` and row-major index `i = row * 6 + col ∈ {0..23}`.
- **Card corners:** Ordered `[TL, TR, BR, BL]` mapping to canonical coordinates `(0, 0)`, `(6, 0)`, `(6, 4)`, `(0, 4)`. In Y-down image coordinates, this winding is clockwise with positive 2D cross product `(TR - TL) × (BR - TL) > 0`.
  > **Important:** These corners bound the **`6 × 4` patch grid**, *not* the physical outer plastic bezel of the card.

---

## 2. Colorimetry Primitives & Reference Targets

### 2.1 24-Patch CIELAB (D50) Reference Table

Reference patch values are defined in **CIELAB** under **CIE D50 (2° standard observer)** in `6 × 4` row-major order:

| Index | Row | Col | Name | $L^*$ | $a^*$ | $b^*$ |
| :---: | :---: | :---: | :--- | :---: | :---: | :---: |
| 0 | 0 | 0 | Dark Skin | 38 | 14 | 16 |
| 1 | 0 | 1 | Light Skin | 66 | 16 | 18 |
| 2 | 0 | 2 | Blue Sky | 50 | -5 | -22 |
| 3 | 0 | 3 | Foliage | 43 | -14 | 21 |
| 4 | 0 | 4 | Blue Flower | 55 | 9 | -25 |
| 5 | 0 | 5 | Bluish Green | 71 | -32 | 0 |
| 6 | 1 | 0 | Orange | 62 | 34 | 60 |
| 7 | 1 | 1 | Purplish Blue | 40 | 9 | -43 |
| 8 | 1 | 2 | Moderate Red | 52 | 48 | 17 |
| 9 | 1 | 3 | Purple | 31 | 21 | -21 |
| 10 | 1 | 4 | Yellow Green | 72 | -23 | 57 |
| 11 | 1 | 5 | Orange Yellow | 73 | 19 | 68 |
| 12 | 2 | 0 | Dark Blue | 29 | 19 | -54 |
| 13 | 2 | 1 | Green | 55 | -39 | 33 |
| 14 | 2 | 2 | Red | 42 | 57 | 29 |
| 15 | 2 | 3 | Yellow | 82 | 4 | 79 |
| 16 | 2 | 4 | Magenta | 51 | 50 | -13 |
| 17 | 2 | 5 | Cyan | 50 | -28 | -29 |
| 18 | 3 | 0 | White | 96 | 0 | 0 |
| 19 | 3 | 1 | Neutral 8 | 81 | 0 | 0 |
| 20 | 3 | 2 | Neutral 6.5 | 66 | 0 | 0 |
| 21 | 3 | 3 | Neutral 5 | 52 | 0 | 0 |
| 22 | 3 | 4 | Neutral 3.5 | 35 | 0 | 0 |
| 23 | 3 | 5 | Black | 20 | 0 | 0 |

### 2.2 Card Layouts (`standard` vs. `flipped-1-3`)

Two physical patch arrangements are supported:
- **`standard`:** Uses the table above directly (`srcCol = col`).
- **`flipped-1-3`** (e.g., Datacolor SpyderCHECKR 24): 0-based rows `0` and `2` (1-based Rows 1 and 3) are mirrored horizontally, while rows `1` and `3` remain unchanged:
  $$\text{srcCol} = \begin{cases} 5 - \text{col}, & \text{if layout} = \texttt{flipped-1-3} \text{ and } \text{row} \in \{0, 2\} \\ \text{col}, & \text{otherwise} \end{cases}$$

### 2.3 Reference White Points & Matrices

All white points use the CIE 1931 2° standard observer:
$$\text{D50} = \begin{bmatrix} 0.96422 \\ 1.00000 \\ 0.82521 \end{bmatrix}, \qquad \text{D65} = \begin{bmatrix} 0.95047 \\ 1.00000 \\ 1.08883 \end{bmatrix}$$

**IEC 61966-2-1 Linear sRGB $\leftrightarrow$ XYZ (D65):**
$$M_{\text{sRGB}\to\text{XYZ}_{\text{D65}}} = \begin{bmatrix} 0.4124564 & 0.3575761 & 0.1804375 \\ 0.2126729 & 0.7151522 & 0.0721750 \\ 0.0193339 & 0.1191920 & 0.9503041 \end{bmatrix}$$
$$M_{\text{XYZ}_{\text{D65}}\to\text{sRGB}} = \left(M_{\text{sRGB}\to\text{XYZ}_{\text{D65}}}\right)^{-1}$$

**Bradford Chromatic Adaptation ($\text{D50} \leftrightarrow \text{D65}$):**
$$M_{\text{Bradford}} = \begin{bmatrix} 0.8951 & 0.2664 & -0.1614 \\ -0.7502 & 1.7135 & 0.0367 \\ 0.0389 & -0.0685 & 1.0296 \end{bmatrix}$$

Given source white $W_s$ and destination white $W_d$, compute cone responses $\rho_s = M_{\text{Bradford}} W_s$ and $\rho_d = M_{\text{Bradford}} W_d$:
$$M_{\text{D50}\to\text{D65}} = M_{\text{Bradford}}^{-1} \cdot \operatorname{diag}\!\left(\frac{\rho_{d,0}}{\rho_{s,0}}, \frac{\rho_{d,1}}{\rho_{s,1}}, \frac{\rho_{d,2}}{\rho_{s,2}}\right) \cdot M_{\text{Bradford}}$$
$$M_{\text{D65}\to\text{D50}} = \left(M_{\text{D50}\to\text{D65}}\right)^{-1}$$

### 2.4 sRGB Companding & CIELAB Conversions

**Inverse sRGB companding (`srgbToLinear`, $c \in [0, 1]$):**
$$f_{\text{lin}}(c) = \begin{cases} 0, & c \le 0 \\ c / 12.92, & 0 < c \le 0.04045 \\ \left(\dfrac{c + 0.055}{1.055}\right)^{2.4}, & c > 0.04045 \end{cases}$$

**Forward sRGB companding (`linearToSrgb`, $c \in \mathbb{R}$):**
$$f_{\text{sRGB}}(c) = \begin{cases} 0, & c \le 0 \\ 12.92\,c, & 0 < c \le 0.0031308 \\ \min\!\left(1,\; 1.055\,c^{1/2.4} - 0.055\right), & c > 0.0031308 \end{cases}$$

**CIELAB $\leftrightarrow$ XYZ (D50)** using $\varepsilon = 216 / 24389$ and $\kappa = 24389 / 27$:
$$f_{\text{lab}}(t) = \begin{cases} \sqrt[3]{t}, & t > \varepsilon \\ (\kappa t + 16) / 116, & t \le \varepsilon \end{cases}, \qquad f_{\text{lab}}^{-1}(f) = \begin{cases} f^3, & f^3 > \varepsilon \\ (116 f - 16) / \kappa, & f^3 \le \varepsilon \end{cases}$$

- **$\text{XYZ}_{\text{D50}} \to \text{Lab}$:** $f_x = f_{\text{lab}}(X / X_n)$, $f_y = f_{\text{lab}}(Y / Y_n)$, $f_z = f_{\text{lab}}(Z / Z_n)$, then $L^* = 116 f_y - 16$, $a^* = 500(f_x - f_y)$, $b^* = 200(f_y - f_z)$.
- **$\text{Lab} \to \text{XYZ}_{\text{D50}}$:** $f_y = (L^* + 16)/116$, $f_x = a^*/500 + f_y$, $f_z = f_y - b^*/200$, then $[X, Y, Z]^T = [f_{\text{lab}}^{-1}(f_x) X_n,\; f_{\text{lab}}^{-1}(f_y) Y_n,\; f_{\text{lab}}^{-1}(f_z) Z_n]^T$.

**Reference target derivation:**
$$\text{Lab (D50)} \longrightarrow \text{XYZ (D50)} \xrightarrow{M_{\text{D50}\to\text{D65}}} \text{XYZ (D65)} \xrightarrow{M_{\text{XYZ}_{\text{D65}}\to\text{sRGB}}} \text{targetLinearRgb}$$
Note that `targetLinearRgb` is **not clamped** to `[0, 1]` (e.g., strongly saturated cyan/blue targets may have slight negative out-of-gamut components) so the CCM least-squares regression remains unbiased. `targetSrgb` clamps each linear component to `[0, 1]` before applying $255 \cdot f_{\text{sRGB}}(\cdot)$.

### 2.5 Exact CIEDE2000 Color Difference ($\Delta E_{2000}$)

Implemented per Sharma, Wu, and Dalal (2005) with parametric factors $k_L = k_C = k_H = 1$:

Given $(L_1^*, a_1^*, b_1^*)$ and $(L_2^*, a_2^*, b_2^*)$:
1. $C_i = \sqrt{a_i^{*2} + b_i^{*2}}$, $\bar{C} = \frac{1}{2}(C_1 + C_2)$, $G = 0.5\left(1 - \sqrt{\frac{\bar{C}^7}{\bar{C}^7 + 25^7}}\right)$.
2. $a_i' = (1 + G) a_i^*$, $C_i' = \sqrt{a_i'^2 + b_i^{*2}}$.
3. Hue angles in degrees $h_i' \in [0, 360)$: if $C_i' = 0$, $h_i' = 0$; else $\operatorname{atan2}(b_i^*, a_i') \cdot \frac{180}{\pi} \bmod 360$.
4. Differences: $\Delta L' = L_2^* - L_1^*$, $\Delta C' = C_2' - C_1'$, and for $C_1' C_2' \ne 0$:
   $$\Delta h' = \begin{cases} h_2' - h_1', & |h_2' - h_1'| \le 180 \\ (h_2' - h_1') - 360, & h_2' - h_1' > 180 \\ (h_2' - h_1') + 360, & h_2' - h_1' < -180 \end{cases}, \qquad \Delta H' = 2\sqrt{C_1' C_2'}\sin\!\left(\frac{\Delta h'}{2} \cdot \frac{\pi}{180}\right)$$
   (if $C_1' C_2' = 0$, $\Delta h' = 0$ and $\Delta H' = 0$).
5. Averages: $\bar{L}' = \frac{1}{2}(L_1^* + L_2^*)$, $\bar{C}' = \frac{1}{2}(C_1' + C_2')$, and:
   $$\bar{h}' = \begin{cases} h_1' + h_2', & C_1' C_2' = 0 \\ \frac{1}{2}(h_1' + h_2'), & |h_1' - h_2'| \le 180 \\ \frac{1}{2}(h_1' + h_2' + 360), & |h_1' - h_2'| > 180 \text{ and } h_1' + h_2' < 360 \\ \frac{1}{2}(h_1' + h_2' - 360), & \text{otherwise} \end{cases}$$
6. Weighting functions (angles in degrees inside cosines/sines):
   $$T = 1 - 0.17\cos(\bar{h}' - 30^\circ) + 0.24\cos(2\bar{h}') + 0.32\cos(3\bar{h}' + 6^\circ) - 0.20\cos(4\bar{h}' - 63^\circ)$$
   $$\Delta\theta = 30 \exp\!\left(-\left(\frac{\bar{h}' - 275}{25}\right)^2\right), \quad R_C = 2\sqrt{\frac{\bar{C}'^7}{\bar{C}'^7 + 25^7}}, \quad R_T = -\sin(2\Delta\theta^\circ) R_C$$
   $$S_L = 1 + \frac{0.015(\bar{L}' - 50)^2}{\sqrt{20 + (\bar{L}' - 50)^2}}, \quad S_C = 1 + 0.045\,\bar{C}', \quad S_H = 1 + 0.015\,\bar{C}' T$$
7. Final metric:
   $$\Delta E_{2000} = \sqrt{\left(\frac{\Delta L'}{S_L}\right)^2 + \left(\frac{\Delta C'}{S_C}\right)^2 + \left(\frac{\Delta H'}{S_H}\right)^2 + R_T \left(\frac{\Delta C'}{S_C}\right)\left(\frac{\Delta H'}{S_H}\right)}$$

---

## 3. Stage 1: Calibration Card Detection

Real-world calibration photos present two opposing failure modes for classic contour detectors: (a) close-up cards with dark bezels on dark surfaces (weak outer card contrast), and (b) cards occupying only ~10% of a cluttered scene. Patchy therefore uses a **patch-first** pipeline that finds individual uniform quadrilateral patches across multiple spatial scales and groups them into a projective `6 × 4` or `4 × 6` lattice.

### 3.1 Proxy Downsampling & Preprocessing

1. **Area-averaged box downsampling (`maxDim = 1200`):**
   If $\max(W, H) > 1200$, scale $s = 1200 / \max(W, H)$, target dimensions $W_d = \max(1, \operatorname{round}(W \cdot s))$, $H_d = \max(1, \operatorname{round}(H \cdot s))$. Each output pixel `(dx, dy)` averages the RGBA box `sx ∈ [floor(dx * W/W_d), min(W, max(sx0 + 1, ceil((dx+1) * W/W_d))))` and `sy ∈ [floor(dy * H/H_d), min(H, max(sy0 + 1, ceil((dy+1) * H/H_d))))`, rounded to integer bytes.
2. **Grayscale:** Rec. 709 luma rounded to `uint8`:
   $$Y = \operatorname{round}(0.2126\,R + 0.7152\,G + 0.0722\,B)$$
3. **2D Integral Image:** `(W + 1) × (H + 1)` 64-bit float summed-area table $I$ with 1-pixel zero top/left padding so any inclusive box `[x0, x1) × [y0, y1)` has sum $I[y_1, x_1] - I[y_0, x_1] - I[y_1, x_0] + I[y_0, x_0]$.
4. **Adaptive Box-Mean Thresholding:** For radius $r$ and offset $\delta$:
   - Clamp window to `[max(0, x - r), min(W, x + r + 1)) × [max(0, y - r), min(H, y + r + 1))`.
   - Compute `mean = sum / area`.
   - Foreground is `1` if `gray > mean - delta` (when `invert = false`) or `gray < mean - delta` (when `invert = true`).
5. **1-px 4-Connected Erosion:** For interior pixels `(x ∈ [1, W-2], y ∈ [1, H-2])`, keep `1` iff pixel and its 4 cardinal neighbors are `1` (border pixels become `0`). This breaks thin gutters connecting adjacent patches.

### 3.2 Multi-Scale Patch Candidate Extraction

Run adaptive thresholding (`invert = false`) at three scales with $D = \max(W, H)$:

| Scale | Radius $r$ | Offset $\delta$ | 1-px Erode? |
| :--- | :--- | :---: | :---: |
| Fine | $\max(10, \operatorname{round}(0.015 D))$ | 5 | No |
| Medium | $\max(24, \operatorname{round}(0.042 D))$ | 6 | Yes |
| Coarse | $\max(52, \operatorname{round}(0.100 D))$ | 7 | Yes |

Area bounds: $\text{minArea} = \max(45, \operatorname{round}(0.00004 \cdot W \cdot H))$, $\text{maxArea} = \operatorname{round}(0.06 \cdot W \cdot H)$.

For each scale's binary mask:
1. **4-Connected Component Labeling:** Two-pass union-find (with path halving) accumulating pixel `count`, axis-aligned bounding box `[minX..maxX, minY..maxY]`, and `perimeterPts` (pixels on image boundary or adjacent in 4-neighborhood to a `0` pixel).
2. **Geometric Filtering:**
   - Reject if `count < minArea` or `count > maxArea`, `min(bw, bh) < 6`, or `perimeterPts.length < 4`.
   - Uniformly stride-subsample `perimeterPts` to at most 400 points (`step = ceil(len / 400)`).
   - Compute the **convex hull** (Andrew's monotone chain, discarding collinear points with `cross <= 0`). Reject if `hull.length < 4` or shoelace `hullArea < minArea`.
   - Compute the **minimum-area oriented bounding box (OBB)** by testing edge-aligned axes `(ux, uy)` for every edge of `hull` and picking the axis pair minimizing `w * h`. Extract `(w, h, angle, cx, cy)`.
   - Require `min(w, h) >= 6` and `aspect = max(w, h) / min(w, h) <= 1.55`.
   - **Convex hull rectangularity:** `hullArea / (w * h) >= 0.78`.
   - **Pixel-to-hull solidity:** `count / hullArea >= 0.56`. Using the convex hull instead of raw pixel fill makes detection robust to printed labels/text inside patches (which punch holes in the binary mask without shrinking the hull).
3. **Trimmed Interior Color Uniformity:**
   - Define `size = 0.5 * (w + h)` and `halfSize = 0.35 * size`, `step = max(1, halfSize / 4)`.
   - Sample a `5 × 5` grid `(dx, dy ∈ {-2, -1, 0, 1, 2})` at `(round(cx + dx * step * 0.6), round(cy + dy * step * 0.6))`, skipping out-of-bounds pixels.
   - Sort samples by Rec. 709 luma (`0.2126 R + 0.7152 G + 0.0722 B`) and trim `floor(N * 0.2)` samples from both the darkest and brightest ends (retaining `slice(trim, max(trim + 1, N - trim))`).
   - Compute channel means `(mr, mg, mb)` and max-channel standard deviation:
     $$\sigma_{\max} = \sqrt{\frac{\max(\text{var}_R, \text{var}_G, \text{var}_B)}{\max(1, N_{\text{kept}})}}$$
   - Reject if $\sigma_{\max} > 32$.
4. **Cross-Scale Deduplication:**
   - Sort all candidates across the 3 scales ascending by $\sigma_{\max}$.
   - Greedily keep a candidate unless an already-kept candidate satisfies both:
     $$\operatorname{hypot}(c_x - k_x, c_y - k_y) < 0.45 \min(\text{size}_c, \text{size}_k) \quad \text{and} \quad \frac{\max(\text{size}_c, \text{size}_k)}{\min(\text{size}_c, \text{size}_k)} < 1.55$$

### 3.3 Projective Lattice Fitting

If fewer than `6` deduplicated candidates remain, skip straight to the fallback detector (§3.5).

1. **Neighbor Graph:** Connect pair `(i, j)` iff:
   $$\frac{\max(\text{size}_i, \text{size}_j)}{\min(\text{size}_i, \text{size}_j)} \le 1.55 \quad \text{and} \quad 1.02\,\bar{s} \le d_{ij} \le 1.95\,\bar{s}, \quad \bar{s} = \frac{\text{size}_i + \text{size}_j}{2}$$
2. **Orthogonal Seed Triplets `(i, u, v)`:** For every node `i` with `>= 2` neighbors and unordered neighbor pairs `(u, v)`:
   - Let $d_u, d_v$ and $\theta_u, \theta_v$ be the distances and angles from `i` to `u` and `v`.
   - Require angular separation $\Delta\theta \in [55^\circ, 125^\circ]$ and pitch ratio $\max(d_u, d_v) / \min(d_u, d_v) \le 1.4$.
   - Score: $\text{score} = \deg(i) + \deg(u) + \deg(v) - 2|\Delta\theta_{\text{rad}} - \pi/2|$.
   - Sort seeds descending by score and keep at most the **top 50** seeds.
3. **BFS Lattice Growth:** For each seed `(i, u, v)`:
   - Enforce a right-handed basis using the 2D cross product `(cu - ci) × (cv - ci)`: if `>= 0`, `xNbr = u, yNbr = v`; else swap.
   - Seed nodes `(i -> (0,0))`, `(xNbr -> (1,0))`, `(yNbr -> (0,1))` with `baseVecX = pos(xNbr) - pos(i)`, `baseVecY = pos(yNbr) - pos(i)`, and `basePitch = 0.5 * (|baseVecX| + |baseVecY|)`.
   - Perform BFS over placed nodes (capped at `placedMap.size < 32`), expanding in the 4 cardinal grid directions `(dx, dy) ∈ {(1,0), (-1,0), (0,1), (0,-1)}`. For each unoccupied target `(ngx, ngy) = (gx + dx, gy + dy)`:
     - **3-tier local prediction** (handles perspective foreshortening across the card):
       1. *Collinear finite difference:* if `(gx - dx, gy - dy)` is placed, $\mathbf{p}_{\text{pred}} = 2\,\mathbf{p}_{\text{cur}} - \mathbf{p}_{\text{prev}}$.
       2. *Orthogonal parallelogram transfer:* else if `A = (gx + dy, gy - dx)` and `B = (ngx + dy, ngy - dx)` are placed, $\mathbf{p}_{\text{pred}} = \mathbf{p}_{\text{cur}} + (\mathbf{p}_B - \mathbf{p}_A)$.
       3. *Seed basis fallback:* $\mathbf{p}_{\text{pred}} = \mathbf{p}_{\text{cur}} + dx\,\mathbf{v}_x + dy\,\mathbf{v}_y$.
     - Match the closest unused candidate within distance `< 0.38 * basePitch` and `sizeRatio <= 1.55`.
   - Require `placedMap.size >= 8`.
4. **Grid Dimension Alignment & Homography Refinement:**
   - Compute grid span `spanX = maxGx - minGx + 1`, `spanY = maxGy - minGy + 1`.
   - Select target `(cols, rows)` configurations:
     - Add `(6, 4)` if `spanX <= 6 && spanY <= 4`; add `(4, 6)` if `spanX <= 4 && spanY <= 6`.
     - If neither fits (e.g., an extra clutter node attached), add `(6, 4)` if `spanX >= 5 && spanY >= 3`, and `(4, 6)` if `spanX >= 3 && spanY >= 5`.
   - For each `(cols, rows)` config, test up to 2 unique shifts per axis: `shiftX ∈ {0, cols - spanX}` (when `spanX < cols`, else `{0}`) and `shiftY ∈ {0, rows - spanY}` (when `spanY < rows`, else `{0}`).
   - Collect point correspondences `(gx + 0.5, gy + 0.5) -> (cand.cx, cand.cy)` for nodes falling inside `[0, cols) × [0, rows)`. Require `>= 8` pairs and solve initial homography $H$ (§3.4).
   - **Inlier re-association:** Project all `cols * rows` canonical cell centers `(gx + 0.5, gy + 0.5)` through $H$. Greedily assign each cell to the closest unused candidate within `0.35 * basePitch`. Require `>= 8` inliers, accumulate `residualSum`, and refit $H$ from all refined inlier pairs.
   - Project canonical corners `(0, 0), (cols, 0), (cols, rows), (0, rows)` through $H$ and normalize by `(W, H)`.
   - Reject if any corner coordinate lies outside `[-0.25, 1.25]` or if `|(c1 - c0) × (c2 - c0)| < 0.002`.
   - Deduplicate hypotheses using a signature formed by sorting the 4 corners lexicographically (`x`, then `y`) and quantizing each coordinate as `round(coord * 40)`.
5. Sort surviving hypotheses by `inlierCount` descending, then `meanResidual = residualSum / inlierCount` ascending, and keep the **top 12**.

### 3.4 Hartley-Normalized DLT Homography

Given $N \ge 4$ point correspondences $\mathbf{x}_k = (x_k, y_k) \leftrightarrow \mathbf{u}_k = (u_k, v_k)$:

1. **Isotropic Point Normalization (`normalizePoints`)** for both source and destination sets:
   - Centroid $(\bar{x}, \bar{y}) = \frac{1}{N}\sum \mathbf{p}_k$, mean Euclidean distance from centroid $\bar{d} = \frac{1}{N}\sum \|\mathbf{p}_k - (\bar{x}, \bar{y})\|_2$.
   - Scale $s = \sqrt{2} / \bar{d}$ (or $1$ if $\bar{d} \le 10^{-8}$).
   - Normalization transform:
     $$T = \begin{bmatrix} s & 0 & -s\bar{x} \\ 0 & s & -s\bar{y} \\ 0 & 0 & 1 \end{bmatrix}$$
2. **Direct Linear Transform (DLT):** For each normalized pair $(\tilde{x}_k, \tilde{y}_k) \leftrightarrow (\tilde{u}_k, \tilde{v}_k)$, form two rows of $A \in \mathbb{R}^{2N \times 9}$:
   $$\mathbf{r}_{1,k} = [-\tilde{x}_k,\; -\tilde{y}_k,\; -1,\; 0,\; 0,\; 0,\; \tilde{u}_k \tilde{x}_k,\; \tilde{u}_k \tilde{y}_k,\; \tilde{u}_k]$$
   $$\mathbf{r}_{2,k} = [0,\; 0,\; 0,\; -\tilde{x}_k,\; -\tilde{y}_k,\; -1,\; \tilde{v}_k \tilde{x}_k,\; \tilde{v}_k \tilde{y}_k,\; \tilde{v}_k]$$
   Accumulate the symmetric `9 × 9` normal matrix $S = A^T A = \sum_k (\mathbf{r}_{1,k}^T \mathbf{r}_{1,k} + \mathbf{r}_{2,k}^T \mathbf{r}_{2,k})$.
3. **Smallest Eigenvector:** Find the unit eigenvector $\mathbf{h} \in \mathbb{R}^9$ corresponding to the smallest eigenvalue of $S$ (Patchy uses 25 sweeps of cyclic Jacobi rotations with off-diagonal convergence threshold $10^{-12}$; standard `SVD` on $A$ or `eigh` on $A^T A$ is equivalent). Reshape $\mathbf{h}$ into row-major $3 \times 3$ matrix $H_{\text{norm}}$.
4. **Denormalize:**
   $$H = T_{\text{dst}}^{-1} \, H_{\text{norm}} \, T_{\text{src}}$$
   Divide all entries by $H_{2,2}$ if $|H_{2,2}| > 10^{-8}$.
5. **Point Projection (`applyHomography`):**
   $$w = H_{2,0} x + H_{2,1} y + H_{2,2}, \qquad w_{\text{safe}} = \begin{cases} w, & |w| > 10^{-8} \\ 10^{-8}, & \text{otherwise} \end{cases}$$
   $$(x', y') = \left(\frac{H_{0,0} x + H_{0,1} y + H_{0,2}}{w_{\text{safe}}},\; \frac{H_{1,0} x + H_{1,1} y + H_{1,2}}{w_{\text{safe}}}\right)$$

### 3.5 Hypothesis Evaluation & Dark Outer-Border Fallback

1. Iterate through the top lattice hypotheses in order, running `disambiguateAndScore` (§4.2). Track the highest-confidence result and **early-exit** as soon as `detected == true && confidence > 0.88`.
2. **Fallback Outer-Quad Detector:** If no lattice hypothesis yields `detected == true`, search for a large dark card bezel:
   - Run inverted adaptive thresholding (`invert = true`) with `radius = max(40, round(0.14 * max(W, H)))`, `offset = 8`.
   - Scan pixels with stride 4 (`start += 4`) and run 4-connected BFS to extract connected dark regions.
   - Keep regions with pixel area $\in [0.04\,WH,\; 0.85\,WH]$, bounding-box aspect ratio $\in [1.2, 1.9]$, and bounding-box fill `count / (bw * bh) >= 0.55`.
   - For each valid bounding box, generate two inset axis-aligned quads at margins `m ∈ {0.05, 0.09}` (`[minX + bw*m, maxX - bw*m] × [minY + bh*m, maxY - bh*m]`, normalized by `(W, H)`), capped at 6 quads total, and evaluate each with `disambiguateAndScore`.
3. If still undetected (or no hypotheses exist), return `detected = false` (defaulting to a centered fallback box `[0.2, 0.25] .. [0.8, 0.75]` when no quad was evaluated).

---

## 4. Stage 2: Patch Sampling & Orientation / Layout Disambiguation

### 4.1 Trimmed Interior Patch Sampling

Given normalized outer card corners `[TL, TR, BR, BL]`:
1. Compute homography $H$ mapping canonical corners `[(0,0), (6,0), (6,4), (0,4)]` to pixel corners `(TL*W, TL*H), ...`.
2. For each cell `row ∈ {0..3}`, `col ∈ {0..5}`:
   - Record normalized center `H(col + 0.5, row + 0.5) / (W, H)` and display quad `H(col + 0.1..0.9, row + 0.1..0.9) / (W, H)`.
   - Sample a **`13 × 13` grid** (`169` points) inside the central inset `[0.22, 0.78] × [0.22, 0.78]` of the cell (covering ~31.4% of cell area; step `= (0.78 - 0.22) / 12 = 0.56 / 12`):
     $$\text{cx} = \text{col} + 0.22 + g_x \cdot \frac{0.56}{12}, \qquad \text{cy} = \text{row} + 0.22 + g_y \cdot \frac{0.56}{12}, \qquad g_x, g_y \in \{0..12\}$$
   - Project `(cx, cy)` via $H$ and sample RGBA with **bilinear interpolation**, clamping pixel coordinates to `x ∈ [0, W - 1.001]` and `y ∈ [0, H - 1.001]`.
   - Compute Rec. 709 luma $0.2126 R + 0.7152 G + 0.0722 B$ for all 169 samples and sort ascending by luma.
   - **20% / 20% Trimmed Mean:** Discard `trimCount = floor(169 * 0.2) = 33` darkest and 33 brightest samples, keeping the middle `103` samples (`slice(33, 136)`). This rejects specular glare, edge shadows, and printed patch names/labels.
   - Output mean sRGB `[mr, mg, mb]` in `[0..255]` and pooled RGB standard deviation:
     $$\sigma_{\text{patch}} = \sqrt{\frac{\text{var}_R + \text{var}_G + \text{var}_B}{3\,n}}$$

### 4.2 Orientation (`0°/90°/180°/270°`) & Layout Disambiguation

Given raw quad corners `rawCorners` and a layout preference (`auto`, `standard`, or `flipped-1-3`):

1. **Winding Normalization:** Test `[c0, c1, c2, c3]` and reversed `[c0, c3, c2, c1]`; keep only windings with non-negative signed area $(c_1.x - c_0.x)(c_2.y - c_0.y) - (c_1.y - c_0.y)(c_2.x - c_0.x) \ge 0$ (clockwise in Y-down image coordinates).
2. **Candidate Enumeration:** Test all **4 cyclic corner shifts** (`shift ∈ {0, 1, 2, 3}`):
   - Compute pixel edge lengths `topLen = |(c1 - c0) * (W, H)|` and `leftLen = |(c3 - c0) * (W, H)|`. Skip if `topLen < 8` or `leftLen < 8`.
   - Sample all 24 patches once per cyclic shift using §4.1.
   - Evaluate against each allowed layout (`['standard', 'flipped-1-3']` when `auto`, or the single preferred layout).
3. **Candidate Cost Function:** For a given `(shift, layout)`:
   - Compute quick linear white-balance gains `wb = computeNeutralWhiteBalance(sampledSrgb, layout)` (§5.1).
   - For each patch `i ∈ {0..23}`, linearize `sampledSrgb[i]`, multiply by `wb` (**without** soft-clipping or tone curve), convert to `CIELAB (D50)`, and compute:
     - `meanPostWbDeltaE` $= \frac{1}{24} \sum_{i=0}^{23} \Delta E_{2000}(\text{Lab}_i, \text{Lab}_{\text{ref}, i})$.
     - `neutralChroma` $= \frac{1}{6} \sum_{k=0}^{5} \sqrt{a_{18+k}^{*2} + b_{18+k}^{*2}}$ (Row 4 should be achromatic).
     - `lumaInversions`: count of `k ∈ {0..4}` where $L^*_{18+k} < L^*_{18+k+1} - 2.0$ (Row 4 must decrease monotonically from White `L*=96` to Black `L*=20`).
     - `spanPenalty` $= 25$ if $L^*_{18} - L^*_{23} < 25$, else $0$.
     - `meanStdDev` $= \frac{1}{24} \sum_{i=0}^{23} \sigma_{\text{patch}, i}$.
     - `aspectPenalty` using `ratio = topLen / leftLen`:
       $$\text{aspectPenalty} = \begin{cases} 30\,(0.9 - \text{ratio}), & \text{ratio} < 0.9 \\ 15\,(\text{ratio} - 2.2), & \text{ratio} > 2.2 \\ 0, & \text{otherwise} \end{cases}$$
   - Total cost:
     $$\text{cost} = \text{meanPostWbDeltaE} + 0.35 \cdot \text{neutralChroma} + 15 \cdot \text{lumaInversions} + \text{spanPenalty} + 0.15 \cdot \text{meanStdDev} + \text{aspectPenalty}$$
4. **Selection & Confidence Score:**
   - Select `(shift, layout)` with minimum `cost`, while tracking `secondBestDiffLayoutCost` (the lowest cost achieved by any *other* layout).
   - Compute sub-scores clamped to `[0, 1]`:
     $$\text{deScore} = \operatorname{clamp}_{[0,1]}\!\left(1 - \frac{\text{meanPostWbDeltaE} - 3}{22}\right)$$
     $$\text{monoScore} = \begin{cases} 1.0, & \text{lumaInversions} = 0 \\ 0.4, & \text{otherwise} \end{cases}$$
     $$\text{stdScore} = \operatorname{clamp}_{[0,1]}\!\left(1 - \frac{\text{meanStdDev}}{35}\right)$$
     $$\text{marginBonus} = \begin{cases} \operatorname{clamp}_{[0, 0.1]}\!\left(\dfrac{\text{secondBestDiffLayoutCost} - \text{bestCost}}{40}\right), & \text{if another layout was tested} \\ 0.05, & \text{otherwise} \end{cases}$$
   - Confidence and acceptance:
     $$\text{confidence} = \operatorname{clamp}_{[0,1]}\!\left(0.65\,\text{deScore} + 0.20\,\text{monoScore} + 0.10\,\text{stdScore} + \text{marginBonus}\right)$$
     $$\text{detected} = (\text{confidence} \ge 0.45) \land (\text{meanPostWbDeltaE} < 22) \land (\text{lumaInversions} \le 1)$$
   - *(Note: When manual corners are supplied by a user, the exact same `disambiguateAndScore` function runs to orient the quad, sample patches, and determine layout, with `detected` forced to `true`.)*

---

## 5. Stage 3: Color Calibration Profile Solver

Given 24 `sampledSrgb` `[0..255]` values and the resolved `layout`, the solver produces `whiteBalance = [gR, gG, gB]`, `toneLut` (256 floats in `[0, 1]`), and `ccm` (9 floats in row-major order).

### 5.1 Per-Channel Linear White Balance

Using the 6 neutral patches (`idx = 18 + k`, `k = 0..5` from White to Black) with mid-gray-biased weights:
$$\mathbf{w}_{\text{WB}} = [0.6,\; 1.0,\; 1.2,\; 1.2,\; 1.0,\; 0.4]$$
(down-weighting White to avoid sensor clipping bias and Black to avoid shadow noise):

For each channel $c \in \{R, G, B\}$, let $x_k = f_{\text{lin}}(\text{sampledSrgb}_{18+k}[c] / 255)$ and $y_k = \text{targetLinearRgb}_{18+k}[c]$. Solve the zero-intercept weighted least-squares gain:
$$g_c = \frac{\sum_{k=0}^{5} w_{\text{WB},k}\, x_k\, y_k}{\sum_{k=0}^{5} w_{\text{WB},k}\, x_k^2}$$
(falling back to $1.0$ if the denominator is $\le 10^{-8}$), and clamp $g_c$ to $[0.1, 10.0]$.

### 5.2 $C^1$ Highlight Soft-Clipping

Before encoding back to sRGB after white balance or CCM multiplication, linear values are passed through a $C^1$-continuous highlight roll-off with threshold $T = 0.94$ and headroom $H = 1.0 - T = 0.06$:
$$\operatorname{softClip}(x) = \begin{cases} 0, & x \le 0 \\ x, & 0 < x \le 0.94 \\ 0.94 + 0.06 \tanh\!\left(\dfrac{x - 0.94}{0.06}\right), & x > 0.94 \end{cases}$$
Because the reference White patch ($L^* = 96$) has linear luminance $\approx 0.900$, all calibration patches remain completely undistorted while bright highlights above `0.94` roll off smoothly toward `1.0` without abrupt channel clipping or hue shifts.

### 5.3 1D Neutral Tone Curve LUT (Fritsch–Carlson PCHIP)

1. Compute post-WB sRGB `[0, 1]` for all 24 patches:
   $$\mathbf{wb}_{i}[c] = f_{\text{sRGB}}\!\left(\operatorname{softClip}\!\left(f_{\text{lin}}(\text{sampledSrgb}_i[c] / 255) \cdot g_c\right)\right)$$
2. Collect 6 neutral pairs $(x_k, y_k)$ for the neutral row (`k = 5..0`, i.e., Black to White):
   - $x = \operatorname{clamp}_{[0,1]}(0.2126\,\mathbf{wb}_{18+k}[R] + 0.7152\,\mathbf{wb}_{18+k}[G] + 0.0722\,\mathbf{wb}_{18+k}[B])$
   - $y = \operatorname{clamp}_{[0,1]}((0.2126\,T_R + 0.7152\,T_G + 0.0722\,T_B) / 255)$, where $T = \text{targetSrgb}_{18+k}$.
3. Sort pairs ascending by $x$. Clamp interior $x$ values to $[0.005, 0.995]$ and prepend/append endpoints:
   $$\mathbf{xs} = [0,\; x_0,\; \dots,\; x_5,\; 1], \qquad \mathbf{ys} = [0,\; y_0,\; \dots,\; y_5,\; 1] \qquad (n = 8 \text{ knots})$$
4. **Monotonicity enforcement on knots:** For $i = 1..n-1$, if $x_i \le x_{i-1}$ set $x_i = \min(1, x_{i-1} + 10^{-4})$; if $y_i < y_{i-1}$ set $y_i = y_{i-1}$.
5. **Fritsch–Carlson Monotone Cubic Hermite Spline (PCHIP):**
   - Interval widths $h_i = x_{i+1} - x_i$ and secant slopes $\delta_i = (y_{i+1} - y_i) / h_i$ (or $0$ if $h_i \le 10^{-8}$) for $i = 0..n-2$.
   - Initial tangents: $m_0 = \delta_0$, $m_{n-1} = \delta_{n-2}$, and for interior knots $i = 1..n-2$:
     $$m_i = \begin{cases} 0, & \delta_{i-1}\delta_i \le 0 \\ \dfrac{w_1 + w_2}{w_1 / \delta_{i-1} + w_2 / \delta_i}, & \text{otherwise} \end{cases}, \quad w_1 = 2h_i + h_{i-1},\; w_2 = h_i + 2h_{i-1}$$
   - Fritsch–Carlson constraint for each segment $i = 0..n-2$: if $|\delta_i| < 10^{-12}$, set $m_i = m_{i+1} = 0$; else let $\alpha = m_i / \delta_i$, $\beta = m_{i+1} / \delta_i$. If $\alpha^2 + \beta^2 > 9$, scale by $\tau = 3 / \sqrt{\alpha^2 + \beta^2}$: $m_i \leftarrow \tau \alpha \delta_i$, $m_{i+1} \leftarrow \tau \beta \delta_i$.
6. **Sample 256-entry LUT:** For $\text{idx} \in \{0..255\}$, evaluate at $x = \text{idx} / 255$ on segment `seg` where $x_{\text{seg}} \le x \le x_{\text{seg}+1}$, with $t = (x - x_{\text{seg}}) / h_{\text{seg}}$:
   $$\text{lut}[\text{idx}] = \operatorname{clamp}_{[0,1]}\!\left(h_{00} y_{\text{seg}} + h_{10} h_{\text{seg}} m_{\text{seg}} + h_{01} y_{\text{seg}+1} + h_{11} h_{\text{seg}} m_{\text{seg}+1}\right)$$
   where $h_{00} = 2t^3 - 3t^2 + 1$, $h_{10} = t^3 - 2t^2 + t$, $h_{01} = -2t^3 + 3t^2$, $h_{11} = t^3 - t^2$. Force $\text{lut}[0] = 0$ and $\text{lut}[255] = 1$.

**LUT Lookup (`sampleToneLut`):** Given $x \in [0, 1]$, let $p = \operatorname{clamp}_{[0,1]}(x) \cdot 255$, $\text{lo} = \lfloor p \rfloor$, $\text{hi} = \min(255, \text{lo} + 1)$, $f = p - \text{lo}$, returning $\text{lut}[\text{lo}](1 - f) + \text{lut}[\text{hi}]f$.

### 5.4 50/50 Hybrid Tone Curve Application

Applying a 1D LUT strictly per-channel boosts color saturation artificially; applying it strictly via luminance scaling can clip/flatten highlights. Patchy therefore applies the tone LUT in post-WB sRGB space as an equal **50/50 blend** of luminance-preserving scaling and per-channel mapping:

Given post-WB sRGB $\mathbf{wb} \in [0, 1]^3$:
1. $y_{\text{in}} = 0.2126\,\mathbf{wb}_R + 0.7152\,\mathbf{wb}_G + 0.0722\,\mathbf{wb}_B$, $y_{\text{out}} = \operatorname{sampleToneLut}(\text{lut}, y_{\text{in}})$.
2. Luminance scale $\text{sc} = y_{\text{in}} > 10^{-4} \;?\; y_{\text{out}} / y_{\text{in}} : 1.0$.
3. Luminance-scaled RGB: $\mathbf{luma}_c = \operatorname{clamp}_{[0,1]}(\mathbf{wb}_c \cdot \text{sc})$.
4. Per-channel LUT RGB: $\mathbf{perCh}_c = \operatorname{sampleToneLut}(\text{lut}, \mathbf{wb}_c)$.
5. Output linearized for CCM input:
   $$\mathbf{ccmIn}_c = f_{\text{lin}}\!\left(0.5\,\mathbf{luma}_c + 0.5\,\mathbf{perCh}_c\right)$$

### 5.5 Ridge-Regularized Weighted $3 \times 3$ Color Correction Matrix (CCM)

The CCM is solved in **linear RGB space** *after* White Balance and the 50/50 Tone Curve, mapping $\mathbf{x}_i = \mathbf{ccmIn}_i \in \mathbb{R}^3$ to $\mathbf{y}_i = \text{targetLinearRgb}_i \in \mathbb{R}^3$ across all 24 patches:

- **Weights:** $w_i = 2.0$ for neutral patches ($i \ge 18$) to anchor gray balance; $w_i = 1.0$ for chromatic patches ($i < 18$).
- **Ridge Regularization:** $\lambda = 0.002$, shrinking the matrix toward the $3 \times 3$ identity $I_3$ rather than zero:
  $$\min_{M \in \mathbb{R}^{3\times 3}} \sum_{i=0}^{23} w_i \|M \mathbf{x}_i - \mathbf{y}_i\|_2^2 + \lambda \|M - I_3\|_F^2$$
- **Normal Equations:**
  $$(X^T W X + \lambda I_3)\, M^T = X^T W Y + \lambda I_3$$
  where $(X^T W X)_{rc} = \lambda \delta_{rc} + \sum_{i=0}^{23} w_i x_{i,r} x_{i,c}$ and $(X^T W Y)_{rc} = \lambda \delta_{rc} + \sum_{i=0}^{23} w_i x_{i,r} y_{i,c}$.
- Solve each column $c \in \{0, 1, 2\}$ of $M^T$ (which forms row $c$ of $M$) as a `3 × 3` linear system using Gaussian elimination with partial pivoting (aborting if $|\text{pivot}| < 10^{-12}$). Store `ccm` in row-major order `[M00, M01, M02, M10, M11, M12, M20, M21, M22]`.
- *(Note: Only one CCM is solved per profile—under the tone-curved inputs—even if the tone curve is later toggled off during rendering.)*

### 5.6 Diagnostic Accuracy Metrics

For each patch $i \in \{0..23\}$, convert `sampledSrgb[i]`, calibrated output with `applyToneCurve = true`, and calibrated output with `applyToneCurve = false` to `CIELAB (D50)` and compute $\Delta E_{2000}$ against `ref[i].lab`. Report Mean and Max $\Delta E_{2000}$ before calibration, after full calibration, and after matrix-only calibration.

---

## 6. Stage 4: Per-Pixel Image Correction Pipeline

Given an input pixel $\mathbf{p}_{\text{orig}} \in [0, 1]^3$ (sRGB), profile `(whiteBalance, toneLut, ccm)`, `applyToneCurve ∈ {true, false}`, and `strength ∈ [0, 1]`:

```text
1. s = clamp(strength, 0, 1); if s <= 0: return orig  (GPU uses s <= 1e-4)
2. lin = srgbToLinear(orig) * whiteBalance            // component-wise
3. if applyToneCurve (and len(toneLut) == 256):
     wbSrgb = linearToSrgb(softClip(lin))
     yIn    = dot(wbSrgb, [0.2126, 0.7152, 0.0722])
     yOut   = sampleToneLut(toneLut, yIn)
     sc     = (yIn > 1e-4) ? (yOut / yIn) : 1.0
     luma   = clamp(wbSrgb * sc, 0, 1)
     perCh  = [sampleToneLut(toneLut, wbSrgb.r),
               sampleToneLut(toneLut, wbSrgb.g),
               sampleToneLut(toneLut, wbSrgb.b)]
     lin    = srgbToLinear(0.5 * luma + 0.5 * perCh)
4. corr = softClip(CCM * lin)                         // 3x3 mat-vec mul, then per-channel softClip
5. cal  = linearToSrgb(corr)
6. out  = orig * (1 - s) + cal * s                    // linear blend in sRGB; alpha unchanged
```

### GPU Shader Parity Notes

When implementing Stage 4 in a fragment/compute shader (GLSL, WGSL, MSL, HLSL):
1. **Matrix Packing:** GLSL `mat3` expects column-major floats. Pack row-major `ccm = [m0..m8]` as `[m0, m3, m6, m1, m4, m7, m2, m5, m8]` when uploading with `transpose = false`.
2. **1D LUT Texture Sampling:** Upload the 256-entry LUT as a `256 × 1` `LINEAR` + `CLAMP_TO_EDGE` texture (`R8` quantized as `round(lut[i] * 255)`, or `R16F`/`R32F` for full float precision). Sample at the half-texel-centered coordinate so indices `0` and `255` hit exact texel centers:
   ```glsl
   float coord = (clamp(x, 0.0, 1.0) * 255.0 + 0.5) / 256.0;
   float val = texture(uToneLut, vec2(coord, 0.5)).r;
   ```
3. **Branchless `pow()` Domain Safety:** On GPUs, `mix(low, high, step(thresh, c))` evaluates both branches. Guard the `pow()` base (`max(c, vec3(0.04045))` in `srgbToLinear`, and `max(c, vec3(0.0031308))` after `max(c, 0.0)` in `linearToSrgb`) so negative intermediate values never produce `NaN` inside `pow()`.

---

## 7. Quick-Reference Constants & Implementation Pitfalls

### Hyperparameter Summary

| Component | Parameter | Exact Value |
| :--- | :--- | :--- |
| Proxy Image | Max dimension | `1200` px (area-averaged box filter) |
| Adaptive Threshold | Scales `(radius, offset, erode)` | `(0.015D, 5, false)`, `(0.042D, 6, true)`, `(0.10D, 7, true)` |
| Patch Candidate | Area bounds | `[max(45, 0.00004*W*H), 0.06*W*H]` |
| Patch Candidate | Min side / aspect / hull rect / pixel fill | `>= 6` px / `<= 1.55` / `>= 0.78` / `>= 0.56` |
| Patch Candidate | Interior uniformity (`5×5`, 20% trim) | `maxStdDev <= 32` |
| Lattice Growth | Neighbor size ratio & distance | `sizeRatio <= 1.55`, `d ∈ [1.02, 1.95] * avgSize` |
| Lattice Growth | Seed angle / pitch ratio / max seeds | `[55°, 125°]` / `<= 1.4` / `50` |
| Lattice Growth | BFS match radius / min nodes / refit radius | `0.38 * basePitch` / `>= 8` / `0.35 * basePitch` |
| Fallback Detector | Inverted threshold `(radius, offset)` | `max(40, round(0.14 * max(W, H)))`, `offset = 8` |
| Fallback Detector | Area / aspect / fill / inset margins | `[0.04, 0.85]*W*H` / `[1.2, 1.9]` / `>= 0.55` / `{0.05, 0.09}` |
| Patch Sampling | Cell grid / inset / luma trim | `13 × 13` / `[0.22, 0.78]` / `20%` each tail (`103/169` kept) |
| Disambiguation | Acceptance gate | `confidence >= 0.45 && meanPostWbDeltaE < 22 && lumaInversions <= 1` |
| White Balance | Neutral weights (`idx 18..23`) & clamp | `[0.6, 1.0, 1.2, 1.2, 1.0, 0.4]`, clamp `[0.1, 10]` |
| Tone Curve | PCHIP interior clamp / spline | `x ∈ [0.005, 0.995]`, 256-entry Fritsch–Carlson |
| CCM Solver | Ridge $\lambda$ / neutral weight | `0.002` (toward $I_3$) / `2.0` (`1.0` chromatic) |
| Soft-Clip | Threshold / headroom | `0.94` / `0.06` (`tanh` roll-off) |

### Common Implementation Pitfalls

- **EXIF Orientation Precondition:** Detection and sampling assume pixels are already rotated/flipped according to EXIF metadata. Applying a profile solved from EXIF-rotated coordinates to an unrotated buffer (or vice versa) only works if the orientation is consistent.
- **Grid Corners vs. Card Bezel:** Canonical `[0, 6] × [0, 4]` maps the outer edges of the **24 patches**, not the outer plastic frame. When using a manual corner UI or contour fallback, corners must sit on the patch-grid perimeter.
- **Unclamped `targetLinearRgb`:** Do not clamp D50-to-D65-adapted reference linear RGB targets to `[0, 1]` before fitting the CCM, or saturated patches (e.g., Cyan/Dark Blue) will introduce matrix bias.
- **Disambiguation vs. Final Calibration:** Disambiguation scores post-WB $\Delta E_{2000}$ **without** soft-clipping or the tone LUT (`wbLin = lin * wb`), whereas the final profile solver applies `softClipLinear` before tone-LUT fitting and CCM regression.
- **Single CCM with Toggleable Tone Curve:** Because the CCM is fitted to tone-curved inputs, toggling `applyToneCurve` off at render time omits the LUT step without re-solving a matrix-only CCM.
- **Printed Text on Patches:** Replacing the 20%-trimmed `5 × 5` / `13 × 13` sampling and `hullArea` solidity checks with untrimmed variance or raw pixel rectangularity will fail on charts that print color names directly inside each patch.
