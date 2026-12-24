package de.luhmer.owncloudnewsreader.reader.nextcloud;

import static org.junit.Assert.assertEquals;

import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.util.List;

import de.luhmer.owncloudnewsreader.database.model.RssItem;
import de.luhmer.owncloudnewsreader.helper.GsonConfig;
import okio.Buffer;

public class RssItemParsingTest {

    private static final String ITEMS_WITH_NULL_BODY = "{\"items\":["
            + "{\"id\":1,\"guid\":\"a\",\"guidHash\":\"0cc1\",\"url\":\"https://example.com/a\","
            + "\"title\":\"With description\",\"author\":null,\"pubDate\":1798106400,\"body\":\"Hello\","
            + "\"feedId\":1,\"unread\":true,\"starred\":false,\"lastModified\":1798123316},"
            + "{\"id\":2,\"guid\":\"b\",\"guidHash\":\"92eb\",\"url\":\"https://example.com/b\","
            + "\"title\":\"Without description\",\"author\":null,\"pubDate\":1798110000,\"body\":null,"
            + "\"feedId\":1,\"unread\":false,\"starred\":true,\"lastModified\":1798123316}"
            + "]}";

    @Test
    public void initialSyncKeepsItemsWithNullBody() {
        List<RssItem> items = GsonConfig.GetGson()
                .fromJson(ITEMS_WITH_NULL_BODY, new TypeToken<List<RssItem>>() {}.getType());

        assertItems(items);
    }

    @Test
    public void incrementalSyncKeepsItemsWithNullBody() {
        List<RssItem> items = RssItemObservable
                .events(new Buffer().writeUtf8(ITEMS_WITH_NULL_BODY))
                .toList()
                .blockingGet();

        assertItems(items);
    }

    private static void assertItems(List<RssItem> items) {
        assertEquals(2, items.size());
        assertEquals("Hello", items.get(0).getBody());
        assertEquals("", items.get(1).getBody());
    }
}
