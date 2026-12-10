package de.luhmer.owncloudnewsreader.database;

import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_ITEMS;
import static de.luhmer.owncloudnewsreader.ListView.SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_UNREAD_ITEMS;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import de.luhmer.owncloudnewsreader.database.model.RssItemDao;

public class DatabaseConnectionOrmSearchTest {

    private static final List<String> SEARCH_COLUMNS = Arrays.asList(
            RssItemDao.Properties.Title.columnName,
            RssItemDao.Properties.Body.columnName
    );

    @Test
    public void folderSearchAppliesUnreadFilterBeforeSearchPredicate() {
        String sql = DatabaseConnectionOrm.getAllItemsIdsForFolderSQLSearch(
                1L,
                true,
                DatabaseConnectionOrm.SORT_DIRECTION.desc,
                SEARCH_COLUMNS,
                "Android"
        );

        assertTrue(sql.contains(RssItemDao.Properties.Read_temp.columnName + " != 1"));
        assertTrue(sql.contains("AND (title LIKE \"%Android%\" OR body LIKE \"%Android%\")"));
    }

    @Test
    public void allUnreadSearchAlwaysAppliesUnreadFilter() {
        String sql = DatabaseConnectionOrm.getAllItemsIdsForFolderSQLSearch(
                ALL_UNREAD_ITEMS.getValue(),
                false,
                DatabaseConnectionOrm.SORT_DIRECTION.desc,
                SEARCH_COLUMNS,
                "Android"
        );

        assertTrue(sql.contains("WHERE " + RssItemDao.Properties.Read_temp.columnName + " != 1 AND ("));
    }

    @Test
    public void allItemsSearchKeepsReadAndUnreadItems() {
        String sql = DatabaseConnectionOrm.getAllItemsIdsForFolderSQLSearch(
                ALL_ITEMS.getValue(),
                true,
                DatabaseConnectionOrm.SORT_DIRECTION.desc,
                SEARCH_COLUMNS,
                "Android"
        );

        assertFalse(sql.contains(RssItemDao.Properties.Read_temp.columnName));
    }
}
