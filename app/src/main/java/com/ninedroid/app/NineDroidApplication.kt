package com.ninedroid.app

import android.app.Application
import com.ninedroid.app.di.AppContainer

class NineDroidApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
    }
}
