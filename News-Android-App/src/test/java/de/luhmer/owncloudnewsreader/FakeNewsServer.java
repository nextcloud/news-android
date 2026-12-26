package de.luhmer.owncloudnewsreader;

import com.google.gson.Gson;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import de.luhmer.owncloudnewsreader.helper.GsonConfig;
import de.luhmer.owncloudnewsreader.reader.nextcloud.NewsAPI;
import okhttp3.HttpUrl;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import retrofit2.Retrofit;
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * A server with the parts of the News API that are needed for a sync.
 */
public class FakeNewsServer implements AutoCloseable {

    /** All requests, e.g. "folders", "unread 0", "starred 200" (the number is the offset) or "updated" */
    public final List<String> requests = new CopyOnWriteArrayList<>();
    /** This request fails */
    public volatile String failingRequest;
    /** Every batch with this article fails */
    public volatile long brokenItem = -1;
    /** Time until the server responds to "updated" */
    public volatile long updatedDelayMillis = 0;

    private final List<Map<String, Object>> items = new ArrayList<>();
    private final MockWebServer server = new MockWebServer();

    public FakeNewsServer() throws IOException {
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return respond(request.getRequestUrl());
            }
        });
        server.start();
    }

    /**
     * Like Single Sign-On, which runs the requests on the calling thread.
     */
    public NewsAPI createApi() {
        return createApi(RxJava3CallAdapterFactory.createSynchronous());
    }

    /**
     * Like a manual login, which runs the requests on another thread (see ApiProvider).
     */
    public NewsAPI createAsynchronousApi() {
        return createApi(RxJava3CallAdapterFactory.create());
    }

    private NewsAPI createApi(RxJava3CallAdapterFactory callAdapterFactory) {
        return new Retrofit.Builder()
                .baseUrl("http://127.0.0.1:" + server.getPort() + "/")
                .addConverterFactory(GsonConverterFactory.create(GsonConfig.GetGson()))
                .addCallAdapterFactory(callAdapterFactory)
                .build()
                .create(NewsAPI.class);
    }

    /**
     * Adds an article or replaces the one with the same id.
     */
    public void addItem(long id, boolean unread, boolean starred, long lastModified) {
        items.removeIf(item -> (long) item.get("id") == id);
        items.add(Map.ofEntries(Map.entry("id", id), Map.entry("feedId", 1),
                Map.entry("guid", "guid-" + id), Map.entry("guidHash", "hash-" + id),
                Map.entry("url", "https://example.com/" + id), Map.entry("title", "Article " + id),
                Map.entry("body", ""), Map.entry("pubDate", 1798106400),
                Map.entry("unread", unread), Map.entry("starred", starred),
                Map.entry("lastModified", lastModified)));
    }

    private MockResponse respond(HttpUrl url) {
        String path = url.encodedPath().substring(1);
        String request = path;
        String body = "{\"" + path + "\":[]}";
        boolean fails = false;
        long delayMillis = 0;
        if (path.equals("items/updated")) {
            request = "updated";
            delayMillis = updatedDelayMillis;
            // like the real server, which stores microseconds but also accepts seconds
            String parameter = url.queryParameter("lastModified");
            long lastModified = Long.parseLong(parameter) * (parameter.length() <= 10 ? 1_000_000 : 1);
            body = toJson(items.stream()
                    .filter(item -> (long) item.get("lastModified") >= lastModified)
                    .collect(Collectors.toList()));
        } else if (path.equals("items")) {
            boolean starred = url.queryParameter("type").equals("2");
            long offset = Long.parseLong(url.queryParameter("offset"));
            request = (starred ? "starred " : "unread ") + offset;
            List<Map<String, Object>> batch = items.stream()
                    .filter(item -> (long) item.get("id") > offset && (boolean) item.get(starred ? "starred" : "unread"))
                    .limit(Long.parseLong(url.queryParameter("batchSize")))
                    .collect(Collectors.toList());
            fails = batch.stream().anyMatch(item -> (long) item.get("id") == brokenItem);
            body = toJson(batch);
        }
        requests.add(request);
        return fails || request.equals(failingRequest)
                ? new MockResponse().setResponseCode(500)
                : new MockResponse().setBody(body).setHeadersDelay(delayMillis, TimeUnit.MILLISECONDS);
    }

    private static String toJson(List<Map<String, Object>> items) {
        return new Gson().toJson(Map.of("items", items));
    }

    @Override
    public void close() throws IOException {
        server.shutdown();
    }
}
