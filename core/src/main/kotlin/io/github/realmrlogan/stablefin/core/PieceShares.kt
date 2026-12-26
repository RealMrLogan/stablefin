package io.github.realmrlogan.stablefin.core



/** Splits the missing pieces of a video between workers, in runs that follow each other. */
internal class PieceShares(missing: List<Int>) {
    private val runs = mutableListOf(ArrayDeque(missing))
    private val retired = mutableSetOf<Int>()

    val isDone: Boolean @Synchronized get() = runs.all { it.isEmpty() }

    /** Gives a new worker its run, or returns null if there is too little left to share. */
    @Synchronized
    fun add(): Int? {
        runs += takeOver() ?: return null
        return runs.lastIndex
    }

    /** The worker stops after its current piece, and the others finish its run. */
    @Synchronized
    fun retire(worker: Int) {
        retired += worker
    }

    @Synchronized
    fun next(worker: Int): Int? {
        if (worker in retired) return null
        if (runs[worker].isEmpty()) runs[worker] = takeOver() ?: return null
        return runs[worker].removeFirst()
    }

    @Synchronized
    fun giveBack(worker: Int, index: Int) {
        runs[worker].addFirst(index)
        retired += worker
    }

    private fun takeOver(): ArrayDeque<Int>? {
        retired.firstOrNull { runs[it].isNotEmpty() }?.let { left -> return runs[left].also { runs[left] = ArrayDeque() } }
        val longest = runs.maxBy { it.size }
        if (longest.size < 2 * SHORTEST_RUN) return null
        return ArrayDeque(List(longest.size / 2) { longest.removeLast() }.asReversed())
    }

    private companion object {
        /** In pieces. Starting a conversion takes a few seconds, so shorter runs are not worth one. */
        const val SHORTEST_RUN = 6
    }
}
