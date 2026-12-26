package de.luhmer.owncloudnewsreader.services;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.greenrobot.eventbus.EventBus;
import org.reactivestreams.Publisher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import javax.inject.Inject;

import de.luhmer.owncloudnewsreader.Constants;
import de.luhmer.owncloudnewsreader.NewsReaderApplication;
import de.luhmer.owncloudnewsreader.R;
import de.luhmer.owncloudnewsreader.database.DatabaseConnectionOrm;
import de.luhmer.owncloudnewsreader.database.model.Feed;
import de.luhmer.owncloudnewsreader.database.model.Folder;
import de.luhmer.owncloudnewsreader.di.ApiProvider;
import de.luhmer.owncloudnewsreader.helper.ForegroundListener;
import de.luhmer.owncloudnewsreader.helper.StopWatch;
import de.luhmer.owncloudnewsreader.notification.NextcloudNotificationManager;
import de.luhmer.owncloudnewsreader.reader.InsertIntoDatabase;
import de.luhmer.owncloudnewsreader.reader.nextcloud.ItemStateSync;
import de.luhmer.owncloudnewsreader.reader.nextcloud.RssItemObservable;
import de.luhmer.owncloudnewsreader.services.events.SyncFailedEvent;
import de.luhmer.owncloudnewsreader.services.events.SyncFinishedEvent;
import de.luhmer.owncloudnewsreader.services.events.SyncStartedEvent;
import de.luhmer.owncloudnewsreader.ssl.OkHttpSSLClient;
import de.luhmer.owncloudnewsreader.widget.WidgetProvider;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Synchronizes folders, feeds and articles with the server.
 * <p>
 * Android may stop this worker at any time (e.g. when the network is lost or after a few minutes in
 * the background) and starts it again later. {@link RssItemObservable} then resumes the initial
 * download where it stopped.
 */
public class SyncWorker extends Worker {

    private static final String TAG = SyncWorker.class.getCanonicalName();
    private static final String UNIQUE_WORK_NAME = "sync";

    // A stopped worker may still wait for its last request when the next one starts
    private static final ReentrantLock SYNC_LOCK = new ReentrantLock();
    private static volatile boolean syncRunning = false;

    protected @Inject SharedPreferences mPrefs;
    protected @Inject ApiProvider mApi;

    public SyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);

        ((NewsReaderApplication) context.getApplicationContext()).getAppComponent().injectWorker(this);
    }

    /**
     * Starts a sync, unless one is already running or waiting to run.
     */
    public static void enqueue(Context context) {
        enqueue(context, ExistingWorkPolicy.KEEP);
    }

    /**
     * Starts a sync that was requested by the user. After Android has stopped a sync, WorkManager
     * may wait for up to 5 hours before it runs again. The new request replaces the waiting one, so
     * it starts right away.
     */
    public static void enqueueManualSync(Context context) {
        enqueue(context, isSyncRunning() ? ExistingWorkPolicy.KEEP : ExistingWorkPolicy.REPLACE);
    }

    private static void enqueue(Context context, ExistingWorkPolicy policy) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SyncWorker.class)
                .setConstraints(new Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build())
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request);
    }

    public static boolean isSyncRunning() {
        return syncRunning;
    }

    /**
     * Runs an action that must not overlap with a sync, e.g. because it replaces the database. A
     * sync that is started in the meantime waits until the action is finished.
     *
     * @return false if a sync is running. The action isn't executed then.
     */
    public static boolean runWithoutSync(Runnable action) {
        if (!SYNC_LOCK.tryLock()) {
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            SYNC_LOCK.unlock();
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        SYNC_LOCK.lock();
        try {
            return performSync();
        } finally {
            syncRunning = false;
            SYNC_LOCK.unlock();
        }
    }

    private Result performSync() {
        StopWatch syncStopWatch = new StopWatch();
        syncStopWatch.start();

        // Send sync started event
        syncRunning = true;
        EventBus.getDefault().post(new SyncStartedEvent());

        // run actual sync
        Result result = Result.success();
        try {
            sync();
        } catch (Exception ex) {
            Log.e(TAG, "Sync failed", ex);
            result = Result.failure();
            if (!isStopped()) { // otherwise Android starts this worker again
                EventBus.getDefault().post(new SyncFailedEvent(OkHttpSSLClient.HandleExceptions(ex)));
            }
        }

        // Update Widget / Notification
        WidgetProvider.UpdateWidget(getApplicationContext());
        updateNotification();

        // Download Favicons for feeds
        startFaviconDownload();

        // Send sync finished event
        syncRunning = false;
        EventBus.getDefault().post(new SyncFinishedEvent());

        syncStopWatch.stop();
        Log.v(TAG, "Finished sync - time needed (synchronization): " + syncStopWatch + ", stopped: " + isStopped());

        return result;
    }

    private static class NextcloudSyncResult {
        private final List<Folder> folders;
        private final List<Feed>   feeds;
        private final boolean      stateSyncSuccessful;

        NextcloudSyncResult(List<Folder> folders, List<Feed> feeds, Boolean stateSyncSuccessful) {
            this.folders = folders;
            this.feeds = feeds;
            this.stateSyncSuccessful = stateSyncSuccessful;
        }
    }

    // Start sync
    private void sync() {
        if(mApi.getNewsAPI() == null) {
            throw new IllegalStateException("API is NOT initialized");
        }
        Log.v(TAG, "API is initialized..");

        final DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(getApplicationContext());

        Observable<Boolean> rssStateSync = Observable.fromPublisher(
                (Publisher<Boolean>) s -> {
                    Log.v(TAG, "(rssStateSync) subscribe() called with: s = [" + s + "] [" + Thread.currentThread().getName() + "]");
                    try {
                        ItemStateSync.PerformItemStateSync(mApi.getNewsAPI(), dbConn);
                        s.onNext(true);
                        s.onComplete();
                    } catch(Exception ex) {
                        s.onError(ex);
                    }
                }).subscribeOn(Schedulers.newThread());

        // First sync Feeds and Folders and rss item states (in parallel)
        Observable<ArrayList<Folder>> folderObservable = mApi
                .getNewsAPI()
                .folders()
                .map(folders -> {
                    // If the folders is more than one, returns the most new.
                    HashMap<String, Folder> uniqueLabelFolders = new HashMap<>();
                    for (Folder folder : folders) {
                        String label = folder.getLabel();
                        Folder uniqueFolder = uniqueLabelFolders.get(label);
                        if (uniqueFolder == null || uniqueFolder.getId() < folder.getId()) {
                            uniqueLabelFolders.put(label, folder);
                        }
                    }
                    return new ArrayList<>(uniqueLabelFolders.values());
                })
                .subscribeOn(Schedulers.newThread());

        Observable<List<Feed>> feedsObservable = mApi
                .getNewsAPI()
                .feeds()
                .subscribeOn(Schedulers.newThread());

        // Wait for results
        Observable<NextcloudSyncResult> combined = Observable.zip(folderObservable, feedsObservable, rssStateSync, (folders, feeds, mRes) -> {
            Log.v(TAG, "apply() called with: folders = [" + folders + "], feeds = [" + feeds + "], mRes = [" + mRes + "] [" + Thread.currentThread().getName() + "]");
            return new NextcloudSyncResult(folders, feeds, mRes);
        });

        Log.v(TAG, "subscribing now.. [" + Thread.currentThread().getName() + "]");

        NextcloudSyncResult syncResult = combined.blockingFirst();

        // Delete cached entities to keep entity relationships up to date for observers and readers,
        // for example, relationship of RSS items with feeds that have changed (name changed, etc).
        // The presence of old data in the cache can affect the obtaining of up-to-date information.
        dbConn.clearSessionCache();

        InsertIntoDatabase.InsertFoldersIntoDatabase(syncResult.folders, dbConn);
        InsertIntoDatabase.InsertFeedsIntoDatabase(syncResult.feeds, dbConn);
        Log.v(TAG, "State sync successful: " + syncResult.stateSyncSuccessful);

        // Start the sync (Rss Items)
        syncRssItems(dbConn);
    }

    private void syncRssItems(final DatabaseConnectionOrm dbConn) {
        Log.v(TAG, "syncRssItems() called with: dbConn = [" + dbConn + "] [" + Thread.currentThread().getName() + "]");

        Observable.fromPublisher(new RssItemObservable(dbConn, mApi.getNewsAPI(), mPrefs, this::isStopped))
                .doOnNext(this::showProgress)
                .ignoreElements()
                .blockingAwait();
    }

    private void showProgress(int totalCount) {
        Log.v(TAG, "[syncRssItems] - totalCount = [" + totalCount + "]");

        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(() -> Toast.makeText(
                getApplicationContext(),
                getApplicationContext().getResources().getQuantityString(R.plurals.fetched_items_so_far, totalCount, totalCount),
                Toast.LENGTH_SHORT).show());
    }

    private void updateNotification() {
        // DatabaseConnectionOrm dbConn = new DatabaseConnectionOrm(getApplicationContext());
        int newItemsCountLastSync = mPrefs.getInt(Constants.LAST_UPDATE_NEW_ITEMS_COUNT_STRING, 0);

        if (newItemsCountLastSync > 0) {
            // int newItemsCount = Integer.parseInt(dbConn.getUnreadItemsCountForSpecificFolder(SubscriptionExpandableListAdapter.SPECIAL_FOLDERS.ALL_UNREAD_ITEMS));

            // If another app is not in foreground
            if (!ForegroundListener.Companion.isInForeground()) {
                NextcloudNotificationManager.showUnreadRssItemsNotification(getApplicationContext(), mPrefs, false);
            }
        }
    }

    private void startFaviconDownload() {
        Intent data = new Intent();
        data.putExtra(DownloadImagesService.DOWNLOAD_MODE_STRING, DownloadImagesService.DownloadMode.FAVICONS_ONLY);
        DownloadImagesService.enqueueWork(getApplicationContext(), data);
    }
}