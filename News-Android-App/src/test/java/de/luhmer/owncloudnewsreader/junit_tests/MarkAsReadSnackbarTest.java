package de.luhmer.owncloudnewsreader.junit_tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

import de.luhmer.owncloudnewsreader.NewsReaderListActivity;
import de.luhmer.owncloudnewsreader.R;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.services.PodcastPlaybackService;

/**
 * Verifies that the "marked as read" message shows up above the button at the bottom instead of
 * hiding the search field in the toolbar, see
 * <a href="https://github.com/nextcloud/news-android/issues/1744">#1744</a>.
 */
@RunWith(RobolectricTestRunner.class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MarkAsReadSnackbarTest {

    private NewsReaderListActivity activity;

    @Before
    public void setUp() {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        // there is no media service to connect to in a unit test
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(
                new ComponentName(RuntimeEnvironment.getApplication(), PodcastPlaybackService.class));
        activity = Robolectric.buildActivity(NewsReaderListActivity.class).setup().get();
        idleFor(1000);
    }

    @Test
    public void snackbarSitsAboveTheButtonAfterDraggingItToTheTarget() {
        View fab = activity.findViewById(R.id.fab_done_all);
        int restingTop = topOnScreen(fab);

        dragToTarget(fab);
        idleFor(500);

        assertEquals("button must be back in place", restingTop, topOnScreen(fab));

        View snackbarText = activity.findViewById(com.google.android.material.R.id.snackbar_text);
        assertNotNull("snackbar must be shown", snackbarText);
        View snackbar = (View) snackbarText.getParent().getParent();

        View toolbar = activity.findViewById(R.id.toolbar);
        assertTrue("snackbar must not cover the toolbar",
                topOnScreen(snackbar) >= topOnScreen(toolbar) + toolbar.getHeight());

        // directly above the resting position, not above the spot where the button was dropped
        int gap = restingTop - (topOnScreen(snackbar) + snackbar.getHeight());
        assertTrue("snackbar must sit right above the button, but the gap is " + gap + "px",
                gap >= 0 && gap <= fab.getHeight() / 2);
    }

    private void dragToTarget(View fab) {
        View target = activity.findViewById(R.id.target_done_all);
        long downTime = SystemClock.uptimeMillis();

        touch(fab, downTime, MotionEvent.ACTION_DOWN, fab);
        touch(fab, downTime, MotionEvent.ACTION_MOVE, target);
        touch(fab, downTime, MotionEvent.ACTION_UP, target);
    }

    /** Sends a touch event to the button, with the finger on the center of the given view. */
    private void touch(View fab, long downTime, int action, View finger) {
        int[] location = new int[2];
        finger.getLocationOnScreen(location);
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                location[0] + finger.getWidth() / 2f, location[1] + finger.getHeight() / 2f, 0);
        fab.dispatchTouchEvent(event);
        event.recycle();
    }

    private int topOnScreen(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return location[1];
    }

    private void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }
}
