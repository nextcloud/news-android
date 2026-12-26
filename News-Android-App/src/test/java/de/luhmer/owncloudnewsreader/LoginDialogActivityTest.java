package de.luhmer.owncloudnewsreader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.database.model.Folder;
import de.luhmer.owncloudnewsreader.services.SyncWorker;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * Verifies that a login is only stored once the News app on the server has been reached, see
 * <a href="https://github.com/nextcloud/news-android/issues/1735">#1735</a>.
 */
@RunWith(RobolectricTestRunner.class)
public class LoginDialogActivityTest {

    private final MockWebServer server = new MockWebServer();
    private LoginDialogActivity activity;

    @Before
    public void setUp() throws Exception {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        server.start();
        activity = Robolectric.buildActivity(LoginDialogActivity.class).setup().get();
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    public void missingNewsAppIsExplainedAndLoginIsNotSaved() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("<!DOCTYPE html><html></html>"));

        login();
        waitUntil(() -> latestDialogText().contains("News app is not installed"));

        assertNull(savedRootPath());
        assertFalse(activity.isFinishing());
    }

    @Test
    public void failedLoginKeepsThePreviousAccountAndItsData() {
        activity.mPrefs.edit()
                .putString(SettingsActivity.EDT_OWNCLOUDROOTPATH_STRING, "https://old.example.com")
                .putString(SettingsActivity.EDT_USERNAME_STRING, "old")
                .putBoolean(SettingsActivity.SW_USE_SINGLE_SIGN_ON, true)
                .commit();
        addFolder();
        server.enqueue(new MockResponse().setResponseCode(401));

        login();
        waitUntil(() -> latestDialogText().contains("401"));

        assertEquals("https://old.example.com", savedRootPath());
        assertEquals("old", activity.mPrefs.getString(SettingsActivity.EDT_USERNAME_STRING, null));
        assertTrue(activity.mPrefs.getBoolean(SettingsActivity.SW_USE_SINGLE_SIGN_ON, false));
        assertEquals(1, folderCount());
    }

    @Test
    public void successfulLoginIsSavedAndReplacesTheOldData() {
        addFolder();
        server.enqueue(new MockResponse().setBody("{\"version\":\"28.0.0\"}"));

        login();
        waitUntil(() -> activity.isFinishing());

        assertEquals(rootPath(), savedRootPath());
        assertEquals("user", activity.mPrefs.getString(SettingsActivity.EDT_USERNAME_STRING, null));
        assertEquals("password", activity.mPrefs.getString(SettingsActivity.EDT_PASSWORD_STRING, null));
        assertFalse(activity.mPrefs.getBoolean(SettingsActivity.SW_USE_SINGLE_SIGN_ON, true));
        assertEquals("28.0.0", activity.mPrefs.getString(Constants.NEWS_WEB_VERSION_NUMBER_STRING, null));
        assertEquals(0, folderCount());
    }

    @Test
    public void loginHasToWaitForARunningSync() {
        ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", true);
        try {
            login();

            assertEquals(activity.getString(R.string.sync_running_please_wait), latestDialogText());
            assertEquals(0, server.getRequestCount());
        } finally {
            ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", false);
        }
    }

    @Test
    public void syncThatStartsDuringTheLoginKeepsThePreviousAccount() throws Exception {
        addFolder();
        server.enqueue(new MockResponse().setBody("{\"version\":\"28.0.0\"}"));
        CountDownLatch syncStarted = new CountDownLatch(1);
        CountDownLatch finishSync = new CountDownLatch(1);
        Thread sync = new Thread(() -> SyncWorker.runWithoutSync(() -> { // holds the same lock as a sync
            syncStarted.countDown();
            try {
                finishSync.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }));

        login();
        sync.start();
        assertTrue(syncStarted.await(10, TimeUnit.SECONDS));
        try {
            waitUntil(() -> latestDialogText().equals(activity.getString(R.string.sync_running_please_wait)));
        } finally {
            finishSync.countDown();
            sync.join();
        }

        assertNull(savedRootPath());
        assertEquals(1, folderCount());
        assertFalse(activity.isFinishing());
    }

    private void login() {
        activity.binding.edtOwncloudRootPath.setText(rootPath());
        activity.binding.username.setText("user");
        activity.binding.password.setText("password");
        activity.startManualLogin();
    }

    private String rootPath() {
        return "http://127.0.0.1:" + server.getPort();
    }

    private String savedRootPath() {
        return activity.mPrefs.getString(SettingsActivity.EDT_OWNCLOUDROOTPATH_STRING, null);
    }

    private void addFolder() {
        new DatabaseConnectionOrm(activity).insertNewFolders(java.util.List.of(new Folder(1L, "Comic")));
        assertEquals(1, folderCount());
    }

    private int folderCount() {
        return new DatabaseConnectionOrm(activity).getListOfFolders().size();
    }

    private static String latestDialogText() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        TextView message = dialog == null ? null : dialog.findViewById(android.R.id.message);
        return message == null ? "" : message.getText().toString();
    }

    /** The request runs on a background thread, so keep the main thread going until it is done. */
    private static void waitUntil(BooleanSupplier condition) {
        long end = System.currentTimeMillis() + 10_000;
        while (!condition.getAsBoolean()) {
            assertTrue("Timeout - last dialog: " + latestDialogText(), System.currentTimeMillis() < end);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }
}
