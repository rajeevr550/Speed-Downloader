package com.example

import android.app.Application
import com.example.data.db.BoltDatabase
import com.example.data.prefs.AppPreferences
import com.example.data.repository.DownloadRepository
import com.example.engine.DownloadCoordinator

class BoltDmApp : Application() {
    lateinit var database: BoltDatabase
        private set
    lateinit var preferences: AppPreferences
        private set
    lateinit var repository: DownloadRepository
        private set
    lateinit var coordinator: DownloadCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        database = BoltDatabase.getInstance(this)
        preferences = AppPreferences(this)
        repository = DownloadRepository(database.downloadDao())
        coordinator = DownloadCoordinator(
            context = this,
            repository = repository,
            preferences = preferences
        )
    }

    override fun onTerminate() {
        coordinator.shutdown()
        super.onTerminate()
    }
}
