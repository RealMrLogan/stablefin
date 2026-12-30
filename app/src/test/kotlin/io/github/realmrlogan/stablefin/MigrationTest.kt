package io.github.realmrlogan.stablefin

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.StablefinDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app updates itself, so a database from any earlier version has to open with everything still in it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class MigrationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val schemas = File("schemas/${StablefinDatabase::class.java.name}").listFiles().orEmpty().sortedBy { it.nameWithoutExtension.toInt() }

    @Test
    fun `downloads survive an update from every earlier version`() = runBlocking {
        assertTrue("Schemas are read from ${File("schemas").absolutePath}", schemas.size >= 5)
        for (schema in schemas) {
            val name = "from-${schema.nameWithoutExtension}.db"
            create(name, Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database").jsonObject)
            val db = Room.databaseBuilder(app, StablefinDatabase::class.java, name).build()
            val download = db.downloads().get("a")!!
            assertEquals(name, DownloadState.Done to "/videos/a", download.state to download.folder)
            assertEquals(name, 500L, db.items().get("a")!!.positionTicks)
            db.close()
        }
    }

    /** Builds the database the way Room did in that version, with one finished download. */
    private fun create(name: String, schema: JsonObject) {
        val db = SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(name).apply { parentFile!!.mkdirs() }, null)
        for (table in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
            val tableName = table.text("tableName")
            fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", tableName))
            run(table.text("createSql"))
            table["indices"]?.jsonArray?.forEach { run(it.jsonObject.text("createSql")) }
            // Room leaves notNull out of a schema when it is false.
            val required = table.getValue("fields").jsonArray.map { it.jsonObject }.filter { it["notNull"]?.jsonPrimitive?.boolean == true }
            val columns = required.map { it.text("columnName") }
            val values = required.map { VALUES[it.text("columnName")] ?: if (it.text("affinity") == "TEXT") "''" else "0" }
            run("INSERT INTO `$tableName` (${columns.joinToString { "`$it`" }}) VALUES (${values.joinToString()})")
        }
        schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
        db.version = schema.text("version").toInt()
        db.close()
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private companion object {
        val VALUES = mapOf(
            "id" to "'a'", "itemId" to "'a'", "type" to "'Movie'", "state" to "'Done'", "kind" to "'Converted'",
            "folder" to "'/videos/a'", "positionTicks" to "500",
        )
    }
}
