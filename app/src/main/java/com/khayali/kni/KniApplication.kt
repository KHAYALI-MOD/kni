package com.khayali.kni

import android.app.Application
import androidx.room.Room
import com.khayali.kni.db.KniDatabase
import com.khayali.kni.net.DefaultOutboundConnectionManager
import com.khayali.kni.net.HostOverrideEngine
import com.khayali.kni.net.ResolutionPipeline

class KniApplication : Application() {
    val database: KniDatabase by lazy {
        Room.databaseBuilder(applicationContext, KniDatabase::class.java, "kni.db")
            .addMigrations(KniDatabase.MIGRATION_1_2)
            .build()
    }

    val hostOverrideEngine: HostOverrideEngine by lazy {
        HostOverrideEngine(database.hostOverrideDao())
    }

    val resolutionPipeline: ResolutionPipeline by lazy {
        ResolutionPipeline(hostOverrideEngine)
    }

    val outboundConnectionManager: DefaultOutboundConnectionManager by lazy {
        DefaultOutboundConnectionManager(resolutionPipeline)
    }
}
