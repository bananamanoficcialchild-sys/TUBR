package com.newtube.mobile.ui.common;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * Draws the minimalist TUBR "T" monogram inside LiquidGlassLaunchOverlay in place of
 * the legacy YouTube play-button pill emblem and renders outward-facing radial T rays
 * spreading cleanly from the center across the full screen.
 */
public final class TubrLaunchLogoHelper {
    private static final int RED_T = 0xFFFF0000;
    private static final int GOLD_T = 0xFFC5961B;

    private TubrLaunchLogoHelper() {
    }

    /**
     * Builds the exact rounded minimalist "T" silhouette centered at (cx, cy) with
     * outer crossbar width and total height equal to {@code size}.
     * Proportions match T_PATH in ic_launcher_foreground.xml (span 44 in 108 viewport).
     */
    public static void buildMinimalTPath(Path out, float cx, float cy, float size) {
        float u = size / 44.0f;
        float half = 22.0f * u;
        float left = cx - half;
        float right = cx + half;
        float top = cy - half;
        float bottom = cy + half;

        float barBottom = top + 11.6f * u;
        float stemLeft = cx - 5.8f * u;
        float stemRight = cx + 5.8f * u;

        float rOut = 3.6f * u;
        float rIn = 2.4f * u;
        // Standard circular arc Bezier approximation kappa = 4*(sqrt(2)-1)/3
        float kOut = rOut * 0.55228475f;
        float kIn = rIn * 0.55228475f;

        out.reset();
        // Start at top edge after top-left outer corner
        out.moveTo(left + rOut, top);
        // Top edge -> top-right corner
        out.lineTo(right - rOut, top);
        out.cubicTo(right - rOut + kOut, top, right, top + rOut - kOut, right, top + rOut);
        // Right edge of crossbar -> bottom-right outer corner of crossbar
        out.lineTo(right, barBottom - rOut);
        out.cubicTo(right, barBottom - rOut + kOut, right - rOut + kOut, barBottom, right - rOut, barBottom);
        // Underside of right crossbar -> concave inner right neck fillet
        out.lineTo(stemRight + rIn, barBottom);
        out.cubicTo(stemRight + rIn - kIn, barBottom, stemRight, barBottom + rIn - kIn, stemRight, barBottom + rIn);
        // Right edge of stem -> bottom-right outer corner
        out.lineTo(stemRight, bottom - rOut);
        out.cubicTo(stemRight, bottom - rOut + kOut, stemRight - rOut + kOut, bottom, stemRight - rOut, bottom);
        // Bottom edge -> bottom-left outer corner
        out.lineTo(stemLeft + rOut, bottom);
        out.cubicTo(stemLeft + rOut - kOut, bottom, stemLeft, bottom - rOut + kOut, stemLeft, bottom - rOut);
        // Left edge of stem -> concave inner left neck fillet
        out.lineTo(stemLeft, barBottom + rIn);
        out.cubicTo(stemLeft, barBottom + rIn - kIn, stemLeft - rIn + kIn, barBottom, stemLeft - rIn, barBottom);
        // Underside of left crossbar -> bottom-left outer corner of crossbar
        out.lineTo(left + rOut, barBottom);
        out.cubicTo(left + rOut - kOut, barBottom, left, barBottom - rOut + kOut, left, barBottom - rOut);
        // Left edge of crossbar -> top-left outer corner
        out.lineTo(left, top + rOut);
        out.cubicTo(left, top + rOut - kOut, left + rOut - kOut, top, left + rOut, top);
        out.close();
    }

    public static int resolveAccentColor(int paletteId, int accentPrimary, boolean isLightTheme) {
        if (paletteId == 0) {
            return RED_T;
        }
        if (paletteId == 1) {
            return GOLD_T;
        }
        int r = (accentPrimary >> 16) & 255;
        int g = (accentPrimary >> 8) & 255;
        int b = accentPrimary & 255;
        float lum = relativeLuminance(r, g, b);
        if (!isLightTheme && lum < 0.24f) {
            float t = Math.min(0.65f, (((0.28f - lum) / 0.28f) * 0.65f) + 0.12f);
            return blendRgb(accentPrimary, 0xFFFFFFFF, t, 255);
        }
        if (isLightTheme && lum > 0.58f) {
            float t = Math.min(0.65f, (((lum - 0.5f) / 0.5f) * 0.65f) + 0.14f);
            return blendRgb(accentPrimary, 0xFF101318, t, 255);
        }
        return (accentPrimary & 0x00FFFFFF) | 0xFF000000;
    }

    public static void drawHeroT(
            Canvas canvas,
            float cx,
            float cy,
            float curW,
            float curH,
            float alpha,
            int paletteId,
            int accentPrimary,
            boolean isLightTheme,
            Shader heroBadgeShader,
            Matrix shaderMatrix,
            Paint paint,
            Path path) {
        float size = Math.max(curW, curH) * 0.85f;
        buildMinimalTPath(path, cx, cy, size);
        if (paletteId == 8 && heroBadgeShader != null) {
            if (shaderMatrix != null) {
                shaderMatrix.reset();
                shaderMatrix.postScale(size, size);
                shaderMatrix.postTranslate(cx, cy);
                heroBadgeShader.setLocalMatrix(shaderMatrix);
            }
            paint.setShader(heroBadgeShader);
            paint.setColor(0xFFFFFFFF);
        } else {
            paint.setShader(null);
            paint.setColor(resolveAccentColor(paletteId, accentPrimary, isLightTheme));
        }
        paint.setAlpha(Math.round(clamp01(alpha) * 255.0f));
        canvas.drawPath(path, paint);
    }

    /**
     * Converts a ray angle in radians (standard Canvas coordinates: 0 = +X right,
     * +pi/2 = +Y down, -pi/2 = -Y up) into the clockwise rotation in degrees needed
     * so an upright "T" (crossbar at top / -Y) faces directly away from the center.
     *
     * <p>UP (-pi/2) -> 0 deg, RIGHT (0) -> 90 deg, DOWN (+pi/2) -> 180 deg, LEFT (pi) -> 270 deg.
     */
    public static float outwardRotationDeg(double angleRad) {
        float deg = ((float) Math.toDegrees(angleRad)) + 90.0f;
        deg = deg % 360.0f;
        if (deg < 0.0f) {
            deg += 360.0f;
        }
        return deg == 360.0f ? 0.0f : deg;
    }

    /**
     * Computes a dyadic (power-of-two multiple of 16) ray count for the given radius so
     * straight cardinal/diagonal rays stay perfectly collinear while new bisector rays
     * fill expanding gaps cleanly out to corners and tablet edges.
     */
    public static int computeRayCount(float ringRadius, float targetArcStep) {
        int count = 16;
        if (ringRadius <= 0.0f || targetArcStep <= 0.0f) {
            return count;
        }
        double circumference = ((double) ringRadius) * 6.283185307179586d;
        double splitThreshold = ((double) targetArcStep) * 2.0d;
        while ((circumference / ((double) count)) > splitThreshold && count < 256) {
            count <<= 1;
        }
        return count;
    }

    public static int drawTinyTWave(
            Canvas canvas,
            int viewW,
            int viewH,
            float cx,
            float cy,
            float heroW,
            float heroH,
            float waveRadius,
            float waveMasterAlpha,
            float density,
            float rayScale,
            boolean isLightTheme,
            int paletteId,
            int accentPrimary,
            Paint paint,
            Path path) {
        float spacingScale = rayScale < 0.85f ? 1.22f : 1.0f;
        float radialStep = density * 28.0f * spacingScale;
        float targetArcStep = density * 27.0f * spacingScale;
        float miniBaseSize = density * 15.5f;
        float exclR = Math.max(heroW, heroH) * 0.78f;
        float maxScreenRadius = (float) Math.hypot(Math.max(cx, viewW - cx), Math.max(cy, viewH - cy));
        float crestBand = density * 78.0f;
        float invTwoCrest2 = 1.0f / ((2.0f * crestBand) * crestBand);
        float maxDrawDist = Math.min(maxScreenRadius + miniBaseSize, waveRadius + (2.4f * crestBand));
        float wakePeak = isLightTheme ? 0.26f : 0.34f;
        float crestPeak = isLightTheme ? 0.88f : 0.94f;

        int flatColor = (paletteId == 1) ? GOLD_T : (isLightTheme ? 0xFF000000 : 0xFFFFFFFF);
        if (paletteId != 1 && paletteId != 8 && paletteId != 0) {
            flatColor = resolveAccentColor(paletteId, accentPrimary, isLightTheme);
        }

        paint.setShader(null);
        paint.setColor(flatColor);

        final double startAngle = -1.5707963267948966d; // -pi/2: k=0 straight UP, then clockwise
        int drawn = 0;
        float ringR = exclR;
        while (ringR <= maxDrawDist) {
            float delta = ringR - waveRadius;
            float crest = (float) Math.exp((-(delta * delta)) * invTwoCrest2);
            float passed = smoothstep(clamp01(((-delta) + (crestBand * 0.35f)) / (1.15f * crestBand)));
            float wake = passed * wakePeak;
            float intensity = clamp01(Math.max(wake, (crest * crestPeak) + (0.35f * wake))) * waveMasterAlpha;
            if (intensity > 0.015f) {
                float cellScale = lerp(0.82f, 1.0f, passed) + (0.18f * crest);
                float miniSize = miniBaseSize * cellScale;
                buildMinimalTPath(path, 0.0f, 0.0f, miniSize);
                paint.setAlpha(Math.round(intensity * 255.0f));
                int count = computeRayCount(ringR, targetArcStep);
                double angleStep = 6.283185307179586d / ((double) count);
                for (int k = 0; k < count; k++) {
                    double angleRad = startAngle + (((double) k) * angleStep);
                    float gx = cx + (((float) Math.cos(angleRad)) * ringR);
                    float gy = cy + (((float) Math.sin(angleRad)) * ringR);
                    if (gx >= (-miniSize) && gx <= viewW + miniSize && gy >= (-miniSize) && gy <= viewH + miniSize) {
                        float angleDeg = outwardRotationDeg(angleRad);
                        canvas.save();
                        canvas.translate(gx, gy);
                        canvas.rotate(angleDeg);
                        canvas.drawPath(path, paint);
                        canvas.restore();
                        drawn++;
                    }
                }
            }
            ringR += radialStep;
        }
        return drawn;
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    private static float lerp(float a, float b, float t) {
        return ((b - a) * t) + a;
    }

    private static float smoothstep(float t) {
        return t * t * (3.0f - (2.0f * t));
    }

    private static float relativeLuminance(int r, int g, int b) {
        return (linearizeChannel(r) * 0.2126f) + (linearizeChannel(g) * 0.7152f) + (linearizeChannel(b) * 0.0722f);
    }

    private static float linearizeChannel(int c) {
        float s = c / 255.0f;
        return s <= 0.04045f ? s / 12.92f : (float) Math.pow((0.055f + s) / 1.055f, 2.4000000953674316d);
    }

    private static int blendRgb(int fromColor, int toColor, float frac, int alpha) {
        float t = clamp01(frac);
        int r = Math.round((((fromColor >> 16) & 255) * (1.0f - t)) + (((toColor >> 16) & 255) * t));
        int g = Math.round((((fromColor >> 8) & 255) * (1.0f - t)) + (((toColor >> 8) & 255) * t));
        int b = Math.round(((fromColor & 255) * (1.0f - t)) + ((toColor & 255) * t));
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
