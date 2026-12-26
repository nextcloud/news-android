package de.luhmer.owncloudnewsreader.junit_tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.speech.tts.TextToSpeech;
import android.support.v4.media.session.PlaybackStateCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowTextToSpeech;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import de.luhmer.owncloudnewsreader.R;
import de.luhmer.owncloudnewsreader.model.TTSItem;
import de.luhmer.owncloudnewsreader.services.podcast.PlaybackService;
import de.luhmer.owncloudnewsreader.services.podcast.TTSPlaybackService;

@RunWith(RobolectricTestRunner.class)
public class TTSPlaybackServiceTest {

    private static TTSPlaybackService createService() {
        PlaybackService.PodcastStatusListener listener = new PlaybackService.PodcastStatusListener() {
            @Override
            public void podcastStatusUpdated() { }

            @Override
            public void podcastCompleted() { }
        };
        TTSItem item = new TTSItem(1, "author", "title", "Some text.", null);
        return new TTSPlaybackService(RuntimeEnvironment.getApplication(), listener, item);
    }

    @Test
    @Config(shadows = NoEngineTextToSpeech.class)
    public void testMissingEngineEndsInErrorState() {
        TTSPlaybackService service = createService();
        assertEquals(PlaybackStateCompat.STATE_ERROR, service.getStatus());
        assertErrorToastShown();
        assertControlsAreSafe(service);
    }

    @Test
    public void testLateInitFailureEndsInErrorState() {
        TTSPlaybackService service = createService();
        assertEquals(PlaybackStateCompat.STATE_CONNECTING, service.getStatus());

        service.onInit(TextToSpeech.ERROR);
        assertEquals(PlaybackStateCompat.STATE_ERROR, service.getStatus());
        assertErrorToastShown();
        assertControlsAreSafe(service);
    }

    @Test
    public void testSuccessfulInitStartsPlaying() {
        TTSPlaybackService service = createService();
        service.onInit(TextToSpeech.SUCCESS);
        assertEquals(PlaybackStateCompat.STATE_PLAYING, service.getStatus());
        assertNull(ShadowToast.getLatestToast());
    }

    private static void assertErrorToastShown() {
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.toast_tts_not_available),
                ShadowToast.getTextOfLatestToast());
    }

    private static void assertControlsAreSafe(TTSPlaybackService service) {
        service.playbackSpeedChanged(1.5f);
        service.pause();
        service.play();
        assertEquals(PlaybackStateCompat.STATE_ERROR, service.getStatus());
        service.destroy();
    }

    /**
     * Behaves like Android does without a visible engine: the error is reported while the
     * TextToSpeech constructor is still running.
     */
    @Implements(TextToSpeech.class)
    public static class NoEngineTextToSpeech extends ShadowTextToSpeech {

        @RealObject
        private TextToSpeech realTts;

        @Implementation
        protected int initTts() {
            ReflectionHelpers.callInstanceMethod(TextToSpeech.class, realTts, "dispatchOnInit",
                    ClassParameter.from(int.class, TextToSpeech.ERROR));
            return TextToSpeech.ERROR;
        }
    }
}
