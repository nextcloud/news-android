package de.luhmer.owncloudnewsreader.reader.nextcloud;

import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import de.luhmer.owncloudnewsreader.Constants;
import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.model.RssItem;
import de.luhmer.owncloudnewsreader.reader.FeedItemTags;
import io.reactivex.rxjava3.annotations.NonNull;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.ObservableSource;
import io.reactivex.rxjava3.core.Observer;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.functions.Function;
import okhttp3.ResponseBody;
import okio.BufferedSource;
import retrofit2.Response;

/**
 * onNext returns the current amount of synced items
 */
public class RssItemObservable implements Publisher<Integer> {

    private final DatabaseConnectionOrm mDbConn;
    private final NewsAPI mNewsApi;
    private final SharedPreferences mPrefs;
    private static final String TAG = RssItemObservable.class.getCanonicalName();

    // On servers with many articles the time per request barely depends on the number of requested
    // articles (e.g. 25s for 200 and 29s for 1000 articles), so few large requests are much faster.
    // Larger responses may exceed the memory of small servers and phones, though.
    static final int INITIAL_SYNC_BATCH_SIZE = 300;

    // The incremental sync gets all articles in one response and stores them in chunks of this size
    private static final int INCREMENTAL_INSERT_BUFFER_SIZE = 100;

    // Position of the initial sync, only present while it isn't completed
    private static final String INITIAL_SYNC_OFFSET = "INITIAL_SYNC_OFFSET";
    private static final String INITIAL_SYNC_STARRED = "INITIAL_SYNC_STARRED";

    // Start of the initial sync in seconds, only present until the first incremental sync succeeded
    private static final String INITIAL_SYNC_START = "INITIAL_SYNC_START";
    private static final long CLOCK_TOLERANCE_SECONDS = 60 * 60; // the clock of the phone may be ahead

    private final BooleanSupplier mIsStopped;

    /**
     * @param isStopped if it returns true, the initial sync stops after the current request. The
     *                  next sync continues from there.
     */
    public RssItemObservable(DatabaseConnectionOrm dbConn, NewsAPI newsApi, SharedPreferences prefs, BooleanSupplier isStopped) {
        this.mDbConn = dbConn;
        this.mNewsApi = newsApi;
        this.mPrefs = prefs;
        this.mIsStopped = isStopped;
    }

    @Override
    public void subscribe(Subscriber<? super Integer> s) {
        try {
            sync(s);
            s.onComplete();
        } catch (Exception ex) {
            s.onError(ex);
        }
    }

    public static Observable<RssItem> events(final BufferedSource source) {
        return Observable.create(e -> {
            try {
                InputStreamReader isr = new InputStreamReader(source.inputStream());
                BufferedReader br = new BufferedReader(isr);

                try (isr; br; JsonReader reader = new JsonReader(br)) {
                    reader.beginObject();

                    String currentName;
                    while (reader.hasNext() && (currentName = reader.nextName()) != null) {
                        if (currentName.equals("items")) {
                            break;
                        } else {
                            reader.skipValue();
                        }
                    }

                    reader.beginArray();
                    while (reader.hasNext()) {
                        JsonObject jsonObj = getJsonObjectFromReader(reader);
                        RssItem item = InsertRssItemIntoDatabase.parseItem(Objects.requireNonNull(jsonObj));
                        e.onNext(item);
                    }
                    reader.endArray();
                }
            } catch (IOException | NullPointerException err) {
                err.printStackTrace();
                e.onError(err);
            }
            e.onComplete();
        });
    }

    private static long getMaxIdFromItems(List<RssItem> buffer) {
        long max = 0;
        for (RssItem item : buffer) {
            if (item.getId() > max) {
                max = item.getId();
            }
        }
        return max;
    }

    public static boolean performDatabaseBatchInsert(DatabaseConnectionOrm dbConn, List<RssItem> buffer) {
        Log.v(TAG, "performDatabaseBatchInsert() called with [" + buffer.size() + " rss items]");
        dbConn.insertNewItems(buffer);
        buffer.clear();
        return true;
    }

    public void sync(Subscriber<? super Integer> subscriber) throws IOException {
        mDbConn.clearDatabaseOverSize();

        long lastModified = mDbConn.getLastModified();

        // An interrupted initial sync has to be continued: an incremental sync only returns articles
        // that changed since the latest one in the database, so the missing ones would never arrive
        if (lastModified == 0 || mPrefs.contains(INITIAL_SYNC_OFFSET)) {
            initialSync(subscriber, lastModified == 0);
        } else {
            incrementalSync(lastModified);
        }
    }

    /**
     * Returns after all updated articles are stored.
     */
    private void incrementalSync(long lastModified) {
        Log.v(TAG, "Incremental sync!!");
        //First reset the count of last updated items
        mPrefs.edit().putInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, 0).apply();

        // long highestItemIdBeforeSync = mDbConn.getHighestItemId();

        // The initial sync doesn't notice if an article changes after it was downloaded, so the
        // first incremental sync has to ask for all changes since the initial sync started
        long updatedSince = mPrefs.getLong(INITIAL_SYNC_START, lastModified);

        // Get all updated items. With a manual login the request runs on another thread, so wait for
        // it - otherwise the sync would be reported as finished while articles are still being stored
        mNewsApi.updatedItems(updatedSince, Integer.parseInt(FeedItemTags.ALL.toString()), 0)
                .flatMap((Function<ResponseBody, ObservableSource<RssItem>>) responseBody -> events(responseBody.source()))
                .doOnEach(new Observer<>() {
                    int totalUpdatedUnreadItemCount = 0;
                    final List<RssItem> buffer = new ArrayList<>(INCREMENTAL_INSERT_BUFFER_SIZE);

                    @Override
                    public void onSubscribe(@NonNull Disposable d) {
                        // not called by doOnEach
                    }

                    @Override
                    public void onNext(@NonNull RssItem rssItem) {
                        long rssLastModified = rssItem.getLastModified().getTime();
                        // Log.v(TAG, "onNext() rssItem: " + rssItem.getTitle() + " - " + rssItem.getLastModified());

                        // If updated item is unread and was modified after the last sync
                        if (!rssItem.getRead() && rssLastModified > lastModified) {
                            totalUpdatedUnreadItemCount++;
                        }

                        buffer.add(rssItem);
                        if (buffer.size() >= INCREMENTAL_INSERT_BUFFER_SIZE) {
                            Log.v(TAG, "onNext() buffer size exceeded - insert items: " + buffer.size());
                            performDatabaseBatchInsert(mDbConn, buffer);
                        }
                    }

                    @Override
                    public void onError(@NonNull Throwable e) {
                        Log.e(TAG, "onError() called with: e = [" + e + "]");
                    }

                    @Override
                    public void onComplete() {
                        Log.v(TAG, "onComplete() called - items: " + buffer.size());
                        performDatabaseBatchInsert(mDbConn, buffer);

                        //If no exception occurs, set the number of updated items
                        SharedPreferences.Editor editor = mPrefs.edit()
                                .putInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, totalUpdatedUnreadItemCount);
                        if (!mPrefs.contains(INITIAL_SYNC_OFFSET)) { // still needed until the initial sync is completed
                            editor.remove(INITIAL_SYNC_START);
                        }
                        editor.apply();
                    }
                })
                .ignoreElements()
                .onErrorComplete()
                .blockingAwait();
    }

    /**
     * Lets the next sync download all articles again. Has to be called when the database is reset.
     */
    public static void restartInitialSync(SharedPreferences prefs) {
        prefs.edit()
                .putLong(INITIAL_SYNC_START, System.currentTimeMillis() / 1000 - CLOCK_TOLERANCE_SECONDS)
                .putBoolean(INITIAL_SYNC_STARRED, false)
                .putLong(INITIAL_SYNC_OFFSET, 0)
                .apply();
    }

    private void initialSync(Subscriber<? super Integer> subscriber, boolean startFromScratch) throws IOException {
        if (startFromScratch) {
            restartInitialSync(mPrefs);
        }
        boolean starred = mPrefs.getBoolean(INITIAL_SYNC_STARRED, false);
        long offset = mPrefs.getLong(INITIAL_SYNC_OFFSET, 0);
        int totalCount = 0;

        Log.v(TAG, "Initial sync - download all available unread and starred articles - starred=" + starred + ", offset=" + offset);

        while (!mIsStopped.getAsBoolean()) {
            List<RssItem> buffer;
            try {
                buffer = downloadInitialSyncBatch(starred, offset);
            } catch (IOException | RuntimeException ex) {
                // If this position fails every time, the initial sync never completes. Get at least
                // the new articles, the next sync tries the position again.
                incrementalSync(mDbConn.getLastModified());
                throw ex;
            }
            int requestCount = buffer.size();
            boolean phaseCompleted = requestCount < INITIAL_SYNC_BATCH_SIZE;
            boolean nextStarred = starred || phaseCompleted;
            long nextOffset = phaseCompleted ? 0 : getMaxIdFromItems(buffer);
            boolean completed = starred && phaseCompleted;

            performDatabaseBatchInsert(mDbConn, buffer);
            if (completed) {
                mPrefs.edit().remove(INITIAL_SYNC_OFFSET).remove(INITIAL_SYNC_STARRED).apply();
            } else {
                saveInitialSyncPosition(nextStarred, nextOffset);
            }

            totalCount += requestCount;
            Log.v(TAG, "[" + (starred ? "starred" : "unread") + "] offset=" + offset + ", requestCount=" + requestCount + ", total downloaded=" + totalCount);
            if (!starred) {
                mPrefs.edit().putInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, totalCount).apply();
            }
            subscriber.onNext(totalCount);

            if (completed) {
                return;
            }
            starred = nextStarred;
            offset = nextOffset;
        }
    }

    private void saveInitialSyncPosition(boolean starred, long offset) {
        mPrefs.edit().putBoolean(INITIAL_SYNC_STARRED, starred).putLong(INITIAL_SYNC_OFFSET, offset).apply();
    }

    private List<RssItem> downloadInitialSyncBatch(boolean starred, long offset) throws IOException {
        FeedItemTags type = starred ? FeedItemTags.ALL_STARRED : FeedItemTags.ALL;
        Response<List<RssItem>> response = mNewsApi.items(INITIAL_SYNC_BATCH_SIZE, offset, Integer.parseInt(type.toString()), 0, starred, true).execute();

        // Single Sign-On also reports e.g. a lost connection as an unsuccessful response
        if (!response.isSuccessful() || response.body() == null) {
            ResponseBody errorBody = response.errorBody();
            throw new IOException("HTTP " + response.code() + (errorBody != null ? " - " + errorBody.string() : ""));
        }
        return response.body();
    }

    private static JsonObject getJsonObjectFromReader(JsonReader jsonReader) {
        JsonObject jObj = new JsonObject();
        JsonToken tokenInstance;
        try {
            tokenInstance = jsonReader.peek();
            if(tokenInstance == JsonToken.BEGIN_OBJECT)
                jsonReader.beginObject();
            else if (tokenInstance == JsonToken.BEGIN_ARRAY)
                jsonReader.beginArray();

            while(jsonReader.hasNext()) {
                JsonToken token;
                String name;
                try {
                    name = jsonReader.nextName();
                    token = jsonReader.peek();

                    //Log.d(TAG, token.toString());

                    switch(token) {
                        case NUMBER:
                            jObj.addProperty(name, jsonReader.nextLong());
                            break;
                        case NULL:
                            jsonReader.skipValue();
                            break;
                        case BOOLEAN:
                            jObj.addProperty(name, jsonReader.nextBoolean());
                            break;
                        case BEGIN_OBJECT:
                            jObj.add(name, getJsonObjectFromReader(jsonReader));
                            break;
                        case BEGIN_ARRAY:
                            jsonReader.skipValue();
                            break;
                        default:
                            jObj.addProperty(name, jsonReader.nextString());
                    }
                } catch(Exception ex) {
                    ex.printStackTrace();
                    jsonReader.skipValue();
                }
            }

            if(tokenInstance == JsonToken.BEGIN_OBJECT)
                jsonReader.endObject();
            else if (tokenInstance == JsonToken.BEGIN_ARRAY)
                jsonReader.endArray();

            return jObj;
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }
}
