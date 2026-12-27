package com.newtube.mobile.ui.settings;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOverlay;
import android.view.animation.DecelerateInterpolator;

import com.newtube.mobile.ui.common.AccentTheme;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Non-blocking animated progress fill rendered as the background of Tubr's bottom selector bar
 * ({@code R.id.mobile_bottom_nav}) using the active theme accent color.
 *
 * <p>Attaching via {@link View#setBackground(Drawable)} draws the fill <b>behind</b> the active-tab
 * pill and the white tab icons/labels without adding any child {@link View}, so the capsule's
 * {@code wrap_content} measure/layout dimensions can NEVER inflate or shift. Falls back to a slim
 * 6dp {@link ViewOverlay} bar on {@code android.R.id.content} when no bottom nav bar is present.
 */
public final class AntiBlockStatusBanner {
    private static final int FALLBACK_PRIMARY = 0xFFE00024;
    private static final int FALLBACK_BRIGHT = 0xFFFF1E42;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean sRegistered = new AtomicBoolean(false);
    // Accessed strictly on the main thread.
    private static final WeakHashMap<Activity, Attachment> sAttachments = new WeakHashMap<>();

    private static volatile WeakReference<Activity> sCurrentActivity = new WeakReference<>(null);
    private static volatile boolean sVisible = false;
    private static volatile String sText = "";
    private static volatile float sProgress = 0.0f;
    private static Runnable sPendingHide;

    private static final class Attachment {
        final View target;
        final BottomBarProgressDrawable drawable;
        final View.OnLayoutChangeListener layoutListener;
        final boolean usesBackground;
        final Drawable previousBackground;

        Attachment(
                View target,
                BottomBarProgressDrawable drawable,
                View.OnLayoutChangeListener layoutListener,
                boolean usesBackground,
                Drawable previousBackground) {
            this.target = target;
            this.drawable = drawable;
            this.layoutListener = layoutListener;
            this.usesBackground = usesBackground;
            this.previousBackground = previousBackground;
        }
    }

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
                MAIN.post(() -> detachFromActivity(activity));
                Activity cur = sCurrentActivity.get();
                if (cur == activity) {
                    sCurrentActivity = new WeakReference<>(null);
                }
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                MAIN.post(() -> detachFromActivity(activity));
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
            final Activity act = getCurrentActivity();
            if (act == null || !sVisible) {
                sVisible = false;
                sText = "";
                sProgress = 0.0f;
                if (act != null) {
                    detachFromActivity(act);
                }
                return;
            }
            Attachment att = sAttachments.get(act);
            if (att != null) {
                att.drawable.setProgress(1.0f, true, 220L);
            }
            Runnable hideTask = () -> {
                final Activity a2 = getCurrentActivity();
                final Attachment att2 = a2 != null ? sAttachments.get(a2) : null;
                if (att2 != null) {
                    att2.drawable.fadeOut(() -> {
                        sVisible = false;
                        sText = "";
                        sProgress = 0.0f;
                        detachFromActivity(a2);
                    });
                } else {
                    sVisible = false;
                    sText = "";
                    sProgress = 0.0f;
                    if (a2 != null) {
                        detachFromActivity(a2);
                    }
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
            for (Activity a : sAttachments.keySet().toArray(new Activity[0])) {
                detachFromActivity(a);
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

    private static View findBottomNavBar(Activity activity) {
        try {
            int navId = activity.getResources().getIdentifier(
                    "mobile_bottom_nav", "id", activity.getPackageName());
            if (navId != 0) {
                View v = activity.findViewById(navId);
                if (v != null) {
                    return v;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void syncBounds(View target, BottomBarProgressDrawable drawable, boolean slimFallback) {
        int w = target.getWidth();
        int h = target.getHeight();
        if (w <= 0 || h <= 0) {
            drawable.setBounds(0, 0, 0, 0);
            return;
        }
        if (slimFallback) {
            int barH = Math.max(4, dp(target.getContext(), 6));
            drawable.setBounds(0, Math.max(0, h - barH), w, h);
        } else {
            drawable.setBounds(0, 0, w, h);
        }
    }

    private static void detachFromActivity(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            Attachment att = sAttachments.remove(activity);
            if (att == null) {
                return;
            }
            att.drawable.cancelAnims();
            if (att.usesBackground) {
                if (att.target.getBackground() == att.drawable) {
                    att.target.setBackground(att.previousBackground);
                }
                att.target.invalidate();
            } else {
                if (att.layoutListener != null) {
                    att.target.removeOnLayoutChangeListener(att.layoutListener);
                }
                ViewOverlay overlay = att.target.getOverlay();
                if (overlay != null) {
                    overlay.remove(att.drawable);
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
            View navBar = findBottomNavBar(activity);
            final boolean slimFallback = (navBar == null);
            final View target = !slimFallback ? navBar : activity.findViewById(android.R.id.content);
            if (!(target instanceof ViewGroup)) {
                return;
            }

            Attachment existing = sAttachments.get(activity);
            if (existing != null && existing.target == target) {
                existing.drawable.cancelFade();
                existing.drawable.setMasterAlpha(255);
                existing.drawable.setColors(colors[0], colors[1]);
                if (existing.usesBackground) {
                    if (target.getBackground() != existing.drawable) {
                        target.setBackground(existing.drawable);
                    }
                    if (target.getWidth() > 0 && target.getHeight() > 0) {
                        existing.drawable.setBounds(0, 0, target.getWidth(), target.getHeight());
                    }
                    existing.drawable.setProgress(progress, animate, 320L);
                    target.invalidate();
                } else {
                    syncBounds(target, existing.drawable, slimFallback);
                    existing.drawable.setProgress(progress, animate, 320L);
                }
                return;
            }
            if (existing != null) {
                detachFromActivity(activity);
            }

            final BottomBarProgressDrawable drawable = new BottomBarProgressDrawable(activity, slimFallback);
            drawable.setColors(colors[0], colors[1]);
            drawable.setMasterAlpha(255);
            drawable.setProgress(progress, false, 0L);

            if (!slimFallback) {
                Drawable prevBg = target.getBackground();
                target.setBackground(drawable);
                if (target.getWidth() > 0 && target.getHeight() > 0) {
                    drawable.setBounds(0, 0, target.getWidth(), target.getHeight());
                }
                target.invalidate();
                sAttachments.put(activity, new Attachment(target, drawable, null, true, prevBg));
                return;
            }

            ViewOverlay overlay = target.getOverlay();
            if (overlay == null) {
                return;
            }

            syncBounds(target, drawable, true);
            overlay.add(drawable);

            View.OnLayoutChangeListener layoutListener = (v, left, top, right, bottom, oldL, oldT, oldR, oldB) -> {
                syncBounds(v, drawable, true);
                drawable.invalidateSelf();
            };
            target.addOnLayoutChangeListener(layoutListener);

            if (target.getWidth() <= 0 || target.getHeight() <= 0) {
                target.post(() -> {
                    if (sVisible && sAttachments.get(activity) != null) {
                        syncBounds(target, drawable, true);
                        drawable.invalidateSelf();
                    }
                });
            }

            sAttachments.put(activity, new Attachment(target, drawable, layoutListener, false, null));
        } catch (Throwable ignored) {
        }
    }

    private static final class BottomBarProgressDrawable extends Drawable {
        private final boolean mSlimFallback;
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mClipPath = new Path();
        private final RectF mBoundsF = new RectF();
        private final RectF mEdgeRect = new RectF();
        private final float mEdgeHeightPx;
        private final float mFeatherPx;

        private int mPrimaryColor = FALLBACK_PRIMARY;
        private int mBrightColor = FALLBACK_BRIGHT;
        private float mProgress = 0f;
        private int mMasterAlpha = 255;
        private int mLastShaderLeft = Integer.MIN_VALUE;
        private int mLastShaderWidth = -1;
        private int mLastFillWInt = -1;
        private int mLastPrimary = 0;
        private int mLastBright = 0;
        private int mLastAlpha = -1;
        private ValueAnimator mProgressAnim;
        private ValueAnimator mFadeAnim;

        BottomBarProgressDrawable(Context context, boolean slimFallback) {
            mSlimFallback = slimFallback;
            mEdgeHeightPx = dp(context, 3);
            mFeatherPx = dp(context, 26);
        }

        void setColors(int primary, int bright) {
            if (mPrimaryColor != primary || mBrightColor != bright) {
                mPrimaryColor = primary;
                mBrightColor = bright;
                mLastShaderWidth = -1;
                updatePaintAlphas();
                invalidateSelf();
            }
        }

        void setMasterAlpha(int alpha) {
            int clamped = Math.max(0, Math.min(255, alpha));
            if (mMasterAlpha != clamped) {
                mMasterAlpha = clamped;
                updatePaintAlphas();
                invalidateSelf();
            }
        }

        private void updatePaintAlphas() {
            float factor = mMasterAlpha / 255f;
            int trackA = Math.round((mSlimFallback ? 0x40 : 0x26) * factor);
            int edgeA = Math.round(0xF0 * factor);
            mTrackPaint.setColor(withAlpha(mPrimaryColor, trackA));
            mEdgePaint.setColor(withAlpha(mBrightColor, edgeA));
        }

        void setProgress(float target, boolean animate, long durationMs) {
            float clamped = clamp01(target);
            if (!animate || durationMs <= 0L) {
                cancelProgress();
                mProgress = clamped;
                invalidateSelf();
                return;
            }
            cancelProgress();
            final float start = mProgress;
            mProgressAnim = ValueAnimator.ofFloat(start, clamped);
            mProgressAnim.setDuration(durationMs);
            mProgressAnim.setInterpolator(new DecelerateInterpolator());
            mProgressAnim.addUpdateListener(anim -> {
                mProgress = (Float) anim.getAnimatedValue();
                invalidateSelf();
            });
            mProgressAnim.start();
        }

        void fadeOut(final Runnable onEnd) {
            cancelFade();
            mFadeAnim = ValueAnimator.ofInt(mMasterAlpha, 0);
            mFadeAnim.setDuration(280L);
            mFadeAnim.addUpdateListener(anim -> setMasterAlpha((Integer) anim.getAnimatedValue()));
            mFadeAnim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (onEnd != null) {
                        onEnd.run();
                    }
                }
            });
            mFadeAnim.start();
        }

        void cancelProgress() {
            if (mProgressAnim != null) {
                mProgressAnim.cancel();
                mProgressAnim = null;
            }
        }

        void cancelFade() {
            if (mFadeAnim != null) {
                mFadeAnim.cancel();
                mFadeAnim = null;
            }
        }

        void cancelAnims() {
            cancelProgress();
            cancelFade();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0 || mMasterAlpha <= 0) {
                return;
            }

            mBoundsF.set(b.left, b.top, b.right, b.bottom);
            float radius = mSlimFallback ? 0f : (h / 2f);

            int saved = canvas.save();
            if (!mSlimFallback) {
                mClipPath.reset();
                mClipPath.addRoundRect(mBoundsF, radius, radius, Path.Direction.CW);
                canvas.clipPath(mClipPath);
            }

            // 1. Subtle translucent accent wash across the whole bottom selector capsule.
            canvas.drawRect(mBoundsF, mTrackPaint);

            // 2. Smooth left-to-right progress fill with a softly diffused leading edge.
            float fillW = w * mProgress;
            if (mProgress > 0.005f) {
                float factor = mMasterAlpha / 255f;
                int startA = Math.round((mSlimFallback ? 0xD8 : 0x7A) * factor);
                int endA = Math.round((mSlimFallback ? 0xFF : 0xAA) * factor);
                int midA = Math.round((mSlimFallback ? 0x66 : 0x44) * factor);
                int edgeA = Math.round(0xF0 * factor);
                int edgeMidA = Math.round(0x64 * factor);
                float feather = Math.min(mFeatherPx, w * 0.18f);
                boolean full = mProgress >= 0.995f;
                int fillWKey = full ? w : Math.round(fillW);

                if (mLastShaderLeft != b.left || mLastShaderWidth != w
                        || mLastFillWInt != fillWKey
                        || mLastPrimary != mPrimaryColor || mLastBright != mBrightColor
                        || mLastAlpha != mMasterAlpha) {
                    if (full) {
                        mFillPaint.setShader(new LinearGradient(
                                b.left, b.top, b.right, b.top,
                                withAlpha(mPrimaryColor, startA),
                                withAlpha(mBrightColor, endA),
                                Shader.TileMode.CLAMP));
                        mEdgePaint.setShader(null);
                        mEdgePaint.setColor(withAlpha(mBrightColor, edgeA));
                    } else {
                        float p1 = clamp01((fillW - feather * 0.55f) / w);
                        float p2 = clamp01((fillW + feather * 0.05f) / w);
                        if (p2 < p1) p2 = p1;
                        float p3 = clamp01((fillW + feather * 0.65f) / w);
                        if (p3 < p2) p3 = p2;
                        float[] stops = new float[] { 0f, p1, p2, p3 };

                        mFillPaint.setShader(new LinearGradient(
                                b.left, b.top, b.right, b.top,
                                new int[] {
                                        withAlpha(mPrimaryColor, startA),
                                        withAlpha(mBrightColor, endA),
                                        withAlpha(mBrightColor, midA),
                                        withAlpha(mBrightColor, 0)
                                },
                                stops,
                                Shader.TileMode.CLAMP));

                        mEdgePaint.setShader(new LinearGradient(
                                b.left, b.top, b.right, b.top,
                                new int[] {
                                        withAlpha(mBrightColor, edgeA),
                                        withAlpha(mBrightColor, edgeA),
                                        withAlpha(mBrightColor, edgeMidA),
                                        withAlpha(mBrightColor, 0)
                                },
                                stops,
                                Shader.TileMode.CLAMP));
                    }
                    mLastShaderLeft = b.left;
                    mLastShaderWidth = w;
                    mLastFillWInt = fillWKey;
                    mLastPrimary = mPrimaryColor;
                    mLastBright = mBrightColor;
                    mLastAlpha = mMasterAlpha;
                }

                float drawRight = full ? b.right : Math.min(b.right, b.left + fillW + feather * 0.70f);
                canvas.drawRect(b.left, b.top, drawRight, b.bottom, mFillPaint);

                // 3. Softly feathered 3dp bright accent line along the bottom edge.
                if (!mSlimFallback) {
                    mEdgeRect.set(b.left, Math.max(b.top, b.bottom - mEdgeHeightPx), drawRight, b.bottom);
                    canvas.drawRect(mEdgeRect, mEdgePaint);
                }
            }
            canvas.restoreToCount(saved);
        }

        @Override
        public void setAlpha(int alpha) {
            setMasterAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            mTrackPaint.setColorFilter(colorFilter);
            mFillPaint.setColorFilter(colorFilter);
            mEdgePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
