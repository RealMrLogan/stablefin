package io.github.realmrlogan.stablefin

/** Skips the background start-up work. */
class TestApp : StablefinApp() {
    override fun startGraph() = Unit
}
