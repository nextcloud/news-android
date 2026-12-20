package de.luhmer.owncloudnewsreader.helper;

import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_DOWNLOADED_PODCASTS;
import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_ITEMS;
import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

import de.luhmer.owncloudnewsreader.SettingsActivity;
import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.database.model.Feed;
import de.luhmer.owncloudnewsreader.database.model.RssItem;
import de.luhmer.owncloudnewsreader.services.PodcastDownloadService;

@RunWith(RobolectricTestRunner.class)
public class SearchTest {

    private static final long FEED_ID = 1L;

    private final Context context = RuntimeEnvironment.getApplication();
    private SharedPreferences prefs;
    private DatabaseConnectionOrm dbConn;

    @Before
    public void setUp() {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        dbConn = new DatabaseConnectionOrm(context);
        prefs = context.getSharedPreferences("search-test", Context.MODE_PRIVATE);
        prefs.edit().putString(SettingsActivity.SP_SORT_ORDER, "0").commit();

        Feed feed = new Feed(FEED_ID);
        feed.setFeedTitle("Feed");
        dbConn.insertNewFeed(Collections.singletonList(feed));
    }

    @Test
    public void quotesAndWildcardsAreMatchedLiterally() {
        insertItem(1, "It's \"50%\" off_today \\o/", "a");
        insertItem(2, "It's \"50 \" offXtoday /o/", "b");

        for (String text : Arrays.asList("\"50%\"", "50%", "off_today", "\\o/", "it's \"50%")) {
            assertEquals(text, Collections.singletonList(1L), searchFolder(ALL_ITEMS.getValue(), text));
            assertEquals(text, Collections.singletonList(1L), searchFeed(text));
        }
        assertEquals(Arrays.asList(1L, 2L), searchFeed("it's"));
    }

    @Test
    public void articlesWithTheSameFingerprintAreListedOnce() {
        insertItem(1, "How to ORDER BY date", "same");
        insertItem(2, "How to ORDER BY date", "same");

        assertEquals(1, searchFolder(ALL_ITEMS.getValue(), "order by").size());
        assertEquals(1, searchFeed("ORDER BY").size());
    }

    @Test
    public void downloadedPodcastsSearchOnlyFindsDownloadedFiles() throws Exception {
        insertItem(1, "Episode 1", "downloaded");
        insertItem(2, "Episode 2", "deleted");
        insertItem(3, "Episode 3", "never-downloaded");
        podcastFile("downloaded").createNewFile();
        podcastFile("deleted"); // only the directory is left

        assertEquals(Collections.singletonList(1L), searchFolder(ALL_DOWNLOADED_PODCASTS.getValue(), "episode"));
    }

    private File podcastFile(String fingerprint) {
        return new File(PodcastDownloadService.getUrlToPodcastFile(context, fingerprint, "https://example.com/episode.mp3", true));
    }

    private void insertItem(long id, String title, String fingerprint) {
        RssItem item = new RssItem(id);
        item.setFeedId(FEED_ID);
        item.setTitle(title);
        item.setBody("");
        item.setAuthor("");
        item.setGuid("guid-" + id);
        item.setGuidHash("guid-hash-" + id);
        item.setFingerprint(fingerprint);
        item.setEnclosureLink("https://example.com/episode.mp3");
        item.setPubDate(new Date(id));
        item.setRead_temp(false);
        item.setStarred_temp(false);
        dbConn.insertNewItems(Collections.singletonList(item));
    }

    private List<Long> searchFolder(long folderId, String text) {
        return ids(Search.PerformSearch(context, folderId, null, text, prefs));
    }

    private List<Long> searchFeed(String text) {
        return ids(Search.PerformSearch(context, null, FEED_ID, text, prefs));
    }

    private static List<Long> ids(List<RssItem> items) {
        return items.stream().map(RssItem::getId).collect(Collectors.toList());
    }
}
