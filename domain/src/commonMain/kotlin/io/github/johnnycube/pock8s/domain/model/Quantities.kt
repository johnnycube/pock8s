package io.github.johnnycube.pock8s.domain.model

/**
 * Kubernetes resource quantities (`resource.Quantity`) as whole numbers: CPU in nanocores, memory in bytes. Used for what
 * metrics-server reports and for requests, limits and allocatable, so usage and capacity are read the same way.
 *
 * The grammar is the API's: a decimal number, then a binary suffix (`Ki` to `Ei`), a decimal suffix (`n`, `u`, `m`, none,
 * `k`, `M` to `E`) or an exponent (`e3`, `E-2`). A negative value, a value that does not fit a [Long] after scaling and
 * anything else is null: a quantity the app cannot read is unknown, never zero. A fraction below the unit rounds up, as
 * the API server rounds a quantity it stores.
 */
object Quantities {
    /** Longest number of digits read; more digits than a [Long] holds make the quantity unknown. */
    private const val MAX_DIGITS = 18
    private const val MAX_LENGTH = 64
    private const val NANOS_PER_CORE_EXPONENT = 9
    private const val BITS_PER_STEP = 10

    private val binary = mapOf("Ki" to 1, "Mi" to 2, "Gi" to 3, "Ti" to 4, "Pi" to 5, "Ei" to 6)
    private val decimal = mapOf("n" to -9, "u" to -6, "m" to -3, "" to 0, "k" to 3, "M" to 6, "G" to 9, "T" to 12, "P" to 15, "E" to 18)

    /** CPU in nanocores: `250m` is 250,000,000, `2` is 2,000,000,000, `1234n` is 1,234. */
    fun cpuNanocores(quantity: String): Long? = scaled(quantity, NANOS_PER_CORE_EXPONENT)

    /** Memory and storage in bytes: `128Mi` is 134,217,728, `1G` is 1,000,000,000. */
    fun bytes(quantity: String): Long? = scaled(quantity, 0)

    /** [a] plus [b], two quantities (never negative), or null when the sum does not fit a [Long]. */
    fun addOrNull(a: Long, b: Long): Long? = if (a < 0 || b < 0 || a > Long.MAX_VALUE - b) null else a + b

    /** [a] times [b], two quantities (never negative), or null when the product does not fit a [Long]. */
    fun timesOrNull(a: Long, b: Long): Long? = if (a < 0 || b < 0) null else times(a, b)

    /** [quantity] times ten to the [shift], rounded up; null when it is not a quantity or does not fit. */
    private fun scaled(quantity: String, shift: Int): Long? {
        if (quantity.isEmpty() || quantity.length > MAX_LENGTH) return null
        val number = number(quantity) ?: return null
        val (power2, exponent) = suffix(quantity.substring(number.end)) ?: return null
        var value = number.mantissa
        repeat(power2) { value = times(value, 2) ?: return null }
        return shifted(value, exponent + shift - number.scale)
    }

    /** The digits of a quantity: [mantissa] times ten to the minus [scale], the suffix starting at [end]. */
    private class Number(val mantissa: Long, val scale: Int, val end: Int)

    private fun number(quantity: String): Number? {
        var index = if (quantity[0] == '+') 1 else 0
        var mantissa = 0L
        var digits = 0
        var scale = 0
        var seenPoint = false
        var seenDigit = false
        while (index < quantity.length) {
            val c = quantity[index]
            if (c == '.' && !seenPoint) {
                seenPoint = true
            } else if (c in '0'..'9') {
                seenDigit = true
                if (mantissa != 0L || c != '0') {
                    if (++digits > MAX_DIGITS) return null
                    mantissa = mantissa * 10 + (c - '0')
                }
                if (seenPoint) scale++
            } else {
                break
            }
            index++
        }
        return if (seenDigit) Number(mantissa, scale, index) else null
    }

    /** The powers of two and of ten a suffix stands for, or null when it is none. */
    private fun suffix(suffix: String): Pair<Int, Int>? {
        binary[suffix]?.let { return it * BITS_PER_STEP to 0 }
        decimal[suffix]?.let { return 0 to it }
        if (suffix.length < 2 || (suffix[0] != 'e' && suffix[0] != 'E')) return null
        val exponent = suffix.substring(1).toIntOrNull()?.takeIf { it in -MAX_LENGTH..MAX_LENGTH } ?: return null
        return 0 to exponent
    }

    /** [value] times ten to the [exp10], rounded up. */
    private fun shifted(value: Long, exp10: Int): Long? {
        var result = value
        if (exp10 >= 0) {
            repeat(exp10) { result = times(result, 10) ?: return null }
            return result
        }
        var divisor = 1L
        repeat(-exp10) { divisor = times(divisor, 10) ?: return if (value == 0L) 0 else 1 }
        return result / divisor + if (result % divisor == 0L) 0 else 1
    }

    private fun times(a: Long, b: Long): Long? = if (a != 0L && b > Long.MAX_VALUE / a) null else a * b
}
