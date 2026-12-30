package io.github.realmrlogan.stablefin

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.realmrlogan.stablefin.core.Session
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.ui.LibraryModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class LibraryModelTest {
    @Test
    fun `selected movies are queued while the server is away`() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val graph = Graph(app)
        graph.settings.signIn(Session("http://127.0.0.1:1", "user", "token"))
        graph.library.keep(listOf("a", "b", "c").map { ItemEntity(it, ItemType.Movie, it, it, runtimeTicks = 36_000_000_000) })

        val model = with(graph) { LibraryModel(library, downloads, connection, settings, decoders, scope, refresh = {}) }
        model.change { it.copy(selected = setOf("a", "c")) }
        model.downloadSelected()

        val queue = withTimeout(10_000) { graph.downloads.queue().first { it.isNotEmpty() } }
        assertEquals(setOf("a", "c"), queue.map { it.item.id }.toSet())
        assertEquals(setOf(DownloadState.Queued), queue.map { it.download.state }.toSet())
    }
}
