package de.luhmer.owncloudnewsreader;

import static org.junit.Assert.assertEquals;

import android.app.Dialog;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.database.model.Folder;
import de.luhmer.owncloudnewsreader.services.SyncWorker;

@RunWith(RobolectricTestRunner.class)
public class SettingsFragmentTest {

    @Before
    public void setUp() {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
    }

    @Test
    public void cacheIsNotClearedDuringASync() {
        LoginDialogActivity activity = Robolectric.buildActivity(LoginDialogActivity.class).setup().get();
        DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(activity);
        dbConn.insertNewFolders(List.of(new Folder(1L, "Comic")));

        ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", true);
        try {
            new SettingsFragment().checkForUnsycedChangesInDatabaseAndResetDatabase(activity);
        } finally {
            ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", false);
        }

        Dialog dialog = ShadowDialog.getLatestDialog();
        assertEquals(activity.getString(R.string.sync_running_please_wait),
                ((TextView) dialog.findViewById(android.R.id.message)).getText().toString());
        assertEquals(1, dbConn.getListOfFolders().size());
    }
}
