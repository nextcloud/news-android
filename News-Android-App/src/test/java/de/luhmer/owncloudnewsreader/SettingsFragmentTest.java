package de.luhmer.owncloudnewsreader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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

    @Test
    public void cacheIsNotClearedIfASyncStartsAfterTheCheck() throws Exception {
        LoginDialogActivity activity = Robolectric.buildActivity(LoginDialogActivity.class).setup().get();
        DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(activity);
        dbConn.insertNewFolders(List.of(new Folder(1L, "Comic")));
        CountDownLatch syncStarted = new CountDownLatch(1);
        CountDownLatch finishSync = new CountDownLatch(1);
        Thread sync = new Thread(() -> SyncWorker.runWithoutSync(() -> { // holds the same lock as a sync
            syncStarted.countDown();
            try {
                finishSync.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }));
        sync.start();
        assertTrue(syncStarted.await(10, TimeUnit.SECONDS));

        try {
            SettingsFragment.ResetDatabaseAsyncTask task = new SettingsFragment.ResetDatabaseAsyncTask(activity, activity.mPrefs);
            task.execute();
            assertFalse(task.get(10, TimeUnit.SECONDS));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        } finally {
            finishSync.countDown();
            sync.join();
        }
        TextView message = ShadowDialog.getLatestDialog().findViewById(android.R.id.message);
        assertEquals(activity.getString(R.string.sync_running_please_wait), message.getText().toString());
        assertEquals(1, dbConn.getListOfFolders().size());
    }

    @Test
    public void cacheIsCleared() throws Exception {
        LoginDialogActivity activity = Robolectric.buildActivity(LoginDialogActivity.class).setup().get();
        DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(activity);
        dbConn.insertNewFolders(List.of(new Folder(1L, "Comic")));

        SettingsFragment.ResetDatabaseAsyncTask task = new SettingsFragment.ResetDatabaseAsyncTask(activity, activity.mPrefs);
        task.execute();
        assertTrue(task.get(10, TimeUnit.SECONDS));
        // Glide throws an exception if one of its caches is cleared on the wrong thread
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(0, dbConn.getListOfFolders().size());
        assertEquals(activity.getString(R.string.cache_is_cleared), ShadowToast.getTextOfLatestToast());
    }
}
