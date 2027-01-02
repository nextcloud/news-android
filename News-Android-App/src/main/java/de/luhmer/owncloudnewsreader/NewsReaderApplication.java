package de.luhmer.owncloudnewsreader;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.work.Configuration;

import de.luhmer.owncloudnewsreader.di.ApiModule;
import de.luhmer.owncloudnewsreader.di.AppComponent;
import de.luhmer.owncloudnewsreader.di.DaggerAppComponent;
import de.luhmer.owncloudnewsreader.helper.ForegroundListener;

public class NewsReaderApplication extends Application implements Configuration.Provider {

    // Until Android 13, WorkManager shares the job ids with our own jobs (e.g. DownloadImagesService).
    // By default it counts up from 0 and would replace them at some point.
    private static final int MIN_WORK_MANAGER_JOB_ID = 10_000;

    protected AppComponent mAppComponent;

    @Override
    public void onCreate() {
        super.onCreate();

        registerActivityLifecycleCallbacks(new ForegroundListener());

        initDaggerAppComponent();

        // AdBlocker.init(this);
    }

    public void initDaggerAppComponent() {
        // Dagger%COMPONENT_NAME%

        mAppComponent = DaggerAppComponent.builder()
                .apiModule(new ApiModule(this))
                .build();

        // If a Dagger 2 component does not have any constructor arguments for any of its modules,
        // then we can use .create() as a shortcut instead:
        //mAppComponent = DaggerAppComponent.create();
    }

    @NonNull
    @Override
    public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder()
                .setJobSchedulerJobIdRange(MIN_WORK_MANAGER_JOB_ID, Integer.MAX_VALUE)
                .build();
    }

    public AppComponent getAppComponent() {
        return mAppComponent;
    }
}
