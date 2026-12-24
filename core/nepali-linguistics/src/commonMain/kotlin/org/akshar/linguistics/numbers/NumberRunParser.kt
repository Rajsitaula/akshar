/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.akshar.linguistics.numbers

import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_DENOMINATOR
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_FRACTION
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_HALF_PREFIX
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_NEGATIVE
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_ORDINAL
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_PLURAL
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_POINT
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_REPEAT
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_SCALE
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_UNIT

/** What a run of number words turned out to be. */
internal class NumberRun {
    var kind: Int = NONE

    /** The whole number of [CARDINAL] and [ORDINAL], the whole part of [DECIMAL]. */
    var value: Long = 0

    /** The digits after the point of [DECIMAL]; the digits of [SEQUENCE]. */
    var digits: String = ""

    /** [QUARTERS]: the value times four. [FRACTION]: the numerator. */
    var numerator: Long = 0
    var denominator: Long = 1
    var negative: Boolean = false

    /** The value came from साढे, सवा, पौने, डेढ, अढाई or आधा, alone or times a scale word. */
    var viaFraction: Boolean = false

    /** The largest scale word that was the last word of the number (`दुई लाख`), or 0. */
    var lastScale: Long = 0

    /** [NONE] only: the words are two or more numbers side by side (`दुई चार`, `दस बाह्र सय`). */
    var sideBySide: Boolean = false

    /** The decimal value of [CARDINAL], [DECIMAL] and [QUARTERS]; `null` for the other kinds. */
    fun decimal(): NepaliDecimal? = when (kind) {
        CARDINAL -> NepaliDecimal(value, "", negative)
        DECIMAL -> NepaliDecimal(value, digits, negative)
        QUARTERS -> NepaliDecimal.ofQuarters(numerator).copy(negative = negative)
        else -> null
    }

    companion object {
        const val NONE = 0
        const val CARDINAL = 1
        const val DECIMAL = 2

        /** A value in quarters that is not a whole number: `साढे पाँच`, `डेढ`, `आधा`. */
        const val QUARTERS = 3

        /** `दुई तिहाइ`, `तीन चौथाइ`. */
        const val FRACTION = 4

        /** Two or more single digits in a row: `नौ आठ चार एक`. */
        const val SEQUENCE = 5
        const val ORDINAL = 6
    }
}

/**
 * Reads a run of number words (tokens `[from, to)` of a [NumberTokens]) as one number. One forward pass, no
 * backtracking. A run that is not one well-formed number gives [NumberRun.NONE].
 */
internal object NumberRunParser {

    /** [strict] also reads नील, पद्म and शङ्ख as scale words. */
    fun parse(tokens: NumberTokens, from: Int, to: Int, strict: Boolean): NumberRun {
        val run = NumberRun()
        var k = from
        if (k >= to) return run
        if (tokens.word(k)?.kind == KIND_NEGATIVE) {
            run.negative = true
            k++
            if (k >= to) return run
        }
        val first = tokens.word(k) ?: return run
        when (first.kind) {
            KIND_HALF_PREFIX -> {
                val unit = tokens.word(k + 1)
                if (k + 1 >= to || unit == null) return run
                if (unit.kind == KIND_SCALE && first.value != 2L) {
                    // सवा लाख is one and a quarter लाख, पौने लाख three quarters of one.
                    quarters(run, 4 + first.value, tokens, k + 1, to, strict)
                } else if (unit.kind == KIND_UNIT && unit.value != 0L) {
                    quarters(run, unit.value * 4 + first.value, tokens, k + 2, to, strict)
                }
            }
            KIND_FRACTION -> quarters(run, first.value, tokens, k + 1, to, strict)
            KIND_DENOMINATOR -> if (k + 1 == to) fraction(run, 1, first.value)
            KIND_ORDINAL -> if (k + 1 == to) {
                run.kind = NumberRun.ORDINAL
                run.value = first.value
            }
            KIND_UNIT, KIND_SCALE, KIND_REPEAT -> if (!sequence(
                run, tokens, k, to,
            )) cardinal(run, tokens, k, to, strict)
        }
        return run
    }

    /** A value in quarters, optionally times one scale word: `साढे तीन सय` is 350. */
    private fun quarters(run: NumberRun, quarters: Long, tokens: NumberTokens, at: Int, to: Int, strict: Boolean) {
        run.viaFraction = true
        if (at == to) {
            if (quarters % 4 == 0L) {
                run.kind = NumberRun.CARDINAL
                run.value = quarters / 4
            } else {
                run.kind = NumberRun.QUARTERS
                run.numerator = quarters
            }
            return
        }
        val scale = tokens.word(at)
        if (at + 1 != to || scale == null || scale.kind != KIND_SCALE) return
        if (!strict && scale.value >= NepaliNumberWords.NEEL) return
        if (quarters > Long.MAX_VALUE / scale.value) return
        run.kind = NumberRun.CARDINAL
        run.value = quarters * (scale.value / 4)
        run.lastScale = scale.value
    }

    private fun fraction(run: NumberRun, numerator: Long, denominator: Long) {
        if (denominator <= 0 || numerator <= 0) return
        val divisor = gcd(numerator, denominator)
        run.kind = NumberRun.FRACTION
        run.numerator = numerator / divisor
        run.denominator = denominator / divisor
    }

    private fun gcd(a: Long, b: Long): Long {
        var x = a
        var y = b
        while (y != 0L) {
            val r = x % y
            x = y
            y = r
        }
        return if (x == 0L) 1 else x
    }

    /** Two or more single digits, with `डबल` and `ट्रिपल`: a phone number, a code, or "two or four". */
    private fun sequence(run: NumberRun, tokens: NumberTokens, from: Int, to: Int): Boolean {
        if (to - from < 2) return false
        val out = StringBuilder(to - from)
        var k = from
        while (k < to) {
            val word = tokens.word(k) ?: return false
            if (word.kind == KIND_REPEAT) {
                val next = tokens.word(k + 1)
                if (k + 1 >= to || next == null || next.kind != KIND_UNIT || next.value > 9) return false
                repeat(word.value.toInt()) { out.append('0' + next.value.toInt()) }
                k += 2
            } else if (word.kind == KIND_UNIT && word.value <= 9) {
                out.append('0' + word.value.toInt())
                k++
            } else {
                return false
            }
        }
        run.kind = NumberRun.SEQUENCE
        run.digits = out.toString()
        return true
    }

    /**
     * A cardinal with Nepali scales and what may follow it: a decimal part or a denominator word.
     *
     * `total` holds the groups closed by हजार and above, `current` the group being read. Scale words must
     * get smaller, with one exception: a number up to one लाख may be multiplied by a larger scale word once
     * (`पाँच सय करोड`, `एक हजार करोड`).
     */
    private fun cardinal(run: NumberRun, tokens: NumberTokens, from: Int, to: Int, strict: Boolean) {
        var total = 0L
        var current = 0L
        var lowestBig = Long.MAX_VALUE
        var hasUnit = false
        var hundredUsed = false
        var raised = false
        var zero = false
        var afterBig = false
        var ordinal = false
        var bare = false
        var lastScale = 0L
        var k = from
        while (k < to) {
            val word = tokens.word(k) ?: break
            val isLast = k + 1 == to
            // The last word of a longer number may be an ordinal: `एक सय एकौँ`, `एक सय छैटौँ`, `एक सयौँ`.
            val regularOrdinal = word.kind == KIND_ORDINAL && isLast && k > from
            val scaleOrdinal = word.kind == KIND_PLURAL && isLast && k > from && hasUnit
            if (word.kind == KIND_UNIT || regularOrdinal) {
                if (hasUnit || zero) {
                    run.sideBySide = word.kind == KIND_UNIT
                    break
                }
                if (word.value == 0L) {
                    if (k > from) break
                    zero = true
                }
                current += word.value
                hasUnit = true
                afterBig = false
                lastScale = 0
                ordinal = regularOrdinal
            } else if (word.kind == KIND_SCALE || scaleOrdinal) {
                val scale = word.value
                if (zero || (!strict && scale >= NepaliNumberWords.NEEL)) break
                // A bare scale word at the start (`हजार`, `सय`) is one of it and is not multiplied further.
                if (bare && (current == 100L || current == 0L) && k == from + 1) break
                ordinal = scaleOrdinal
                if (scale == NepaliNumberWords.HUNDRED) {
                    if (hundredUsed) break
                    if (!hasUnit) {
                        if (k > from) break
                        current = 100
                        bare = true
                    } else {
                        current *= 100
                    }
                    hasUnit = false
                    hundredUsed = true
                    afterBig = false
                } else {
                    if (current == 0L) {
                        if (k == from) {
                            current = 1
                            bare = true
                        } else if (afterBig && scale > lowestBig && !raised && total <= RAISE_LIMIT &&
                            total <= Long.MAX_VALUE / scale
                        ) {
                            total *= scale
                            raised = true
                            lowestBig = scale
                            lastScale = scale
                            k++
                            continue
                        } else {
                            break
                        }
                    }
                    if (scale < lowestBig) {
                        if (current > Long.MAX_VALUE / scale) break
                        val group = current * scale
                        if (total > Long.MAX_VALUE - group) break
                        total += group
                    } else if (!raised && total + current <= RAISE_LIMIT &&
                        total + current <= Long.MAX_VALUE / scale
                    ) {
                        total = (total + current) * scale
                        raised = true
                    } else {
                        break
                    }
                    lowestBig = scale
                    current = 0
                    hasUnit = false
                    hundredUsed = false
                    afterBig = true
                }
                lastScale = scale
            } else {
                break
            }
            k++
        }
        if (k == from || total > Long.MAX_VALUE - current) return
        val value = total + current
        if (k == to) {
            run.kind = if (ordinal) NumberRun.ORDINAL else NumberRun.CARDINAL
            run.value = value
            run.lastScale = lastScale
            return
        }
        val next = tokens.word(k)
        if (next == null || ordinal) return
        when (next.kind) {
            KIND_POINT -> decimalPart(run, value, tokens, k + 1, to)
            KIND_DENOMINATOR -> if (k + 1 == to) fraction(run, value, next.value)
            else -> Unit
        }
        if (run.kind != NumberRun.NONE) run.sideBySide = false
    }

    /** The digits after `दशमलव`: single digits one by one, or one two-digit number (`दशमलव पच्चीस`). */
    private fun decimalPart(run: NumberRun, whole: Long, tokens: NumberTokens, from: Int, to: Int) {
        if (from >= to) return
        val out = StringBuilder(to - from)
        for (k in from until to) {
            val word = tokens.word(k)
            if (word == null || word.kind != KIND_UNIT) return
            if (word.value > 9) {
                if (to - from != 1) return
                out.append(word.value)
            } else {
                out.append('0' + word.value.toInt())
            }
        }
        run.kind = NumberRun.DECIMAL
        run.value = whole
        run.digits = out.toString()
    }

    /** The largest number that may be multiplied by a larger scale word: `एक लाख करोड`. */
    private const val RAISE_LIMIT = 100_000L
}
