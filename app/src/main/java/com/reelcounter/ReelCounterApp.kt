package com.reelcounter

import android.app.Application
import androidx.room.Room
import com.reelcounter.data.UsageDatabase
import com.reelcounter.data.UsageRepository
import com.reelcounter.data.WELL_BEING_MIGRATION
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ReelCounterApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val repository: UsageRepository by lazy {
        UsageRepository(this, Room.databaseBuilder(this, UsageDatabase::class.java, "reelcounter.db")
            .addMigrations(WELL_BEING_MIGRATION).build())
    }
}
