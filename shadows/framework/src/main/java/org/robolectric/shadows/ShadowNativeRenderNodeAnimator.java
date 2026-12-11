package org.robolectric.shadows;

import static android.os.Build.VERSION_CODES.R;
import static android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
import static org.robolectric.util.reflector.Reflector.reflector;

import android.animation.ValueAnimator;
import android.graphics.animation.RenderNodeAnimator;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Choreographer.FrameCallback;
import android.view.View;
import android.view.WindowManagerGlobal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.annotation.Resetter;
import org.robolectric.nativeruntime.DefaultNativeRuntimeLoader;
import org.robolectric.nativeruntime.RenderNodeAnimatorNatives;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowNativeRenderNodeAnimator.Picker;
import org.robolectric.shadows.ShadowWindowManagerGlobal.WindowManagerGlobalReflector;
import org.robolectric.util.reflector.Accessor;
import org.robolectric.util.reflector.Direct;
import org.robolectric.util.reflector.ForType;

/**
 * Shadow for {@link RenderNodeAnimator} that is backed by native code.
 *
 * <p>On a device a running {@link RenderNodeAnimator} is advanced by the render thread, which draws
 * a frame every vsync for as long as an animator runs and then reports that it finished. The native
 * renderer here draws only when the main thread does, so with real draw traversals this shadow asks
 * for a frame on each vsync while any animator runs, and the animator runs to its end.
 *
 * <p>The native renderer times animators by the host clock, not by Robolectric's, so an animator
 * that is still running once its start delay and duration have passed on Robolectric's clock is
 * ended then. Its end listeners are called after idling for its duration, as on a device.
 */
@Implements(
    value = RenderNodeAnimator.class,
    minSdk = R,
    shadowPicker = Picker.class,
    isInAndroidSdk = false,
    callNativeMethodsByDefault = true)
public class ShadowNativeRenderNodeAnimator {
  /**
   * The animators that have moved to the running state. Held weakly, so an animator dropped before
   * it finishes does not keep frames coming.
   */
  private static final Set<RenderNodeAnimator> runningAnimators =
      Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

  private static final FrameCallback FRAME_CALLBACK = ShadowNativeRenderNodeAnimator::doFrame;

  private static boolean frameScheduled;

  @RealObject private RenderNodeAnimator realObject;

  /** When, on Robolectric's clock, this animator would have finished on a device. */
  private long endTimeMillis;

  private boolean ending;

  @Resetter
  public static void reset() {
    runningAnimators.clear();
    frameScheduled = false;
  }

  @Implementation
  protected void moveToRunningState() {
    reflector(RenderNodeAnimatorReflector.class, realObject).moveToRunningState();
    // Without real draw traversals the native renderer never draws a window, so frames would not
    // advance the animator.
    if (ShadowView.areRealDrawTraversalsEnabled()) {
      RenderNodeAnimatorReflector animatorReflector =
          reflector(RenderNodeAnimatorReflector.class, realObject);
      // A delay the main thread handles has already passed; one the native animator handles has
      // not. Both delay and duration are scaled, as in setStartDelay and setDuration.
      long nativeStartDelay =
          animatorReflector.getUiThreadHandlesDelay() ? 0 : animatorReflector.getStartDelay();
      long duration = (long) (realObject.getDuration() * ValueAnimator.getDurationScale());
      endTimeMillis = SystemClock.uptimeMillis() + nativeStartDelay + duration;
      ending = false;
      runningAnimators.add(realObject);
      scheduleFrame();
    }
  }

  private static void scheduleFrame() {
    if (!frameScheduled) {
      frameScheduled = true;
      Choreographer.getInstance().postFrameCallback(FRAME_CALLBACK);
    }
  }

  /**
   * Draws the windows while an animator runs, as the render thread does on a device: {@code
   * CanvasContext::prepareTree} asks for another frame while {@code AnimationContext} has
   * animations running.
   */
  private static void doFrame(long frameTimeNanos) {
    frameScheduled = false;
    runningAnimators.removeIf(animator -> !animator.isRunning());
    if (runningAnimators.isEmpty()) {
      return;
    }
    long now = SystemClock.uptimeMillis();
    for (RenderNodeAnimator animator : new ArrayList<>(runningAnimators)) {
      ShadowNativeRenderNodeAnimator shadow = Shadow.extract(animator);
      if (!shadow.ending && now >= shadow.endTimeMillis) {
        // The native animator finishes on a later frame and posts onFinished, as on a device.
        shadow.ending = true;
        animator.end();
      }
    }
    for (View root :
        new ArrayList<>(
            reflector(WindowManagerGlobalReflector.class, WindowManagerGlobal.getInstance())
                .getWindowViews())) {
      root.invalidate();
    }
    scheduleFrame();
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static long nCreateAnimator(int property, float finalValue) {
    DefaultNativeRuntimeLoader.injectAndLoad();
    return RenderNodeAnimatorNatives.nCreateAnimator(property, finalValue);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static long nCreateCanvasPropertyFloatAnimator(long canvasProperty, float finalValue) {
    DefaultNativeRuntimeLoader.injectAndLoad();
    return RenderNodeAnimatorNatives.nCreateCanvasPropertyFloatAnimator(canvasProperty, finalValue);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static long nCreateCanvasPropertyPaintAnimator(
      long canvasProperty, int paintField, float finalValue) {
    DefaultNativeRuntimeLoader.injectAndLoad();
    return RenderNodeAnimatorNatives.nCreateCanvasPropertyPaintAnimator(
        canvasProperty, paintField, finalValue);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static long nCreateRevealAnimator(int x, int y, float startRadius, float endRadius) {
    DefaultNativeRuntimeLoader.injectAndLoad();
    return RenderNodeAnimatorNatives.nCreateRevealAnimator(x, y, startRadius, endRadius);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetStartValue(long nativePtr, float startValue) {
    RenderNodeAnimatorNatives.nSetStartValue(nativePtr, startValue);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetDuration(long nativePtr, long duration) {
    RenderNodeAnimatorNatives.nSetDuration(nativePtr, duration);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static long nGetDuration(long nativePtr) {
    return RenderNodeAnimatorNatives.nGetDuration(nativePtr);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetStartDelay(long nativePtr, long startDelay) {
    RenderNodeAnimatorNatives.nSetStartDelay(nativePtr, startDelay);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetInterpolator(long animPtr, long interpolatorPtr) {
    RenderNodeAnimatorNatives.nSetInterpolator(animPtr, interpolatorPtr);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetAllowRunningAsync(long animPtr, boolean mayRunAsync) {
    RenderNodeAnimatorNatives.nSetAllowRunningAsync(animPtr, mayRunAsync);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nSetListener(long animPtr, RenderNodeAnimator listener) {
    RenderNodeAnimatorNatives.nSetListener(animPtr, listener);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nStart(long animPtr) {
    RenderNodeAnimatorNatives.nStart(animPtr);
  }

  @Implementation(maxSdk = UPSIDE_DOWN_CAKE)
  protected static void nEnd(long animPtr) {
    RenderNodeAnimatorNatives.nEnd(animPtr);
  }

  @ForType(RenderNodeAnimator.class)
  interface RenderNodeAnimatorReflector {
    @Direct
    void moveToRunningState();

    @Accessor("mUiThreadHandlesDelay")
    boolean getUiThreadHandlesDelay();

    @Accessor("mStartDelay")
    long getStartDelay();
  }

  /** Shadow picker for {@link RenderNodeAnimator}. */
  public static final class Picker extends GraphicsShadowPicker<Object> {
    public Picker() {
      super(ShadowRenderNodeAnimatorR.class, ShadowNativeRenderNodeAnimator.class);
    }
  }
}
