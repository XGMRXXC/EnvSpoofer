package com.envspoofer.app

import android.app.Application
import com.envspoofer.app.data.ConfigRepository
import com.envspoofer.app.root.MockLocationController
import com.envspoofer.app.root.RootSensorController

class EnvSpooferApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ConfigRepository.init(this)
        MockLocationController.init(this)
        RootSensorController.init(this)
    }
}
