package de.luhmer.owncloudnewsreader.reader.nextcloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.nextcloud.android.sso.QueryParam;
import com.nextcloud.android.sso.aidl.NextcloudRequest;
import com.nextcloud.android.sso.api.NetworkRequest;
import com.nextcloud.android.sso.api.NextcloudAPI;
import com.nextcloud.android.sso.api.Response;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import de.luhmer.owncloudnewsreader.di.ApiProvider;
import de.luhmer.owncloudnewsreader.helper.GsonConfig;
import de.luhmer.owncloudnewsreader.ssl.MemorizingTrustManager;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/**
 * Adding a feed has to work with Retrofit (manual login) as well as with the SSO library, which
 * interpret the annotations in {@link NewsAPI} differently.
 */
@RunWith(RobolectricTestRunner.class)
public class CreateFeedTest {

    private static final String FEED_URL = "https://example.com/feed?a=b&c=d";

    private final Context context = RuntimeEnvironment.getApplication();
    private final ApiProvider apiProvider = new ApiProvider(
            new MemorizingTrustManager(context),
            context.getSharedPreferences("create_feed_test", Context.MODE_PRIVATE),
            context);

    @Test
    public void manualLogin() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"feeds\":[]}"));
            server.start();

            NewsAPI api = apiProvider.createNewsApi("http://127.0.0.1:" + server.getPort(), "user", "password");
            assertTrue(api.createFeed(FEED_URL, 3L).execute().isSuccessful());

            RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
            assertEquals("POST", request.getMethod());
            assertEquals("/index.php/apps/news/api/v1-2/feeds", request.getPath());
            assertEquals("url=https%3A%2F%2Fexample.com%2Ffeed%3Fa%3Db%26c%3Dd&folderId=3", request.getBody().readUtf8());
        }
    }

    @Test
    public void singleSignOn() throws Exception {
        FakeNetworkRequest networkRequest = new FakeNetworkRequest();

        NewsAPI api = apiProvider.createNewsApi(new NextcloudAPI(GsonConfig.GetGson(), networkRequest));
        assertTrue(api.createFeed(FEED_URL, 3L).execute().isSuccessful());

        assertEquals("POST", networkRequest.request.getMethod());
        assertEquals("/index.php/apps/news/api/v1-2/feeds", networkRequest.request.getUrl());
        Map<String, String> parameters = new HashMap<>();
        for (QueryParam parameter : networkRequest.request.getParameterV2()) {
            parameters.put(parameter.key, parameter.value);
        }
        assertEquals(Map.of("url", FEED_URL, "folderId", "3"), parameters);
    }

    private static class FakeNetworkRequest extends NetworkRequest {
        private NextcloudRequest request;

        FakeNetworkRequest() {
            super(null, null, new NextcloudAPI.ApiConnectedListener() {
                @Override
                public void onConnected() { }

                @Override
                public void onError(Exception ex) { }
            });
        }

        @Override
        protected void connect(String type) { }

        @Override
        protected Response performNetworkRequestV2(NextcloudRequest request, InputStream requestBodyInputStream) {
            this.request = request;
            return new Response(new ByteArrayInputStream("{\"feeds\":[]}".getBytes(StandardCharsets.UTF_8)), new ArrayList<>());
        }
    }
}
