package com.aftereffects.mobilestudio

import android.app.Application

class AEMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: AEMobileApp
            private set
    }
}
