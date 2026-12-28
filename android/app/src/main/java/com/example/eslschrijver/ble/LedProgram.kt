package com.example.eslschrijver.ble

import java.text.Normalizer
import kotlin.math.roundToInt
import kotlin.random.Random

/** Een codeblokje. [amount] is bij Wacht het aantal kwart seconden en bij Herhaal het aantal keer. */
data class LedBlock(val kind: Kind, val color: Int = 1, val amount: Int = 1, val text: String = "") {
    /** Tussen REPEAT en de bijbehorende END staat wat herhaald wordt. */
    enum class Kind { COLOR, OFF, WAIT, REPEAT, END, MORSE }

    companion object {
        /** Kleuren zijn 1 (rood) + 2 (groen) + 4 (blauw), of deze waarde. */
        const val RANDOM = 8
        const val MAX_WAIT = 40
        const val MAX_REPEAT = 50
    }
}

data class LedProgram(
    val name: String = "",
    val blocks: List<LedBlock> = emptyList(),
    /** Blijven herhalen tot Stoppen. */
    val loop: Boolean = true,
    /** Het licht springt van tag naar tag. */
    val walk: Boolean = false,
) {
    /** Een kleur die [quarters] kwart seconden blijft staan. */
    data class Frame(val color: Int, val quarters: Int)

    val isPlayable get() = frames().any { it.color != 0 }

    /** Hoe diep elk blokje binnen Herhaal-blokjes staat. */
    fun depths(): List<Int> {
        var depth = 0
        return blocks.map {
            if (it.kind == LedBlock.Kind.END) depth--
            depth.also { _ -> if (it.kind == LedBlock.Kind.REPEAT) depth++ }
        }
    }

    /** Verwijdert een blokje; bij Herhaal ook het einde, maar niet wat ertussen staat. */
    fun without(index: Int): LedProgram {
        val drop = if (blocks[index].kind == LedBlock.Kind.REPEAT) setOf(index, endOf(index)) else setOf(index)
        return copy(blocks = blocks.filterIndexed { i, _ -> i !in drop })
    }

    /** Rolt herhalingen en morse uit tot een rij kleuren. */
    fun frames(): List<Frame> {
        val out = mutableListOf<Frame>()
        var budget = MAX_STEPS
        fun wait(quarters: Int) {
            if (out.isEmpty()) out += Frame(0, 0)
            out[out.lastIndex] = out.last().let { it.copy(quarters = it.quarters + quarters) }
        }
        fun run(from: Int, to: Int) {
            var i = from
            while (i < to && budget > 0) {
                budget--
                val b = blocks[i]
                when (b.kind) {
                    LedBlock.Kind.COLOR -> out += Frame(b.color, 0)
                    LedBlock.Kind.OFF -> out += Frame(0, 0)
                    LedBlock.Kind.WAIT -> wait(b.amount)
                    LedBlock.Kind.MORSE -> Morse.signals(b.text).forEach { (on, quarters) ->
                        out += Frame(if (on) b.color else 0, quarters)
                        budget--
                    }
                    LedBlock.Kind.REPEAT -> {
                        val end = endOf(i)
                        repeat(b.amount) { if (budget > 0) run(i + 1, end) }
                        i = end
                    }
                    LedBlock.Kind.END -> Unit
                }
                i++
            }
        }
        run(0, blocks.size)
        // Sneller dan een kwart seconde kan de tag niet schakelen.
        return out.map { it.copy(quarters = it.quarters.coerceAtLeast(1)) }
    }

    private fun endOf(repeat: Int): Int {
        var depth = 0
        for (i in repeat until blocks.size) {
            if (blocks[i].kind == LedBlock.Kind.REPEAT) depth++
            if (blocks[i].kind == LedBlock.Kind.END && --depth == 0) return i
        }
        return blocks.size
    }

    companion object {
        private const val MAX_STEPS = 5_000

        /** Elk Herhaal-blokje heeft een einde, en geen einde staat los. */
        fun isValid(blocks: List<LedBlock>): Boolean {
            var depth = 0
            for (b in blocks) {
                if (b.kind == LedBlock.Kind.REPEAT) depth++
                if (b.kind == LedBlock.Kind.END && --depth < 0) return false
            }
            return depth == 0
        }

        /** Maakt blokjes van getikte tijden in milliseconden: aan, uit, aan, enzovoort. */
        fun rhythm(times: List<Long>, color: Int): List<LedBlock> = times.flatMapIndexed { i, ms ->
            val quarters = (ms / 250f).roundToInt().coerceIn(1, LedBlock.MAX_WAIT)
            listOf(
                if (i % 2 == 0) LedBlock(LedBlock.Kind.COLOR, color) else LedBlock(LedBlock.Kind.OFF),
                LedBlock(LedBlock.Kind.WAIT, amount = quarters),
            )
        }
    }
}

/** Zegt welke kleur een tag op een bepaald moment hoort te tonen, zodat alle tags gelijk lopen. */
class LedPlayer(private val program: LedProgram, private val tags: Int) {
    private val frames = program.frames()
    private val starts = frames.runningFold(0L) { at, f -> at + f.quarters * 250L }
    private val total = starts.last()
    private val turns = frames.runningFold(0) { n, f -> if (f.color != 0) n + 1 else n }

    /** Kleur na [ms] milliseconden, of null als het programma klaar is. */
    fun colorAt(ms: Long, tag: Int): Int? {
        if (total == 0L || (!program.loop && ms >= total)) return null
        val cycle = ms / total
        val i = frameAt(ms % total)
        val color = frames[i].color
        if (color == 0) return 0
        if (program.walk && tags > 1 && (cycle * turns.last() + turns[i]) % tags != tag.toLong()) return 0
        return if (color == LedBlock.RANDOM) Random(cycle * 7919 + i).nextInt(1, 8) else color
    }

    /** Moment waarop de kleur van [ms] voorbij is. */
    fun endAt(ms: Long): Long = ms - ms % total + starts[frameAt(ms % total) + 1]

    private fun frameAt(at: Long): Int {
        val found = starts.binarySearch(at)
        return if (found >= 0) found else -found - 2
    }
}

object Morse {
    private val CODES = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.",
        'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.",
        'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-",
        'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
        '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
    )

    /** Aan of uit met de duur in kwart seconden; eindigt met de stilte na een woord. */
    fun signals(text: String): List<Pair<Boolean, Int>> {
        val plain = Normalizer.normalize(text.uppercase(), Normalizer.Form.NFD)
        val out = mutableListOf<Pair<Boolean, Int>>()
        for (word in plain.split(Regex("\\s+"))) {
            val letters = word.mapNotNull { CODES[it] }
            letters.forEachIndexed { n, code ->
                code.forEachIndexed { i, sign ->
                    out += true to if (sign == '-') 3 else 1
                    val last = i == code.lastIndex
                    out += false to if (!last) 1 else if (n < letters.lastIndex) 3 else 7
                }
            }
        }
        return out
    }
}
