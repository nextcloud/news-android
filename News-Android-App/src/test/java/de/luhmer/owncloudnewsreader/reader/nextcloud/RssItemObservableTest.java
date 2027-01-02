package de.luhmer.owncloudnewsreader.reader.nextcloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.function.BooleanSupplier;

import de.luhmer.owncloudnewsreader.Constants;
import de.luhmer.owncloudnewsreader.FakeNewsServer;
import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.database.model.RssItem;
import io.reactivex.rxjava3.core.Observable;

/**
 * The initial sync may be interrupted at any time and has to be continued by the next sync.
 */
@RunWith(RobolectricTestRunner.class)
public class RssItemObservableTest {

    private static final int BATCH = RssItemObservable.INITIAL_SYNC_BATCH_SIZE;
    private static final int UNREAD = 2 * BATCH + 10;
    private static final int STARRED = 5;

    private static final BooleanSupplier NOT_STOPPED = () -> false;
    private final BooleanSupplier stopAfterFirstRequest = () -> !requests().isEmpty();

    private FakeNewsServer server;
    private DatabaseConnectionOrm dbConn;
    private SharedPreferences prefs;

    @Before
    public void setUp() throws IOException {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        Context context = RuntimeEnvironment.getApplication();
        dbConn = new DatabaseConnectionOrm(context);
        prefs = context.getSharedPreferences("RssItemObservableTest", Context.MODE_PRIVATE);

        server = new FakeNewsServer();
        // The oldest article was changed last, so an incremental sync returns none of the others
        for (int id = 1; id <= UNREAD; id++) {
            server.addItem(id, true, false, id == 1 ? 9000 : 1000);
        }
        for (int id = UNREAD + 1; id <= UNREAD + STARRED; id++) {
            server.addItem(id, false, true, 1000);
        }
    }

    @After
    public void tearDown() throws IOException {
        server.close();
    }

    @Test
    public void downloadsUnreadAndStarredArticles() {
        assertEquals(List.of(BATCH, 2 * BATCH, UNREAD, UNREAD + STARRED), sync(NOT_STOPPED));

        assertEquals(UNREAD + STARRED, storedItems());
        assertEquals(List.of("unread 0", "unread " + BATCH, "unread " + 2 * BATCH, "starred 0"), requests());
    }

    @Test
    public void syncsIncrementallyOnceCompleted() {
        sync(NOT_STOPPED);
        requests().clear();

        sync(NOT_STOPPED);

        assertEquals(List.of("updated"), requests());
    }

    @Test
    public void continuesAfterBeingStopped() {
        sync(stopAfterFirstRequest);
        assertEquals(BATCH, storedItems());
        requests().clear();

        sync(NOT_STOPPED);

        assertEquals(List.of("unread " + BATCH, "unread " + 2 * BATCH, "starred 0"), requests());
        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void continuesAfterFailedRequest() {
        server.failingRequest = "unread " + BATCH;
        assertThrows(RuntimeException.class, () -> sync(NOT_STOPPED));
        assertEquals(BATCH, storedItems());

        server.failingRequest = null;
        sync(NOT_STOPPED);

        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void continuesWithStarredArticles() {
        server.failingRequest = "starred 0";
        assertThrows(RuntimeException.class, () -> sync(NOT_STOPPED));
        assertEquals(UNREAD, storedItems());
        requests().clear();

        server.failingRequest = null;
        sync(NOT_STOPPED);

        assertEquals(List.of("starred 0"), requests());
        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void changesFromElsewhereDuringInitialSyncArrive() {
        sync(stopAfterFirstRequest);
        // an article that is already stored is read on another device, then a new article arrives
        long now = System.currentTimeMillis() * 1000;
        long newArticle = UNREAD + STARRED + 1;
        server.addItem(1, false, false, now);
        server.addItem(newArticle, true, false, now + 1_000_000);
        sync(NOT_STOPPED);
        assertEquals(newArticle, storedItems());
        assertFalse(dbConn.getRssItemById(1).getRead());

        sync(NOT_STOPPED);

        assertTrue(dbConn.getRssItemById(1).getRead());
        // the new article was already counted by the initial sync
        assertEquals(0, prefs.getInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, -1));

        // afterwards, only changes since the latest one are requested
        server.addItem(2, false, false, now - 1);
        sync(NOT_STOPPED);
        assertFalse(dbConn.getRssItemById(2).getRead());
    }

    @Test
    public void articlesFromElsewhereDontMoveThePosition() {
        sync(stopAfterFirstRequest);
        // e.g. "download more items" while the initial sync is still incomplete
        dbConn.insertNewItems(List.of(item(UNREAD)));

        sync(NOT_STOPPED);

        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void startsAgainAfterNewLogin() {
        sync(stopAfterFirstRequest);
        dbConn.resetDatabase();

        sync(NOT_STOPPED);

        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void newArticlesArriveEvenIfTheInitialSyncCannotContinue() {
        server.brokenItem = BATCH + 5;
        assertThrows(RuntimeException.class, () -> sync(NOT_STOPPED));
        assertEquals(BATCH, storedItems());

        long newArticle = UNREAD + STARRED + 1;
        server.addItem(newArticle, true, false, System.currentTimeMillis() * 1000);
        assertThrows(RuntimeException.class, () -> sync(NOT_STOPPED));
        assertEquals(BATCH + 1, storedItems());
        assertFalse(dbConn.getRssItemById(newArticle).getRead());

        // the initial sync still continues where it stopped
        server.brokenItem = -1;
        sync(NOT_STOPPED);
        assertEquals(UNREAD + STARRED + 1, storedItems());
    }

    @Test
    public void incrementalSyncWaitsForTheArticlesWithAManualLogin() {
        sync(NOT_STOPPED);
        server.addItem(UNREAD + STARRED + 1, true, false, System.currentTimeMillis() * 1000);
        server.updatedDelayMillis = 500;

        sync(server.createAsynchronousApi(), NOT_STOPPED);

        assertEquals(UNREAD + STARRED + 1, storedItems());
        assertEquals(1, prefs.getInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, -1));
    }

    @Test
    public void restartedInitialSyncDownloadsEverything() {
        sync(NOT_STOPPED);
        dbConn.resetDatabase();
        RssItemObservable.restartInitialSync(prefs);
        // e.g. a request that was still running during the reset
        dbConn.insertNewItems(List.of(item(UNREAD)));

        sync(NOT_STOPPED);

        assertEquals(UNREAD + STARRED, storedItems());
    }

    @Test
    public void articleWithoutOptionalValuesIsParsed() {
        JsonObject json = new JsonObject();
        json.addProperty("id", 1);
        json.addProperty("feedId", 1);
        json.addProperty("unread", true);
        json.addProperty("starred", false);
        json.add("pubDate", JsonNull.INSTANCE);
        json.add("guid", JsonNull.INSTANCE);

        dbConn.insertNewItems(List.of(InsertRssItemIntoDatabase.parseItem(json)));

        assertEquals(1, storedItems());
    }

    /**
     * @return the reported progress
     */
    private List<Integer> sync(BooleanSupplier isStopped) {
        return sync(server.createApi(), isStopped);
    }

    private List<Integer> sync(NewsAPI api, BooleanSupplier isStopped) {
        return Observable.fromPublisher(new RssItemObservable(dbConn, api, prefs, isStopped)).toList().blockingGet();
    }

    private List<String> requests() {
        return server.requests;
    }

    private long storedItems() {
        return dbConn.getLongValueBySQL("SELECT COUNT(*) FROM RSS_ITEM");
    }

    private static RssItem item(long id) {
        RssItem item = new RssItem();
        item.setId(id);
        item.setFeedId(1);
        item.setAuthor("");
        item.setGuid("guid-" + id);
        item.setGuidHash("hash-" + id);
        item.setFingerprint("");
        item.setLastModified(new Date(1000));
        return item;
    }
}
