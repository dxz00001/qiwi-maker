package app.qiwi.q2.android.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Banco local do QIWI Maker. Versão 3 (v1→v2: printers.useTls; v2→v3: tabela spools — ver Migrations.kt); o schema é exportado em android/app/schemas pelo KSP.
 * Toda migração futura deve ser explícita (nada de fallbackToDestructiveMigration).
 */
@Database(
    entities = [
        ModelEntity::class,
        CollectionEntity::class,
        CollectionModelCrossRef::class,
        FavoriteEntity::class,
        PrinterEntity::class,
        PrintHistoryEntity::class,
        AuditEventEntity::class,
        SpoolEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class QiwiDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun collectionDao(): CollectionDao
    abstract fun printerDao(): PrinterDao
    abstract fun historyDao(): HistoryDao
    abstract fun auditDao(): AuditDao
    abstract fun spoolDao(): SpoolDao

    companion object {
        const val NAME = "qiwi.db"

        fun build(context: Context): QiwiDatabase =
            Room.databaseBuilder(context.applicationContext, QiwiDatabase::class.java, NAME)
                .addMigrations(*ALL_MIGRATIONS)
                .build()

        fun inMemory(context: Context): QiwiDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, QiwiDatabase::class.java).build()
    }
}
