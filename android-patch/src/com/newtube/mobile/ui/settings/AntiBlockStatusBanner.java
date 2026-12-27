package com.newtube.mobile.ui.settings;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.newtube.mobile.ui.common.AccentTheme;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Non-blocking progress fill rendered INSIDE Tubr's bottom selector bar capsule
 * (R.id.mobile_bottom_nav_capsule) using the user's active theme accent color (green on Tubr
 * default, Gold/Sunset/Ocean/etc. on other themes). Never covers the screen or intercepts touches,
 * and smoothly follows Activity navigation while Anti-block scans in the background.
 */
public final class AntiBlockStatusBanner {
    private static final String FILL_TAG = "tubr_antiblock_nav_fill";
    private static final int FALLBACK_PRIMARY = 0xFF1DB954;
    private static final int FALLBACK_BRIGHT = 0xFF4ADE80;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean sRegistered = new AtomicBoolean(false);

    private static volatile WeakReference<Activity> sCurrentActivity = new WeakReference<>(null);
    private static volatile boolean sVisible = false;
    private static volatile String sText = "";
    private static volatile float sProgress = 0.0f;
    private static Runnable sPendingHide;

    private AntiBlockStatusBanner() {
    }

    public static void register(Application app) {
        if (app == null || !sRegistered.compareAndSet(false, true)) {
            return;
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                sCurrentActivity = new WeakReference<>(activity);
                if (sVisible) {
                    MAIN.post(() -> attachOrUpdateOnActivity(activity, sProgress, false));
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
                detachFromActivity(activity);
                Activity cur = sCurrentActivity.get();
                if (cur == activity) {
                    sCurrentActivity = new WeakReference<>(null);
                }
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                detachFromActivity(activity);
                Activity cur = sCurrentActivity.get();
                if (cur == activity) {
                    sCurrentActivity = new WeakReference<>(null);
                }
            }

            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle outState) {}
        });
    }

    public static Activity getCurrentActivity() {
        Activity a = sCurrentActivity.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) {
            return null;
        }
        return a;
    }

    public static boolean isVisible() {
        return sVisible;
    }

    public static String getCurrentText() {
        return sText;
    }

    public static float getCurrentProgress() {
        return sProgress;
    }

    public static void show(Context fallbackCtx, String text, float progressFraction) {
        final float clamped = clamp01(progressFraction);
        sVisible = true;
        sText = text != null ? text : "";
        sProgress = clamped;
        MAIN.post(() -> {
            cancelPendingHide();
            Activity act = resolveActivity(fallbackCtx);
            if (act != null) {
                attachOrUpdateOnActivity(act, clamped, true);
            }
        });
    }

    public static void update(String text, float progressFraction) {
        final float clamped = clamp01(progressFraction);
        sText = text != null ? text : "";
        sProgress = clamped;
        if (!sVisible) {
            return;
        }
        MAIN.post(() -> {
            cancelPendingHide();
            Activity act = getCurrentActivity();
            if (act != null) {
                attachOrUpdateOnActivity(act, clamped, true);
            }
        });
    }

    public static void completeAndHide() {
        sProgress = 1.0f;
        MAIN.post(() -> {
            cancelPendingHide();
            Activity act = getCurrentActivity();
            if (act == null || !sVisible) {
                sVisible = false;
                sText = "";
                sProgress = 0.0f;
                return;
            }
            BottomBarProgressView v = findFillView(act);
            if (v != null) {
                v.setProgress(1.0f, true, 220L);
            }
            Runnable hideTask = () -> {
                Activity a2 = getCurrentActivity();
                BottomBarProgressView v2 = a2 != null ? findFillView(a2) : null;
                if (v2 != null) {
                    v2.animate().alpha(0f).setDuration(280L).setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            sVisible = false;
                            sText = "";
                            sProgress = 0.0f;
                            detachFromActivity(a2);
                        }
                    }).start();
                } else {
                    sVisible = false;
                    sText = "";
                    sProgress = 0.0f;
                    detachFromActivity(a2);
                }
            };
            sPendingHide = hideTask;
            MAIN.postDelayed(hideTask, 350L);
        });
    }

    public static void hide() {
        sVisible = false;
        sText = "";
        sProgress = 0.0f;
        MAIN.post(() -> {
            cancelPendingHide();
            Activity act = sCurrentActivity.get();
            if (act != null) {
                detachFromActivity(act);
            }
        });
    }

    private static void cancelPendingHide() {
        if (sPendingHide != null) {
            MAIN.removeCallbacks(sPendingHide);
            sPendingHide = null;
        }
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    private static Activity resolveActivity(Context fallbackCtx) {
        Activity current = getCurrentActivity();
        if (current != null) {
            return current;
        }
        if (fallbackCtx instanceof Activity) {
            Activity a = (Activity) fallbackCtx;
            if (!a.isFinishing() && !a.isDestroyed()) {
                return a;
            }
        }
        return null;
    }

    private static int[] resolveAccentColors(Context context) {
        try {
            AccentTheme.Palette p = AccentTheme.resolveCurrent(context);
            if (p != null) {
                int primary = (p.accentPrimary & 0x00FFFFFF) | 0xFF000000;
                int bright = (p.accentBright & 0x00FFFFFF) | 0xFF000000;
                if ((primary & 0x00FFFFFF) != 0) {
                    return new int[] { primary, (bright & 0x00FFFFFF) != 0 ? bright : primary };
                }
            }
        } catch (Throwable ignored) {
        }
        return new int[] { FALLBACK_PRIMARY, FALLBACK_BRIGHT };
    }

    private static int withAlpha(int rgb, int alpha) {
        return (rgb & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    private static ViewGroup findCapsule(Activity activity) {
        try {
            int capsuleId = activity.getResources().getIdentifier(
                    "mobile_bottom_nav_capsule", "id", activity.getPackageName());
            if (capsuleId != 0) {
                View v = activity.findViewById(capsuleId);
                if (v instanceof ViewGroup) {
                    return (ViewGroup) v;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static BottomBarProgressView findFillView(Activity activity) {
        if (activity == null) {
            return null;
        }
        try {
            ViewGroup capsule = findCapsule(activity);
            if (capsule != null) {
                View v = capsule.findViewWithTag(FILL_TAG);
                if (v instanceof BottomBarProgressView) {
                    return (BottomBarProgressView) v;
                }
            }
            View content = activity.findViewById(android.R.id.content);
            if (content instanceof ViewGroup) {
                View v = content.findViewWithTag(FILL_TAG);
                if (v instanceof BottomBarProgressView) {
                    return (BottomBarProgressView) v;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void detachFromActivity(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            ViewGroup capsule = findCapsule(activity);
            if (capsule != null) {
                View existing = capsule.findViewWithTag(FILL_TAG);
                if (existing != null) {
                    if (existing instanceof BottomBarProgressView) {
                        ((BottomBarProgressView) existing).cancelAnim();
                    }
                    capsule.removeView(existing);
                }
            }
            View content = activity.findViewById(android.R.id.content);
            if (content instanceof ViewGroup) {
                View existing = content.findViewWithTag(FILL_TAG);
                if (existing != null) {
                    if (existing instanceof BottomBarProgressView) {
                        ((BottomBarProgressView) existing).cancelAnim();
                    }
                    ((ViewGroup) content).removeView(existing);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void attachOrUpdateOnActivity(Activity activity, float progress, boolean animate) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || !sVisible) {
            return;
        }
        try {
            int[] colors = resolveAccentColors(activity);
            ViewGroup capsule = findCapsule(activity);
            if (capsule != null) {
                View existing = capsule.findViewWithTag(FILL_TAG);
                if (existing instanceof BottomBarProgressView) {
                    BottomBarProgressView bv = (BottomBarProgressView) existing;
                    bv.animate().cancel();
                    bv.setAlpha(1f);
                    bv.setColors(colors[0], colors[1]);
                    bv.setProgress(progress, animate, 320L);
                    return;
                }
                BottomBarProgressView bv = new BottomBarProgressView(activity, false);
                bv.setTag(FILL_TAG);
                bv.setColors(colors[0], colors[1]);
                bv.setProgress(progress, false, 0L);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                capsule.addView(bv, 0, lp);
                return;
            }

            // Fallback slim bar at the bottom edge for Activities without the bottom nav capsule.
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout)) {
                return;
            }
            FrameLayout root = (FrameLayout) content;
            View existing = root.findViewWithTag(FILL_TAG);
            if (existing instanceof BottomBarProgressView) {
                BottomBarProgressView bv = (BottomBarProgressView) existing;
                bv.animate().cancel();
                bv.setAlpha(1f);
                bv.setColors(colors[0], colors[1]);
                bv.setProgress(progress, animate, 320L);
                bv.bringToFront();
                return;
            }
            BottomBarProgressView bv = new BottomBarProgressView(activity, true);
            bv.setTag(FILL_TAG);
            bv.setColors(colors[0], colors[1]);
            bv.setProgress(progress, false, 0L);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 6), Gravity.BOTTOM);
            root.addView(bv, lp);
            bv.bringToFront();
        } catch (Throwable ignored) {
        }
    }

    private static final class BottomBarProgressView extends View {
        private final boolean mSlimFallback;
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mClipPath = new Path();
        private final RectF mBounds = new RectF();
        private final RectF mEdgeRect = new RectF();
        private final float mEdgeHeightPx;

        private int mPrimaryColor = FALLBACK_PRIMARY;
        private int mBrightColor = FALLBACK_BRIGHT;
        private float mProgress = 0f;
        private int mLastShaderWidth = -1;
        private int mLastPrimary = 0;
        private int mLastBright = 0;
        private ValueAnimator mAnimator;

        BottomBarProgressView(Context context, boolean slimFallback) {
            super(context);
            mSlimFallback = slimFallback;
            mEdgeHeightPx = dp(context, 3);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setWillNotDraw(false);
        }

        void setColors(int primary, int bright) {
            if (mPrimaryColor != primary || mBrightColor != bright) {
                mPrimaryColor = primary;
                mBrightColor = bright;
                mTrackPaint.setColor(withAlpha(primary, mSlimFallback ? 0x40 : 0x32));
                mEdgePaint.setColor(withAlpha(bright, 0xF2));
                mLastShaderWidth = -1;
                invalidate();
            }
        }

        void setProgress(float target, boolean animate, long durationMs) {
            float clamped = clamp01(target);
            if (!animate || durationMs <= 0L) {
                cancelAnim();
                mProgress = clamped;
                invalidate();
                return;
            }
            cancelAnim();
            final float start = mProgress;
            mAnimator = ValueAnimator.ofFloat(start, clamped);
            mAnimator.setDuration(durationMs);
            mAnimator.setInterpolator(new DecelerateInterpolator());
            mAnimator.addUpdateListener(anim -> {
                mProgress = (Float) anim.getAnimatedValue();
                invalidate();
            });
            mAnimator.start();
        }

        void cancelAnim() {
            if (mAnimator != null) {
                mAnimator.cancel();
                mAnimator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnim();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }

            mBounds.set(0f, 0f, w, h);
            float radius = mSlimFallback ? 0f : (h / 2f);

            int saved = canvas.save();
            if (!mSlimFallback) {
                mClipPath.reset();
                mClipPath.addRoundRect(mBounds, radius, radius, Path.Direction.CW);
                canvas.clipPath(mClipPath);
            }

            // 1. Subtle full-bar accent wash so the whole bottom selector bar tints in the active accent.
            canvas.drawRect(mBounds, mTrackPaint);

            // 2. Left-to-right progress fill covering the full height of the bottom selector bar.
            float fillW = w * mProgress;
            if (fillW > 0.5f) {
                if (mLastShaderWidth != w || mLastPrimary != mPrimaryColor || mLastBright != mBrightColor) {
                    LinearGradient grad = new LinearGradient(
                            0f, 0f, w, 0f,
                            withAlpha(mPrimaryColor, mSlimFallback ? 0xE6 : 0x8C),
                            withAlpha(mBrightColor, mSlimFallback ? 0xFF : 0xC8),
                            Shader.TileMode.CLAMP);
                    mFillPaint.setShader(grad);
                    mLastShaderWidth = w;
                    mLastPrimary = mPrimaryColor;
                    mLastBright = mBrightColor;
                }
                canvas.drawRect(0f, 0f, fillW, h, mFillPaint);

                // 3. Crisp bright accent line along the bottom edge of the filled region.
                if (!mSlimFallback) {
                    mEdgeRect.set(0f, Math.max(0f, h - mEdgeHeightPx), fillW, h);
                    canvas.drawRect(mEdgeRect, mEdgePaint);
                }
            }
            canvas.restoreToCount(saved);
        }
    }
}
