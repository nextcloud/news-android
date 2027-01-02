package de.luhmer.owncloudnewsreader.junit_tests;

import static org.junit.Assert.assertEquals;

import android.content.ComponentName;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import de.luhmer.owncloudnewsreader.NewsReaderListActivity;
import de.luhmer.owncloudnewsreader.R;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.services.PodcastPlaybackService;
import de.luhmer.owncloudnewsreader.services.events.SyncFailedEvent;

/**
 * A Toast without text throws an exception when it is shown, so errors without a message need a
 * fallback text.
 */
@RunWith(RobolectricTestRunner.class)
public class SyncFailedMessageTest {

    private NewsReaderListActivity activity;

    @Before
    public void setUp() {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        // there is no media service to connect to in a unit test
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(
                new ComponentName(RuntimeEnvironment.getApplication(), PodcastPlaybackService.class));
        activity = Robolectric.buildActivity(NewsReaderListActivity.class).setup().get();
        ShadowToast.reset();
    }

    @Test
    public void showsFallbackIfTheErrorHasNoMessage() {
        activity.onEventMainThread(new SyncFailedEvent(new InterruptedException()));

        assertEquals(activity.getString(R.string.login_dialog_text_something_went_wrong), ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void showsTheMessageOfTheError() {
        activity.onEventMainThread(new SyncFailedEvent(new IllegalStateException("Server is down")));

        assertEquals("Server is down", ShadowToast.getTextOfLatestToast());
    }
}
