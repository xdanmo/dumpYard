package io.github.xdanmo.dumpyard.data

import androidx.room.RoomDatabase
import androidx.room.withTransaction

/** Runs multi-step Room reads and writes inside one atomic SQLite transaction. */
open class TxRunner(private val db: RoomDatabase) {
    open suspend fun <T> run(block: suspend () -> T): T = db.withTransaction(block)
}
