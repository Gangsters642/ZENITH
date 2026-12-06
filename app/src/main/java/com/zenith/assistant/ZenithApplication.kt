package com.zenith.assistant

import android.app.Application
import com.zenith.assistant.di.ZenithContainer

class ZenithApplication : Application() {
    lateinit var container: ZenithContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = ZenithContainer(applicationContext)
    }

    override fun onTerminate() {
        super.onTerminate()
        container.release()
    }
}
