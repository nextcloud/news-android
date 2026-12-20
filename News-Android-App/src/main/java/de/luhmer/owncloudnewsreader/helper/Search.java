package de.luhmer.owncloudnewsreader.helper;

import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_DOWNLOADED_PODCASTS;
import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_STARRED_ITEMS;
import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_UNREAD_ITEMS;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import de.luhmer.owncloudnewsreader.SettingsActivity;
import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.model.RssItem;
import de.luhmer.owncloudnewsreader.database.model.RssItemDao;

public class Search {

    private static final String SEARCH_IN_TITLE = "0";
    private static final String SEARCH_IN_BODY = "1";
    private static final String SEARCH_IN_BOTH = "2";

    public static List<RssItem> PerformSearch(Context context, Long idFolder, Long idFeed, String searchString, SharedPreferences mPrefs) {
        DatabaseConnectionOrm.SORT_DIRECTION sortDirection = DatabaseUtilsKt.getSortDirectionFromSettings(mPrefs);
        DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(context);
        boolean onlyUnread = mPrefs.getBoolean(SettingsActivity.CB_SHOWONLYUNREAD_STRING, false);
        String sqlSelectStatement = null;
        if (idFeed != null) {
            // Same filters as NewsReaderDetailFragment.UpdateCurrentRssViewTask: a feed opened from
            // "All unread" only shows unread items, a feed opened from "Starred" only starred items.
            if (idFolder != null && idFolder == ALL_UNREAD_ITEMS.getValue()) {
                onlyUnread = true;
            }
            boolean onlyStarred = idFolder != null && idFolder == ALL_STARRED_ITEMS.getValue();
            sqlSelectStatement = getFeedSQLStatement(idFeed, sortDirection, searchString, dbConn, mPrefs, onlyUnread, onlyStarred);
        } else if (idFolder != null) {
            sqlSelectStatement = getFolderSQLStatement(idFolder, sortDirection, searchString, dbConn, mPrefs, onlyUnread, context);
        }

        List<RssItem> items = new ArrayList<>();
        if (sqlSelectStatement != null) {
            dbConn.insertIntoRssCurrentViewTable(sqlSelectStatement);
            items = dbConn.getCurrentRssItemView(0);
        }
        if (idFolder != null && idFolder == ALL_DOWNLOADED_PODCASTS.getValue()) {
            // Deleting a podcast leaves its directory behind, so check for the file (like the article list)
            items = items.stream()
                    .filter(rss -> DatabaseConnectionOrm.ParsePodcastItemFromRssItem(context, rss).offlineCached)
                    .collect(Collectors.toList());
        }
        return items;

    }



    private static String getFeedSQLStatement(final long idFeed,
                                       final DatabaseConnectionOrm.SORT_DIRECTION sortDirection,
                                       final String searchString,
                                       final DatabaseConnectionOrm dbConn,
                                       final SharedPreferences mPrefs,
                                       final boolean onlyUnread,
                                       final boolean onlyStarred) {
        String sql = "";
        String searchIn = mPrefs.getString(SettingsActivity.SP_SEARCH_IN, SEARCH_IN_BOTH);
        if(searchIn.equals(SEARCH_IN_TITLE)) {
            sql = dbConn.getAllItemsIdsForFeedSQLFilteredByTitle(idFeed, onlyUnread, onlyStarred, sortDirection, searchString);
        } else if(searchIn.equals(SEARCH_IN_BODY)) {
            sql = dbConn.getAllItemsIdsForFeedSQLFilteredByBodySQL(idFeed, onlyUnread, onlyStarred, sortDirection, searchString);
        } else if (searchIn.equals(SEARCH_IN_BOTH)) {
            sql = dbConn.getAllItemsIdsForFeedSQLFilteredByTitleAndBodySQL(idFeed, onlyUnread, onlyStarred, sortDirection, searchString);
        }
        return sql;
    }

    private static String getFolderSQLStatement(final long ID_FOLDER,
                                         final DatabaseConnectionOrm.SORT_DIRECTION sortDirection,
                                         final String searchString,
                                         final DatabaseConnectionOrm dbConn,
                                         final SharedPreferences mPrefs,
                                         final boolean onlyUnread,
                                         final Context context) {
        String sql = "";
        String searchIn = mPrefs.getString(SettingsActivity.SP_SEARCH_IN, SEARCH_IN_BOTH);
        if(searchIn.equals(SEARCH_IN_TITLE)) {
            sql = dbConn.getAllItemsIdsForFolderSQLSearch(ID_FOLDER, onlyUnread, sortDirection, Collections.singletonList(RssItemDao.Properties.Title.columnName), searchString, context);
        } else if(searchIn.equals(SEARCH_IN_BODY)) {
            sql = dbConn.getAllItemsIdsForFolderSQLSearch(ID_FOLDER, onlyUnread, sortDirection, Collections.singletonList(RssItemDao.Properties.Body.columnName), searchString, context);
        } else if(searchIn.equals(SEARCH_IN_BOTH)) {
            var columns = Arrays.asList(RssItemDao.Properties.Body.columnName, RssItemDao.Properties.Title.columnName);
            sql = dbConn.getAllItemsIdsForFolderSQLSearch(ID_FOLDER, onlyUnread, sortDirection, columns, searchString, context);
        }

        return sql;
    }
}
