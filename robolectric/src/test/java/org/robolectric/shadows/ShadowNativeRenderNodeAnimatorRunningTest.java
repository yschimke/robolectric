package org.robolectric.shadows;

import static android.os.Build.VERSION_CODES.TIRAMISU;
import static com.google.common.truth.Truth.assertThat;
import static org.robolectric.shadows.ShadowLooper.shadowMainLooper;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.widget.FrameLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.time.Duration;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.GraphicsMode.Mode;
import org.robolectric.junit.rules.SetSystemPropertyRule;

/** Tests that a native {@code RenderNodeAnimator} runs to its end, as on a device. */
@RunWith(AndroidJUnit4.class)
@Config(minSdk = TIRAMISU)
@GraphicsMode(Mode.NATIVE)
public class ShadowNativeRenderNodeAnimatorRunningTest {
  private static final long DURATION_MS = 300;

  @Rule public SetSystemPropertyRule setSystemPropertyRule = new SetSystemPropertyRule();

  private CountingView view;
  private int endCount;

  @Before
  public void setUp() {
    setSystemPropertyRule.set("robolectric.useRealDrawTraversals", "true");
    Activity activity = Robolectric.setupActivity(Activity.class);
    view = new CountingView(activity);
    activity.setContentView(view, new FrameLayout.LayoutParams(100, 100));
    shadowMainLooper().idle();
  }

  @Test
  public void circularReveal_endsAfterItsDuration() {
    Animator animator = startReveal(0);

    shadowMainLooper().idleFor(Duration.ofMillis(DURATION_MS + 50));

    assertThat(animator.isRunning()).isFalse();
    assertThat(endCount).isEqualTo(1);
  }

  @Test
  public void circularReveal_withStartDelay_endsAfterDelayAndDuration() {
    Animator animator = startReveal(200);

    shadowMainLooper().idleFor(Duration.ofMillis(200 + DURATION_MS + 50));
    assertThat(animator.isRunning()).isFalse();
    assertThat(endCount).isEqualTo(1);
  }

  @Test
  public void circularReveal_framesStopOnceItEnds() {
    startReveal(0);
    shadowMainLooper().idleFor(Duration.ofMillis(DURATION_MS + 50));
    assertThat(endCount).isEqualTo(1);
    int draws = view.drawCount;

    shadowMainLooper().idleFor(Duration.ofSeconds(1));

    assertThat(view.drawCount).isEqualTo(draws);
  }

  private Animator startReveal(long startDelay) {
    Animator animator = ViewAnimationUtils.createCircularReveal(view, 50, 50, 0f, 70f);
    animator.setDuration(DURATION_MS);
    animator.setStartDelay(startDelay);
    animator.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator animation) {
            endCount++;
          }
        });
    animator.start();
    return animator;
  }

  private static final class CountingView extends View {
    int drawCount;

    CountingView(Context context) {
      super(context);
    }

    @Override
    protected void onDraw(Canvas canvas) {
      drawCount++;
    }
  }
}
