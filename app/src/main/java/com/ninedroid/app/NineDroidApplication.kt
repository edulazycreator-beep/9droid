package com.ninedroid.app

import android.app.Application
import com.ninedroid.app.di.AppContainer

class NineDroidApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        com.ninedroid.app.system.CrashLog.install(this, BuildConfig.VERSION_NAME)
        com.ninedroid.app.system.ActivityLog.init(filesDir)
        com.ninedroid.app.data.repository.UsageStats.init(this)
        com.ninedroid.app.domain.pricing.PricingCatalog.init(this)
        com.ninedroid.app.domain.runner.Workspaces.init(
            this,
            folderOf = { sid -> container.folderStore.folderOf(sid)?.let { it.id to it.name } },
            repoOf = { sid -> container.projectsRepository.all().firstOrNull { it.sessionId == sid }?.repo }
        )
        container = AppContainer(this)
        container.start()
    }
}
