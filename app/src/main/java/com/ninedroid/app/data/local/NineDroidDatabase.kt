package com.ninedroid.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.ninedroid.app.data.local.dao.AgentProfileDao
import com.ninedroid.app.data.local.dao.ApiKeyDao
import com.ninedroid.app.data.local.dao.ChatDao
import com.ninedroid.app.data.local.dao.NoteDao
import com.ninedroid.app.data.local.dao.ProviderDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.dao.RoutingLogDao
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.local.entity.NoteEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.local.entity.RoutingLogEntity

@Database(
    entities = [
        ProviderEntity::class,
        ApiKeyEntity::class,
        RouterGroupEntity::class,
        RouterGroupMemberEntity::class,
        AgentProfileEntity::class,
        ChatSessionEntity::class,
        MessageEntity::class,
        RoutingLogEntity::class,
        NoteEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class NineDroidDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun apiKeyDao(): ApiKeyDao
    abstract fun routerGroupDao(): RouterGroupDao
    abstract fun agentProfileDao(): AgentProfileDao
    abstract fun chatDao(): ChatDao
    abstract fun routingLogDao(): RoutingLogDao
    abstract fun noteDao(): NoteDao

    companion object {
        fun build(context: Context): NineDroidDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NineDroidDatabase::class.java,
                "ninedroid.db"
            )
                .fallbackToDestructiveMigration()
                .build()
    }
}
