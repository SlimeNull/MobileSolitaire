package com.slimenull.solitaire.game

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline generator for the winnable-deal lists shipped in assets/deals. Only runs when -PgenDeals is set:
 *   ./gradlew :app:testDebugUnitTest --tests '*DealGenerator*' -PgenDeals=all      (or e.g. -PgenDeals=spider4)
 * A seed is kept only if a solver wins it within the node budget AND the solution replays to a win in the
 * real engine. Smaller budgets bias towards deals that are easier to find a way through.
 */
class DealGeneratorTest {
    /**
     * [playoutThreshold] > 0: keep a seed only if that fraction of [tries] simulated playouts (a player who
     * sees only face-up cards and follows the game's hints/planner) win — deals that forgive ordinary play.
     * Otherwise the full-information solver must win within [nodeLimit] (smaller = clearer winning lines).
     */
    private class Job(val key: String, val type: GameType, val variant: Int, val target: Int, val nodeLimit: Int,
                      val minutes: Long, val playoutThreshold: Double = 0.0, val tries: Int = 10)

    private val jobs = listOf(
        Job("spider1", GameType.SPIDER, 1, 400, 0, 8, playoutThreshold = 0.4),
        Job("spider2", GameType.SPIDER, 2, 400, 30_000, 8),
        Job("spider4", GameType.SPIDER, 4, 300, 150, 10), // beam width, see SpiderBeamSolver
        Job("klondike1", GameType.KLONDIKE, 1, 400, 0, 6, playoutThreshold = 0.4),
        Job("klondike3", GameType.KLONDIKE, 3, 400, 0, 8, playoutThreshold = 0.3),
        Job("freecell0", GameType.FREECELL, 0, 400, 0, 8, playoutThreshold = 0.3),
        Job("pyramid0", GameType.PYRAMID, 0, 400, 0, 4, playoutThreshold = 0.3),
        Job("tripeaks0", GameType.TRIPEAKS, 0, 400, 0, 4, playoutThreshold = 0.3),
    )

    private val freeCellUnsolvable = setOf(11982L, 146692L, 186216L, 455889L, 495505L, 512118L, 517776L, 781948L)

    private fun accept(job: Job, seed: Long): Boolean {
        if (job.playoutThreshold > 0) {
            val need = Math.ceil(job.playoutThreshold * job.tries).toInt()
            val rnd = Random(seed xor 0x5DEECE66DL)
            var wins = 0
            for (i in 0 until job.tries) {
                if (Playout.play(job.type, job.variant, seed, rnd)) wins++
                if (wins >= need) return true
                if (wins + (job.tries - i - 1) < need) return false
            }
            return false
        }
        val r = Solvers.solve(CardGame.create(job.type, job.variant, seed), job.nodeLimit) ?: return false
        return Solvers.replay(CardGame.create(job.type, job.variant, seed), r.actions)
    }

    @Test
    fun generate() {
        val which = System.getProperty("genDeals").orEmpty()
        assumeTrue(which.isNotEmpty())
        val dir = File(System.getProperty("dealsDir")).apply { mkdirs() }
        for (job in jobs) {
            if (which != "all" && !which.split(',').contains(job.key)) continue
            val found = Collections.synchronizedList(ArrayList<Long>())
            val stop = AtomicBoolean(false)
            val threads = Runtime.getRuntime().availableProcessors()
            val pool = Executors.newFixedThreadPool(threads)
            var tried = 0L
            val start = System.currentTimeMillis()
            repeat(threads) { t ->
                pool.execute {
                    val rnd = Random(job.key.hashCode() * 7919L + t)
                    while (!stop.get()) {
                        val seed = if (job.type == GameType.FREECELL) 1 + (rnd.nextLong() ushr 1) % 1_000_000L
                            else 1 + (rnd.nextLong() ushr 1) % 999_999_999L
                        if (job.type == GameType.FREECELL && seed in freeCellUnsolvable) continue
                        synchronized(this) { tried++ }
                        if (!accept(job, seed)) continue
                        found.add(seed)
                        if (found.size >= job.target) stop.set(true)
                    }
                }
            }
            pool.shutdown()
            if (!pool.awaitTermination(job.minutes, TimeUnit.MINUTES)) stop.set(true)
            pool.awaitTermination(2, TimeUnit.MINUTES)
            val seeds = found.toList().distinct().sorted()
            File(dir, "${job.key}.txt").writeText(seeds.joinToString("\n") + "\n")
            println("${job.key}: ${seeds.size} winnable of $tried tried in ${(System.currentTimeMillis() - start) / 1000}s")
        }
    }
}
