package de.luhmer.owncloudnewsreader.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.accounts.Account;
import android.content.Context;
import android.content.SyncResult;
import android.os.Bundle;

import androidx.work.Configuration;
import androidx.work.ListenableWorker.Result;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import androidx.work.testing.TestWorkerBuilder;
import androidx.work.testing.WorkManagerTestInitHelper;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import de.luhmer.owncloudnewsreader.FakeNewsServer;
import de.luhmer.owncloudnewsreader.authentication.OwnCloudSyncAdapter;
import de.luhmer.owncloudnewsreader.database.DatabaseHelperOrm;
import de.luhmer.owncloudnewsreader.services.events.SyncFailedEvent;
import de.luhmer.owncloudnewsreader.services.events.SyncFinishedEvent;
import de.luhmer.owncloudnewsreader.services.events.SyncStartedEvent;

@RunWith(RobolectricTestRunner.class)
public class SyncWorkerTest {

    private final List<String> events = new ArrayList<>();
    private Context context;
    private FakeNewsServer server;

    @Before
    public void setUp() throws Exception {
        // Robolectric closes the database after each test, so drop the cached session
        ReflectionHelpers.setStaticField(DatabaseHelperOrm.class, "daoSession", null);
        context = RuntimeEnvironment.getApplication();
        WorkManagerTestInitHelper.initializeTestWorkManager(context, new Configuration.Builder().build());
        server = new FakeNewsServer();
        EventBus.getDefault().register(this);
    }

    @After
    public void tearDown() throws Exception {
        EventBus.getDefault().unregister(this);
        server.close();
    }

    @Test
    public void syncAdapterOnlyQueuesTheWorkOnce() throws Exception {
        OwnCloudSyncAdapter adapter = new OwnCloudSyncAdapter(context, true);

        // the test WorkManager doesn't run the work, as its network constraint isn't met
        adapter.onPerformSync(new Account("a", "b"), new Bundle(), "", null, new SyncResult());
        adapter.onPerformSync(new Account("a", "b"), new Bundle(), "", null, new SyncResult());

        List<WorkInfo> work = WorkManager.getInstance(context).getWorkInfosForUniqueWork("sync").get();
        assertEquals(1, work.size());
        assertEquals(WorkInfo.State.ENQUEUED, work.get(0).getState());
        assertTrue(events.isEmpty());
    }

    @Test
    public void manualSyncReplacesWaitingWork() throws Exception {
        SyncWorker.enqueue(context);
        UUID waiting = queuedWork().getId();

        SyncWorker.enqueue(context);
        assertEquals(waiting, queuedWork().getId());

        // the waiting work may be delayed for hours if Android stopped it several times
        SyncWorker.enqueueManualSync(context);
        assertNotEquals(waiting, queuedWork().getId());
        assertEquals(WorkInfo.State.ENQUEUED, queuedWork().getState());
    }

    @Test
    public void manualSyncKeepsARunningSync() throws Exception {
        SyncWorker.enqueue(context);
        UUID running = queuedWork().getId();

        ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", true);
        try {
            SyncWorker.enqueueManualSync(context);
        } finally {
            ReflectionHelpers.setStaticField(SyncWorker.class, "syncRunning", false);
        }

        assertEquals(running, queuedWork().getId());
    }

    @Test
    public void successfulSync() {
        assertEquals(Result.success(), worker().doWork());

        assertEquals(List.of("started", "finished"), events);
        assertFalse(SyncWorker.isSyncRunning());
    }

    @Test
    public void failedSyncReportsTheError() {
        server.failingRequest = "unread 0";

        assertEquals(Result.failure(), worker().doWork());

        assertEquals(List.of("started", "failed", "finished"), events);
        assertFalse(SyncWorker.isSyncRunning());
    }

    @Subscribe
    public void onEvent(SyncStartedEvent event) {
        events.add("started");
    }

    @Subscribe
    public void onEvent(SyncFailedEvent event) {
        events.add("failed");
    }

    @Subscribe
    public void onEvent(SyncFinishedEvent event) {
        events.add("finished");
    }

    private WorkInfo queuedWork() throws Exception {
        List<WorkInfo> work = WorkManager.getInstance(context).getWorkInfosForUniqueWork("sync").get();
        assertEquals(1, work.size());
        return work.get(0);
    }

    private SyncWorker worker() {
        SyncWorker worker = TestWorkerBuilder.from(context, SyncWorker.class, Runnable::run).build();
        worker.mApi.setAPI(server.createApi());
        return worker;
    }
}
