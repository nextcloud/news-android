package de.luhmer.owncloudnewsreader.helper;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.nextcloud.android.sso.exceptions.NextcloudHttpRequestFailedException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.IOException;

import okhttp3.ResponseBody;
import retrofit2.HttpException;
import retrofit2.Response;

@RunWith(RobolectricTestRunner.class)
public class NewsAppAvailabilityTest {

    @Test
    public void singleSignOn() {
        assertTrue(NewsAppAvailability.isNewsAppMissing(ssoError(404)));
        assertTrue(NewsAppAvailability.isNewsAppMissing(ssoError(302)));
        assertFalse(NewsAppAvailability.isNewsAppMissing(ssoError(401)));
        assertFalse(NewsAppAvailability.isNewsAppMissing(ssoError(503)));
    }

    @Test
    public void manualLogin() {
        assertTrue(NewsAppAvailability.isNewsAppMissing(retrofitError(404)));
        assertFalse(NewsAppAvailability.isNewsAppMissing(retrofitError(401)));
    }

    @Test
    public void wrappedErrorOfTheSync() {
        assertTrue(NewsAppAvailability.isNewsAppMissing(new RuntimeException(ssoError(404))));
    }

    @Test
    public void otherErrors() {
        assertFalse(NewsAppAvailability.isNewsAppMissing(new IOException("404")));
        assertFalse(NewsAppAvailability.isNewsAppMissing(null));
    }

    private static Throwable ssoError(int statusCode) {
        return new NextcloudHttpRequestFailedException(RuntimeEnvironment.getApplication(), statusCode, null);
    }

    private static Throwable retrofitError(int statusCode) {
        return new HttpException(Response.error(statusCode, ResponseBody.create("", null)));
    }
}
