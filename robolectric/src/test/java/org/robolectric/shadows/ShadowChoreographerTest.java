package org.robolectric.shadows;

import static android.os.Build.VERSION_CODES.BAKLAVA;
import static android.os.Build.VERSION_CODES.CINNAMON_BUN;
import static com.google.common.truth.Truth.assertThat;
import static org.robolectric.Shadows.shadowOf;

import android.animation.ObjectAnimator;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.junit.rules.SetSystemPropertyRule;
import org.robolectric.shadow.api.Shadow;

/** Unit tests for {@link ShadowChoreographer}. */
@RunWith(AndroidJUnit4.class)
public class ShadowChoreographerTest {

  @Rule public final SetSystemPropertyRule setSystemPropertyRule = new SetSystemPropertyRule();

  @Test
  public void isValid() {
    ShadowPausedChoreographer shadowPausedChoreographer =
        Shadow.extract(Choreographer.getInstance());
    assertThat(shadowPausedChoreographer.isInitialized()).isTrue();
  }

  @Test
  public void releaseInstance_closesDisplayEventReceiver() throws InterruptedException {
    HandlerThread thread = new HandlerThread("ChoreographerTest");
    thread.start();
    try {
      AtomicBoolean stillInitialized = new AtomicBoolean(true);
      assertThat(
              new Handler(thread.getLooper())
                  .post(() -> {
                    Choreographer choreographer = Choreographer.getInstance();
                    Choreographer.releaseInstance();
                    ShadowPausedChoreographer shadowChoreographer = Shadow.extract(choreographer);
                    stillInitialized.set(shadowChoreographer.isInitialized());
                  }))
          .isTrue();
      shadowOf(thread.getLooper()).idle();

      assertThat(stillInitialized.get()).isFalse();
      assertThat(ShadowCloseGuard.getErrors()).isEmpty();
    } finally {
      thread.quit();
      thread.join();
    }
  }

  @Test
  public void setPaused_isPaused_doesntRun() {
    ShadowChoreographer.setPaused(true);
    // post an initial callback which depending on API version may execute at current time
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();

    long startTime = ShadowSystem.nanoTime();
    AtomicBoolean didRun = new AtomicBoolean();

    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> didRun.set(true));
    ShadowLooper.idleMainLooper();

    assertThat(ShadowSystem.nanoTime()).isEqualTo(startTime);
    assertThat(didRun.get()).isFalse();
  }

  @Test
  public void setPaused_isPaused_doesntRunWhenClockAdvancedLessThanFrameDelay() {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(30));
    // post an initial callback which depending on API version may execute at current time
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();

    AtomicBoolean didRun = new AtomicBoolean();

    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> didRun.set(true));
    ShadowSystemClock.advanceBy(Duration.ofMillis(29));
    ShadowLooper.idleMainLooper();

    assertThat(didRun.get()).isFalse();
  }

  @Test
  public void setPaused_isPaused_runsWhenClockAdvanced() {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    long startTime = ShadowSystem.nanoTime();
    AtomicLong frameTimeNanos = new AtomicLong(-1);

    Choreographer.getInstance().postFrameCallback(frameTimeNanos::set);
    ShadowSystemClock.advanceBy(Duration.ofMillis(15));
    ShadowLooper.idleMainLooper();

    assertThat(frameTimeNanos.get()).isEqualTo(startTime + Duration.ofMillis(15).toNanos());
  }

  /** Verify Choreographer + SystemClock use nano precision */
  @Test
  @Config(
      maxSdk =
          BAKLAVA) // POST_BAKLAVA+ uses Choreographers non-vsync Looper-based timing, which has ms
  // precision
  public void setPaused_isPaused_runsWhenClockAdvanced_nanos() {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofNanos(15_100_000));

    long startTime = ShadowSystem.nanoTime();
    AtomicLong frameTimeNanos = new AtomicLong(-1);

    Choreographer.getInstance().postFrameCallback(frameTimeNanos::set);
    ShadowSystemClock.advanceBy(Duration.ofMillis(15));
    ShadowLooper.idleMainLooper();

    assertThat(frameTimeNanos.get()).isEqualTo(-1);
    ShadowSystemClock.advanceBy(Duration.ofNanos(100_000));
    ShadowLooper.idleMainLooper();
    assertThat(frameTimeNanos.get()).isEqualTo(startTime + 15_100_000);
  }

  @Test
  public void setPaused_isNotPaused_advancesClockAndRuns() {
    ShadowChoreographer.setPaused(false);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    // post an initial callback which depending on API version may execute at current time
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();

    long startTime = ShadowSystem.nanoTime();
    AtomicBoolean didRun = new AtomicBoolean();

    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> didRun.set(true));
    ShadowLooper.idleMainLooper();

    assertThat(ShadowSystem.nanoTime()).isEqualTo(startTime + Duration.ofMillis(15).toNanos());
    assertThat(didRun.get()).isTrue();
  }

  @Test
  @Config(minSdk = CINNAMON_BUN)
  public void postFrameCallback_duringFrame_advancesClockAfterFrame() {
    ShadowChoreographer.setPaused(false);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    Choreographer choreographer = Choreographer.getInstance();
    // post an initial callback which depending on API version may execute at current time
    choreographer.postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();

    AtomicLong frameTimeNanos = new AtomicLong(-1);
    AtomicLong uptimeNanosAfterScheduling = new AtomicLong(-1);
    AtomicLong nextFrameTimeNanos = new AtomicLong(-1);
    choreographer.postFrameCallback(time -> {
      frameTimeNanos.set(time);
      // Scheduling the next frame, as a view that changes while it is laid out does, must not
      // move the clock past this frame before it is drawn.
      choreographer.postFrameCallback(nextFrameTimeNanos::set);
      uptimeNanosAfterScheduling.set(SystemClock.uptimeNanos());
    });
    ShadowLooper.idleMainLooper();

    assertThat(uptimeNanosAfterScheduling.get()).isEqualTo(frameTimeNanos.get());
    assertThat(nextFrameTimeNanos.get())
        .isEqualTo(frameTimeNanos.get() + Duration.ofMillis(15).toNanos());
  }

  @Test
  @Config(minSdk = CINNAMON_BUN)
  public void postFrameCallback_duringFrame_optedOut_advancesClockDuringFrame() {
    ShadowChoreographer.setPaused(false);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    setSystemPropertyRule.set("robolectric.advanceClockAfterFrame", "false");
    Choreographer choreographer = Choreographer.getInstance();
    // post an initial callback which depending on API version may execute at current time
    choreographer.postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();

    AtomicLong frameTimeNanos = new AtomicLong(-1);
    AtomicLong uptimeNanosAfterScheduling = new AtomicLong(-1);
    AtomicLong nextFrameTimeNanos = new AtomicLong(-1);
    choreographer.postFrameCallback(time -> {
      frameTimeNanos.set(time);
      choreographer.postFrameCallback(nextFrameTimeNanos::set);
      uptimeNanosAfterScheduling.set(SystemClock.uptimeNanos());
    });
    ShadowLooper.idleMainLooper();

    assertThat(uptimeNanosAfterScheduling.get())
        .isEqualTo(frameTimeNanos.get() + Duration.ofMillis(15).toNanos());
    assertThat(nextFrameTimeNanos.get())
        .isEqualTo(frameTimeNanos.get() + Duration.ofMillis(15).toNanos());
  }

  @Test
  public void setFrameDelay() {
    ShadowChoreographer.setPaused(false);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(30));
    // post an initial callback which depending on API version may execute at current time
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();
    long startTime = ShadowSystem.nanoTime();
    AtomicBoolean didRun = new AtomicBoolean();

    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> didRun.set(true));
    ShadowLooper.idleMainLooper();

    assertThat(ShadowSystem.nanoTime()).isEqualTo(startTime + Duration.ofMillis(30).toNanos());
    assertThat(didRun.get()).isTrue();
  }

  @Test
  public void defaultFrameDelay() {
    setSystemPropertyRule.set("robolectric.defaultFrameDelayMs", "15");
    // Reset the shadow to pick up the new default frame delay.
    ShadowChoreographer.reset();
    ThingToAnimate thing = new ThingToAnimate();
    ObjectAnimator animator = ObjectAnimator.ofFloat(thing, "value", 0f, 1f);
    animator.setDuration(1000);
    animator.start();
    shadowOf(Looper.getMainLooper()).runToEndOfTasks();
    assertThat(thing.getSetCount()).isWithin(5).of(67); // Should be ~ (1000 / 15) ~ 67
  }

  @Test
  public void getNextVsyncTime() {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    // post an initial callback which depending on API version may execute at current time
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();
    long uptimeMillis = SystemClock.uptimeMillis();

    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});

    assertThat(ShadowChoreographer.getNextVsyncTime()).isEqualTo(uptimeMillis + 15);
  }

  @Test
  public void backgroundChoreographer_isPaused_runsWhenClockAdvanced() throws Exception {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    // An app's main thread has a Choreographer of its own, created before any other thread's.
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();
    HandlerThread thread = new HandlerThread("vsync");
    thread.start();
    try {
      Looper looper = thread.getLooper();
      long startTime = ShadowSystem.nanoTime();
      AtomicLong frameTimeNanos = new AtomicLong(-1);
      AtomicReference<Thread> frameThread = new AtomicReference<>();
      runOn(
          looper,
          () ->
              Choreographer.getInstance()
                  .postFrameCallback(time -> {
                    frameTimeNanos.set(time);
                    frameThread.set(Thread.currentThread());
                  }));

      shadowOf(looper).idleFor(Duration.ofMillis(15));

      // Above BAKLAVA a new Choreographer's first frame is scheduled immediately, see
      // ShadowPausedNoVsyncChoreographer; below, it is the next vsync, one frame delay later.
      long expectedFrameTime =
          RuntimeEnvironment.getApiLevel() > BAKLAVA
              ? startTime
              : startTime + Duration.ofMillis(15).toNanos();
      assertThat(frameTimeNanos.get()).isEqualTo(expectedFrameTime);
      assertThat(frameThread.get()).isSameInstanceAs(thread);
    } finally {
      thread.quit();
      thread.join();
    }
  }

  @Test
  public void backgroundChoreographer_isNotPaused_runs() throws Exception {
    ShadowChoreographer.setPaused(false);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {});
    ShadowLooper.idleMainLooper();
    HandlerThread thread = new HandlerThread("vsync");
    thread.start();
    try {
      Looper looper = thread.getLooper();
      AtomicLong frameTimeNanos = new AtomicLong(-1);
      runOn(looper, () -> Choreographer.getInstance().postFrameCallback(frameTimeNanos::set));

      shadowOf(looper).idleFor(Duration.ofMillis(15));

      assertThat(frameTimeNanos.get()).isNotEqualTo(-1);
    } finally {
      thread.quit();
      thread.join();
    }
  }

  @Test
  public void backgroundChoreographer_isPaused_keepsRunningWhileMainThreadRenders()
      throws Exception {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    AtomicInteger mainFrames = new AtomicInteger();
    Choreographer mainChoreographer = Choreographer.getInstance();
    mainChoreographer.postFrameCallback(
        new Choreographer.FrameCallback() {
          @Override
          public void doFrame(long frameTimeNanos) {
            mainFrames.incrementAndGet();
            mainChoreographer.postFrameCallback(this);
          }
        });
    ShadowLooper.idleMainLooper();
    HandlerThread thread = new HandlerThread("vsync");
    thread.start();
    try {
      Looper looper = thread.getLooper();
      AtomicInteger backgroundFrames = new AtomicInteger();
      runOn(
          looper,
          () -> {
            Choreographer choreographer = Choreographer.getInstance();
            choreographer.postFrameCallback(
                new Choreographer.FrameCallback() {
                  @Override
                  public void doFrame(long frameTimeNanos) {
                    backgroundFrames.incrementAndGet();
                    choreographer.postFrameCallback(this);
                  }
                });
          });

      for (int i = 0; i < 10; i++) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(15));
        ShadowLooper.idleMainLooper();
        shadowOf(looper).idle();
      }

      assertThat(backgroundFrames.get()).isAtLeast(9);
      assertThat(mainFrames.get()).isAtLeast(9);
    } finally {
      thread.quit();
      thread.join();
    }
  }

  @Test
  public void backgroundChoreographer_isPaused_doesNotTakeMainThreadVsync() throws Exception {
    ShadowChoreographer.setPaused(true);
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(15));
    HandlerThread thread = new HandlerThread("vsync");
    thread.start();
    try {
      Looper looper = thread.getLooper();
      AtomicBoolean backgroundDidRun = new AtomicBoolean();
      runOn(
          looper,
          () -> Choreographer.getInstance().postFrameCallback(time -> backgroundDidRun.set(true)));
      long startTime = ShadowSystem.nanoTime();
      AtomicLong mainFrameTimeNanos = new AtomicLong(-1);

      Choreographer.getInstance().postFrameCallback(mainFrameTimeNanos::set);
      ShadowSystemClock.advanceBy(Duration.ofMillis(15));
      ShadowLooper.idleMainLooper();
      shadowOf(looper).idle();

      assertThat(mainFrameTimeNanos.get()).isEqualTo(startTime + Duration.ofMillis(15).toNanos());
      assertThat(backgroundDidRun.get()).isTrue();
    } finally {
      thread.quit();
      thread.join();
    }
  }

  private static void runOn(Looper looper, Runnable runnable) {
    assertThat(new Handler(looper).post(runnable)).isTrue();
    shadowOf(looper).idle();
  }

  public static class ThingToAnimate {
    private float value = 0f;
    private int setCount = 0;

    public void setValue(float value) {
      this.value = value;
      this.setCount++;
    }

    public float getValue() {
      return value;
    }

    public int getSetCount() {
      return setCount;
    }
  }
}
