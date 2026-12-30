package io.github.realmrlogan.stablefin

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader

open class StablefinApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        startGraph()
    }

    protected open fun startGraph() {
        graph.crashes.watch()
        graph.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = graph.imageLoader()
}
