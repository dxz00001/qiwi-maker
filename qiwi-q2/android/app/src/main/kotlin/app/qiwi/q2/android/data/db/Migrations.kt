package app.qiwi.q2.android.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** SQL puro das migrações (testado na JVM). */
object MigrationSql {
    const val PRINTERS_TABLE = "printers"

    /**
     * v1 → v2: adiciona `useTls`. Há instalações v1 que já têm a coluna (build de teste) e outras
     * sem ela, então só cria quando falta.
     */
    fun v1ToV2(existingPrinterColumns: Set<String>): List<String> =
        if (existingPrinterColumns.any { it.equals("useTls", ignoreCase = true) }) emptyList()
        else listOf("ALTER TABLE `$PRINTERS_TABLE` ADD COLUMN `useTls` INTEGER NOT NULL DEFAULT 0")

    /** v2 → v3: inventário de filamentos. Igual ao que o Room gera para [SpoolEntity]. */
    const val CREATE_SPOOLS =
        "CREATE TABLE IF NOT EXISTS `spools` (`id` TEXT NOT NULL, `material` TEXT NOT NULL, `brand` TEXT NOT NULL, " +
            "`colorHex` TEXT NOT NULL, `initialGrams` REAL NOT NULL, `remainingGrams` REAL NOT NULL, `pricePerKg` REAL, " +
            "`filamentPreset` TEXT, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"

    fun v2ToV3(): List<String> = listOf(CREATE_SPOOLS)
}

private fun SupportSQLiteDatabase.columnsOf(table: String): Set<String> {
    val out = mutableSetOf<String>()
    query("PRAGMA table_info(`$table`)").use { c ->
        val idx = c.getColumnIndex("name")
        while (c.moveToNext()) if (idx >= 0) out += c.getString(idx)
    }
    return out
}

val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MigrationSql.v1ToV2(db.columnsOf(MigrationSql.PRINTERS_TABLE)).forEach { db.execSQL(it) }
    }
}

val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MigrationSql.v2ToV3().forEach { db.execSQL(it) }
    }
}

val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
