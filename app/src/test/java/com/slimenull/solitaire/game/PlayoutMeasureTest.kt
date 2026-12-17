package com.slimenull.solitaire.game

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Measurement only (-PgenDeals=measure): how forgiving are random deals and the current verified lists? */
class PlayoutMeasureTest {
    @Test
    fun measure() {
        assumeTrue(System.getProperty("genDeals") == "measure")
        val dir = File(System.getProperty("dealsDir"))
        val only = System.getProperty("measureModes").orEmpty()
        val modes = listOf(GameType.SPIDER to 1, GameType.SPIDER to 2, GameType.SPIDER to 4, GameType.KLONDIKE to 1,
            GameType.KLONDIKE to 3, GameType.FREECELL to 0, GameType.PYRAMID to 0, GameType.TRIPEAKS to 0)
            .filter { only.isEmpty() || only.split(',').contains(it.first.statsKey(it.second)) }
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
        for ((type, variant) in modes) {
            val key = type.statsKey(variant)
            val listed = File(dir, "$key.txt").takeIf { it.exists() }?.readLines()?.mapNotNull { it.toLongOrNull() }?.take(30) ?: emptyList()
            val random = (1L..30L).map { it * 7919 + 13 }
            for ((label, seeds) in listOf("random" to random, "listed" to listed)) {
                if (seeds.isEmpty()) continue
                val t = System.currentTimeMillis()
                val rates = seeds.map { s -> pool.submit<Double> { Playout.winRate(type, variant, s, 10, Random(s)) } }.map { it.get() }
                val anyWin = rates.count { it > 0 }
                val avg = rates.average()
                val ge30 = rates.count { it >= 0.3 }
                println("$key $label: deals=${seeds.size} anyWin=$anyWin avgRate=${"%.2f".format(avg)} rate>=30%=$ge30 (${System.currentTimeMillis() - t}ms)")
            }
        }
        pool.shutdown(); pool.awaitTermination(1, TimeUnit.MINUTES)
    }
}
