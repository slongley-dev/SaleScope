package net.slongley.salescope.update

import java.math.BigInteger

@ConsistentCopyVisibility
internal data class SemVer private constructor(
    private val numbers: List<BigInteger>,
    val prerelease: List<String>,
) : Comparable<SemVer> {
    val core: String get() = numbers.joinToString(".")

    override fun compareTo(other: SemVer): Int {
        numbers.zip(other.numbers).forEach { (left, right) ->
            left.compareTo(right).takeIf { it != 0 }?.let { return it }
        }
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            return prerelease.isEmpty().compareTo(other.prerelease.isEmpty())
        }
        prerelease.zip(other.prerelease).forEach { (left, right) ->
            val leftNumber = left.takeIf { it.all(Char::isDigit) }?.toBigInteger()
            val rightNumber = right.takeIf { it.all(Char::isDigit) }?.toBigInteger()
            val order = when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right)
            }
            if (order != 0) return order
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }

    companion object {
        private val pattern = Regex(
            """(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""",
        )

        fun parse(value: String): SemVer? {
            if (value.length > 200) return null
            val match = pattern.matchEntire(value.removePrefix("v")) ?: return null
            val prerelease = match.groupValues[4].takeIf(String::isNotEmpty)?.split('.').orEmpty()
            if (prerelease.any { it.length > 1 && it.startsWith('0') && it.all(Char::isDigit) }) return null
            return SemVer(match.groupValues.subList(1, 4).map(String::toBigInteger), prerelease)
        }
    }
}
