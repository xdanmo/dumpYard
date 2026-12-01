package com.example.dumpyard.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ClipEntity::class], version = 1, exportSchema = false)
abstract class DumpYardDatabase : RoomDatabase() {
    abstract fun clipDao(): ClipDao

    companion object {
        const val DB_NAME = "dumpyard.db"

        fun create(context: Context): DumpYardDatabase =
            Room.databaseBuilder(context.applicationContext, DumpYardDatabase::class.java, DB_NAME)
                .build()
    }
}
