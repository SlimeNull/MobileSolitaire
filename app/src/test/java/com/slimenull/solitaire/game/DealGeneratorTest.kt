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
    private class Job(val key: String, val type: GameType, val variant: Int, val target: Int, val nodeLimit: Int, val minutes: Long)

    private val jobs = listOf(
        Job("spider1", GameType.SPIDER, 1, 500, 60_000, 4),
        Job("spider2", GameType.SPIDER, 2, 400, 150_000, 6),
        Job("spider4", GameType.SPIDER, 4, 400, 300, 6), // beam width, see SpiderBeamSolver
        Job("klondike1", GameType.KLONDIKE, 1, 500, 100_000, 4),
        Job("klondike3", GameType.KLONDIKE, 3, 500, 100_000, 4),
        Job("pyramid0", GameType.PYRAMID, 0, 500, 200_000, 4),
        Job("tripeaks0", GameType.TRIPEAKS, 0, 500, 200_000, 4),
    )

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
                        val seed = 1 + (rnd.nextLong() ushr 1) % 999_999_999L
                        synchronized(this) { tried++ }
                        val r = Solvers.solve(CardGame.create(job.type, job.variant, seed), job.nodeLimit) ?: continue
                        if (!Solvers.replay(CardGame.create(job.type, job.variant, seed), r.actions)) continue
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
