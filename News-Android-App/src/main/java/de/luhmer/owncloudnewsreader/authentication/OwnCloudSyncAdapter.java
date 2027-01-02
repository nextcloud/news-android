package de.luhmer.owncloudnewsreader.authentication;

import android.accounts.Account;
import android.content.AbstractThreadedSyncAdapter;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.SyncResult;
import android.os.Bundle;
import android.util.Log;

import de.luhmer.owncloudnewsreader.services.SyncWorker;

/**
 * Lets Android decide when to sync, but leaves the actual work to {@link SyncWorker}.
 * <p>
 * Android cancels a sync adapter whose app has not used the network for 60 seconds. With Single
 * Sign-On the Nextcloud Files app sends our requests, so every longer sync looks stalled.
 */
public class OwnCloudSyncAdapter extends AbstractThreadedSyncAdapter {

    private static final String TAG = OwnCloudSyncAdapter.class.getCanonicalName();

    public OwnCloudSyncAdapter(Context context, boolean autoInitialize) {
        super(context, autoInitialize);
    }

    @Override
    public void onPerformSync(Account account, Bundle extras, String authority, ContentProviderClient provider, SyncResult syncResult) {
        Log.d(TAG, "onPerformSync for account[" + account.name + "]");
        SyncWorker.enqueue(getContext());
    }
}
