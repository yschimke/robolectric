package org.robolectric.shadows;

import static android.os.Build.VERSION_CODES.BAKLAVA;
import static android.os.Build.VERSION_CODES.N_MR1;
import static android.os.Build.VERSION_CODES.O;
import static android.os.Build.VERSION_CODES.Q;
import static android.os.Build.VERSION_CODES.R;
import static android.os.Build.VERSION_CODES.S;
import static android.os.Build.VERSION_CODES.TIRAMISU;
import static android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
import static org.robolectric.util.reflector.Reflector.reflector;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.MessageQueue;
import android.view.Choreographer;
import android.view.DisplayEventReceiver;
import dalvik.system.CloseGuard;
import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.ClassName;
import org.robolectric.annotation.Filter;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.annotation.ReflectorObject;
import org.robolectric.annotation.Resetter;
import org.robolectric.res.android.NativeObjRegistry;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.reflector.Accessor;
import org.robolectric.util.reflector.Constructor;
import org.robolectric.util.reflector.ForType;
import org.robolectric.util.reflector.WithType;

/**
 * Shadow of {@link DisplayEventReceiver}. The {@link Choreographer} is a subclass of {@link
 * DisplayEventReceiver}, and receives vsync events from the display indicating the frequency that
 * frames should be generated.
 *
 * <p>The {@code ShadowDisplayEventReceiver} can run in either a paused mode or a non-paused mode,
 * see {@link ShadowChoreographer#isPaused()} and {@link ShadowChoreographer#setPaused(boolean)}. By
 * default it runs unpaused, and each time a frame callback is scheduled with the {@link
 * Choreographer} the clock is advanced to the next frame, configured by {@link
 * ShadowChoreographer#setFrameDelay(Duration)}. In paused mode the clock is not auto advanced and
 * the next frame will only trigger when the clock is advance manually or via the {@link
 * ShadowLooper}.
 *
 * <p>As on a device, each receiver has a vsync of its own: a receiver gets a vsync only when it
 * asked for one, and the vsync is dispatched on the {@link Looper} the receiver was created with. A
 * {@link Choreographer} on a background {@link android.os.HandlerThread} therefore gets its frames
 * while the main thread's {@link Choreographer} keeps rendering.
 */
@Implements(
    className = "android.view.DisplayEventReceiver",
    isInAndroidSdk = false,
    maxSdk = BAKLAVA)
public class ShadowDisplayEventReceiver {

  private static final NativeObjRegistry<NativeDisplayEventReceiver> nativeObjRegistry =
      new NativeObjRegistry<>(NativeDisplayEventReceiver.class);

  /**
   * Guards the scheduled vsync time of every receiver, and {@link
   * ShadowChoreographer#getNextVsyncTimeNanos()}, which receivers on different threads update.
   */
  private static final Object vsyncLock = new Object();

  /** Every receiver that has not been disposed, so that the resetter can drop pending vsyncs. */
  private static final Set<NativeDisplayEventReceiver> activeReceivers =
      ConcurrentHashMap.newKeySet();

  @RealObject protected DisplayEventReceiver realReceiver;
  @ReflectorObject private DisplayEventReceiverReflector displayEventReceiverReflector;

  @Implementation(minSdk = O, maxSdk = Q)
  protected static long nativeInit(
      WeakReference<DisplayEventReceiver> receiver, MessageQueue msgQueue, int vsyncSource) {
    return nativeInit(receiver, msgQueue);
  }

  @Implementation(maxSdk = N_MR1)
  protected static long nativeInit(
      WeakReference<DisplayEventReceiver> receiver, MessageQueue msgQueue) {
    return nativeObjRegistry.register(new NativeDisplayEventReceiver(receiver, msgQueue));
  }

  @Implementation(minSdk = R, maxSdk = TIRAMISU)
  protected static long nativeInit(
      WeakReference<DisplayEventReceiver> receiver,
      MessageQueue msgQueue,
      int vsyncSource,
      int configChanged) {
    return nativeInit(receiver, msgQueue);
  }

  @Implementation(minSdk = UPSIDE_DOWN_CAKE)
  protected static long nativeInit(
      WeakReference<DisplayEventReceiver> receiver,
      WeakReference<Object> vsyncEventData,
      MessageQueue msgQueue,
      int vsyncSource,
      int eventRegistration,
      long layerHandle) {
    return nativeInit(receiver, msgQueue);
  }

  @Implementation(maxSdk = TIRAMISU)
  protected static void nativeDispose(long receiverPtr) {
    NativeDisplayEventReceiver receiver = nativeObjRegistry.unregister(receiverPtr);
    if (receiver != null) {
      receiver.dispose();
    }
  }

  @Implementation
  protected static void nativeScheduleVsync(long receiverPtr) {
    nativeObjRegistry.getNativeObject(receiverPtr).scheduleVsync();
  }

  @Implementation(minSdk = TIRAMISU)
  protected static @ClassName("android.view.DisplayEventReceiver$VsyncEventData") Object
      nativeGetLatestVsyncEventData(long receiverPtr) {
    return nativeObjRegistry.getNativeObject(receiverPtr).getLatestVsyncEventData();
  }

  @Filter(maxSdk = R)
  protected void dispose(boolean finalized) {
    CloseGuard closeGuard = displayEventReceiverReflector.getCloseGuard();
    // Suppresses noisy CloseGuard warning
    if (closeGuard != null) {
      closeGuard.close();
    }
  }

  /** Releases the simulated receiver before NativeAllocationRegistry clears its pointer. */
  @Filter(minSdk = UPSIDE_DOWN_CAKE)
  protected void dispose() {
    long receiverPtr = displayEventReceiverReflector.getReceiverPtr();
    if (receiverPtr != 0) {
      nativeDispose(receiverPtr);
    }
  }

  /** Drops the vsyncs that receivers asked for but have not yet received. */
  @Resetter
  public static void reset() {
    synchronized (vsyncLock) {
      for (NativeDisplayEventReceiver receiver : activeReceivers) {
        receiver.vsyncTimeNanos = 0;
      }
    }
  }

  protected void onVsync(long frameTimeNanos, int frame, Object vsyncEventData) {
    if (RuntimeEnvironment.getApiLevel() < Q) {
      displayEventReceiverReflector.onVsync(
          frameTimeNanos, 0 /* SurfaceControl.BUILT_IN_DISPLAY_ID_MAIN */, frame);
    } else if (RuntimeEnvironment.getApiLevel() < S) {
      displayEventReceiverReflector.onVsync(
          ShadowSystem.nanoTime(), 0L /* SurfaceControl.BUILT_IN_DISPLAY_ID_MAIN */, frame);
    } else {
      displayEventReceiverReflector.onVsync(
          ShadowSystem.nanoTime(),
          0L /* physicalDisplayId currently ignored */,
          frame,
          vsyncEventData);
    }
  }

  void resetState() {
    if (realReceiver.getClass().getName().contains("FrameDisplayEventReceiver")) {
      FrameDisplayEventReceiverReflector frameReflector =
          reflector(FrameDisplayEventReceiverReflector.class, realReceiver);
      frameReflector.setFrame(0);
      frameReflector.setHavePendingVsync(false);
      frameReflector.setTimestampNanos(0);
    }
    long nativeReceiverPtr =
        reflector(DisplayEventReceiverReflector.class, realReceiver).getReceiverPtr();
    nativeObjRegistry.getNativeObject(nativeReceiverPtr).resetState();
  }

  void setLatestVsyncEventData(Object /* VsyncEventData */ vsyncEventData) {
    long nativeReceiverPtr = displayEventReceiverReflector.getReceiverPtr();
    if (nativeReceiverPtr != 0) {
      nativeObjRegistry.getNativeObject(nativeReceiverPtr).latestVsyncEventData = vsyncEventData;
    }
  }

  /**
   * A simulation of the native code that provides synchronization with the display hardware frames
   * (aka vsync), that attempts to provide relatively accurate behavior, while adjusting for
   * Robolectric's fixed system clock.
   *
   * <p>In the default mode, requests for a vsync callback will be processed immediately inline. The
   * system clock is also auto advanced by VSYNC_DELAY to appease the calling Choreographer that
   * expects an advancing system clock. This mode allows seamless view layout / traversal operations
   * with a simple {@link ShadowLooper#idle()} call.
   *
   * <p>However, the default mode can cause problems with animations which continually request vsync
   * callbacks, leading to timeouts and hamper attempts to verify animations in progress. For those
   * use cases, an 'async' callback mode is provided (via the {@link
   * ShadowChoreographer#setPostFrameCallbackDelay(int)} API. In this mode, vsync requests will be
   * scheduled asynchronously by listening to clock updates.
   *
   * <p>Every receiver keeps its own pending vsync, as the native {@code DisplayEventDispatcher} of
   * each receiver does on a device: a vsync requested by one receiver is never taken by another.
   * All receivers share one vsync timeline, {@link ShadowChoreographer#getNextVsyncTimeNanos()}, as
   * all receivers of a display share its hardware vsync.
   */
  private static class NativeDisplayEventReceiver {

    private final WeakReference<DisplayEventReceiver> receiverRef;
    private final MessageQueue messageQueue;
    private final ShadowPausedSystemClock.Listener clockListener = this::onClockAdvanced;
    private int frame = 0;
    private Object /* VsyncEventData */ latestVsyncEventData = null;

    /**
     * The time of the vsync this receiver asked for, or 0 if it has not asked for one. Only used in
     * paused mode. Guarded by {@code vsyncLock}.
     */
    private long vsyncTimeNanos = 0;

    /** A handler on this receiver's looper, created when a vsync is first dispatched to it. */
    private volatile Handler handler;

    public NativeDisplayEventReceiver(
        WeakReference<DisplayEventReceiver> receiverRef, MessageQueue messageQueue) {
      this.receiverRef = receiverRef;
      this.messageQueue = messageQueue;
      // register a clock listener for the async mode
      ShadowPausedSystemClock.addStaticListener(clockListener);
      activeReceivers.add(this);
    }

    private void onClockAdvanced(Duration advancedBy) {
      synchronized (vsyncLock) {
        long now = ShadowPausedSystemClock.uptimeNanos();
        long nextVsyncTime = ShadowChoreographer.getNextVsyncTimeNanos();
        if (nextVsyncTime != 0 && now >= nextVsyncTime) {
          // The shared vsync has happened; each receiver that asked for it still has its own copy.
          ShadowChoreographer.setNextVsyncTimeNanos(0);
        }
        if (vsyncTimeNanos == 0 || now < vsyncTimeNanos) {
          return;
        }
        vsyncTimeNanos = 0;
      }

      dispatchVsync();
    }

    void dispose() {
      ShadowPausedSystemClock.removeListener(clockListener);
      activeReceivers.remove(this);
    }

    public void scheduleVsync() {
      Duration frameDelay = ShadowChoreographer.getFrameDelay();
      if (ShadowChoreographer.isPaused()) {
        synchronized (vsyncLock) {
          long now = ShadowPausedSystemClock.uptimeNanos();
          long nextVsyncTime = ShadowChoreographer.getNextVsyncTimeNanos();
          if (nextVsyncTime < now) {
            nextVsyncTime = now + frameDelay.toNanos();
            ShadowChoreographer.setNextVsyncTimeNanos(nextVsyncTime);
          }
          // Like DisplayEventDispatcher::scheduleVsync, a request while one is pending is a no-op.
          if (vsyncTimeNanos == 0) {
            vsyncTimeNanos = nextVsyncTime;
          }
        }
      } else {
        // simulate an immediate callback
        ShadowSystemClock.advanceBy(frameDelay);
        doVsync();
      }
    }

    /**
     * Delivers a due vsync on this receiver's looper, as DisplayEventDispatcher::handleEvent does
     * on a device. A receiver of the main looper, or of the current thread's looper, gets it right
     * away, as it always has. A receiver of another looper gets it as an asynchronous message on
     * that looper, so its Choreographer runs the frame on its own thread.
     */
    private void dispatchVsync() {
      Looper current = Looper.myLooper();
      if ((current != null && current.getQueue() == messageQueue)
          || Looper.getMainLooper().getQueue() == messageQueue) {
        doVsync();
        return;
      }
      Handler handler = getHandler();
      if (handler == null) {
        doVsync();
        return;
      }
      Message message = Message.obtain(handler, this::doVsync);
      message.setAsynchronous(true);
      handler.sendMessage(message);
    }

    private Handler getHandler() {
      if (handler == null) {
        for (Looper looper : ShadowLooper.getAllLoopers()) {
          if (looper.getQueue() == messageQueue) {
            handler = new Handler(looper);
            break;
          }
        }
      }
      return handler;
    }

    private void doVsync() {
      DisplayEventReceiver receiver = receiverRef.get();
      if (receiver != null) {
        ShadowDisplayEventReceiver shadowReceiver = Shadow.extract(receiver);
        if (RuntimeEnvironment.getApiLevel() >= S) {
          latestVsyncEventData = newVsyncEventData(ShadowChoreographer.getFrameDelay().toNanos());
        }
        shadowReceiver.onVsync(ShadowSystem.nanoTime(), frame, latestVsyncEventData);
        frame++;
      }
    }

    private static Object /* VsyncEventData */ newVsyncEventData(long frameIntervalNanos) {
      VsyncEventDataReflector vsyncEventDataReflector = reflector(VsyncEventDataReflector.class);
      if (RuntimeEnvironment.getApiLevel() < TIRAMISU) {
        return vsyncEventDataReflector.newVsyncEventData(
            /* id= */ 1, /* frameDeadline= */ 10, frameIntervalNanos);
      }
      try {
        // onVsync on T takes a package-private VsyncEventData class, which is itself composed of a
        // package private VsyncEventData.FrameTimeline  class. So use reflection to build these up
        Class<?> frameTimelineClass =
            Class.forName("android.view.DisplayEventReceiver$VsyncEventData$FrameTimeline");

        int timelineArrayLength = RuntimeEnvironment.getApiLevel() == TIRAMISU ? 1 : 7;
        FrameTimelineReflector frameTimelineReflector = reflector(FrameTimelineReflector.class);
        Object timelineArray = Array.newInstance(frameTimelineClass, timelineArrayLength);
        for (int i = 0; i < timelineArrayLength; i++) {
          Array.set(timelineArray, i, frameTimelineReflector.newFrameTimeline(1, 1, 10));
        }
        if (RuntimeEnvironment.getApiLevel() <= TIRAMISU) {
          return vsyncEventDataReflector.newVsyncEventData(
              timelineArray, /* preferredFrameTimelineIndex= */ 0, frameIntervalNanos);
        } else {
          boolean baklavaConstructor =
              ReflectionHelpers.hasConstructor(
                  DisplayEventReceiver.VsyncEventData.class,
                  DisplayEventReceiver.VsyncEventData.FrameTimeline[].class,
                  int.class,
                  int.class,
                  long.class,
                  int.class);
          if (RuntimeEnvironment.getApiLevel() < BAKLAVA || !baklavaConstructor) {
            return vsyncEventDataReflector.newVsyncEventData(
                timelineArray,
                /* preferredFrameTimelineIndex= */ 0,
                timelineArrayLength,
                frameIntervalNanos);
          } else {
            return vsyncEventDataReflector.newVsyncEventData(
                timelineArray,
                /* preferredFrameTimelineIndex= */ 0,
                timelineArrayLength,
                frameIntervalNanos,
                /* numberQueuedBuffers= */ 0);
          }
        }
      } catch (ClassNotFoundException e) {
        throw new LinkageError("Unable to construct VsyncEventData", e);
      }
    }

    public @ClassName("android.view.DisplayEventReceiver$VsyncEventData") Object
        getLatestVsyncEventData() {
      return latestVsyncEventData;
    }

    public void resetState() {
      frame = 0;
      latestVsyncEventData = null;
      synchronized (vsyncLock) {
        vsyncTimeNanos = 0;
      }
    }
  }

  /** Reflector interface for {@link DisplayEventReceiver}'s internals. */
  @ForType(DisplayEventReceiver.class)
  protected interface DisplayEventReceiverReflector {

    void onVsync(long timestampNanos, int frame);

    void onVsync(long timestampNanos, int physicalDisplayId, int frame);

    void onVsync(long timestampNanos, long physicalDisplayId, int frame);

    void onVsync(
        long timestampNanos,
        long physicalDisplayId,
        int frame,
        @WithType("android.view.DisplayEventReceiver$VsyncEventData") Object vsyncEventData);

    @Accessor("mCloseGuard")
    CloseGuard getCloseGuard();

    @Accessor("mReceiverPtr")
    long getReceiverPtr();
  }

  @ForType(className = "android.view.Choreographer$FrameDisplayEventReceiver")
  interface FrameDisplayEventReceiverReflector {
    @Accessor("mHavePendingVsync")
    void setHavePendingVsync(boolean val);

    @Accessor("mTimestampNanos")
    void setTimestampNanos(long val);

    @Accessor("mFrame")
    void setFrame(int val);
  }

  @ForType(className = "android.view.DisplayEventReceiver$VsyncEventData")
  interface VsyncEventDataReflector {
    @Constructor
    Object newVsyncEventData(long id, long frameDeadline, long frameInterval);

    @Constructor
    Object newVsyncEventData(
        @WithType("[Landroid.view.DisplayEventReceiver$VsyncEventData$FrameTimeline;")
            Object frameTimelineArray,
        int preferredFrameTimelineIndex,
        long frameInterval);

    @Constructor
    Object newVsyncEventData(
        @WithType("[Landroid.view.DisplayEventReceiver$VsyncEventData$FrameTimeline;")
            Object frameTimelineArray,
        int preferredFrameTimelineIndex,
        int timelineArrayLength,
        long frameInterval);

    @Constructor
    Object newVsyncEventData(
        @WithType("[Landroid.view.DisplayEventReceiver$VsyncEventData$FrameTimeline;")
            Object frameTimelineArray,
        int preferredFrameTimelineIndex,
        int timelineArrayLength,
        long frameInterval,
        int numberQueuedBuffers);
  }

  @ForType(className = "android.view.DisplayEventReceiver$VsyncEventData$FrameTimeline")
  interface FrameTimelineReflector {
    @Constructor
    Object newFrameTimeline(long id, long expectedPresentTime, long deadline);
  }
}
