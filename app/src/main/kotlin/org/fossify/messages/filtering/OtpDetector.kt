@file:Suppress("MagicNumber")
package org.fossify.messages.filtering

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

data class OtpDetection(
    val code: String,
    val confidence: Int
)

@Suppress("TooManyFunctions")
class OtpDetector(private val rules: CompiledOtpRules) {
    fun detect(input: String): OtpDetection? {
        val normalizedText = normalize(input)
        if (normalizedText.isBlank()) return null

        val candidates = extractCandidates(normalizedText)
        if (candidates.isEmpty()) return null

        val cues = findCues(normalizedText)
        val negativeSpans = findNegativeSpans(normalizedText)
        val scoredCandidates = candidates
            .mapNotNull { scoreCandidate(normalizedText, it, cues, negativeSpans) }
            .groupBy { it.candidate.code }
            .mapNotNull { (_, matches) -> matches.maxByOrNull(ScoredCandidate::score) }
            .sortedByDescending(ScoredCandidate::score)

        val bestMatch = scoredCandidates.firstOrNull()
        val secondMatch = scoredCandidates.getOrNull(1)
        return bestMatch?.takeIf { match ->
            val marginOk = secondMatch == null ||
                match.score - secondMatch.score >= rules.ambiguityMargin
            match.score >= rules.minimumScore && marginOk
        }?.let {
            OtpDetection(
                code = it.candidate.code,
                confidence = it.score.coerceIn(0, 100)
            )
        }
    }

    private fun normalize(input: String): String {
        val compatibilityNormalized = Normalizer.normalize(input, Normalizer.Form.NFKC)
        val normalizedDigits = StringBuilder(compatibilityNormalized.length)
        var offset = 0

        while (offset < compatibilityNormalized.length) {
            val codePoint = compatibilityNormalized.codePointAt(offset)
            val digit = Character.digit(codePoint, 10)
            when {
                digit >= 0 -> normalizedDigits.append(digit)
                codePoint !in invisibleCodePoints -> normalizedDigits.appendCodePoint(codePoint)
            }
            offset += Character.charCount(codePoint)
        }

        return whitespaceRegex.replace(normalizedDigits.toString(), " ").trim()
    }

    private fun findCues(text: String): List<Cue> =
        rules.cuePatterns.flatMap { cuePattern ->
            cuePattern.regex.findAll(text).map { Cue(it.range, cuePattern.weight) }.toList()
        }

    private fun findNegativeSpans(text: String): List<NegativeSpanGroup> =
        rules.negativePatterns.mapNotNull { neg ->
            val ranges = neg.regex.findAll(text).map { it.range }.toList()
            if (ranges.isEmpty()) null else NegativeSpanGroup(neg.weight, ranges)
        }

    private fun extractCandidates(text: String): List<Candidate> {
        val candidates = mutableListOf<Candidate>()
        candidatePatterns.forEach { pattern ->
            pattern.findAll(text).forEach { match ->
                val rawCode = match.value.trim()
                val canonicalCode = rawCode.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
                if (isPossibleCode(rawCode, canonicalCode)) {
                    candidates += Candidate(rawCode, canonicalCode, match.range)
                }
            }
        }
        return candidates.distinctBy { CandidateKey(it.range.first, it.range.last, it.code) }
    }

    private fun isPossibleCode(rawCode: String, canonicalCode: String): Boolean {
        if (canonicalCode in rules.ignoredWords) return false
        if (!asciiCodeRegex.matches(canonicalCode)) return false
        if (dateWithSeparatorsRegex.matches(rawCode)) return false

        val containsDigit = canonicalCode.any(Char::isDigit)
        val containsLetter = canonicalCode.any(Char::isLetter)
        return when {
            containsDigit && containsLetter -> canonicalCode.length in 4..12
            containsDigit -> canonicalCode.length in 4..10
            else -> canonicalCode.length in 4..10 && rawCode.filter(Char::isLetter).all(Char::isUpperCase)
        }
    }

    private fun scoreCandidate(
        text: String,
        candidate: Candidate,
        cues: List<Cue>,
        negativeSpans: List<NegativeSpanGroup>
    ): ScoredCandidate? {
        val nearestCue = cues
            .map { cue -> cue to distance(candidate.range, cue.range) }
            .filter { (_, distance) -> distance <= MAXIMUM_CUE_DISTANCE }
            .minByOrNull { (_, distance) -> distance }

        val isLettersOnly = candidate.code.all(Char::isLetter)
        if (isLettersOnly && (nearestCue == null || nearestCue.second > MAXIMUM_LETTERS_ONLY_DISTANCE)) {
            return null
        }

        var score = shapeScore(candidate)
        if (nearestCue != null) {
            score += nearestCue.first.weight + cueDistanceScore(nearestCue.second)
            score += separatorScore(text, candidate.range, nearestCue.first.range)
        }

        val localContext = contextAround(text, candidate.range, CONTEXT_RADIUS)
        score += supportingContextScore(localContext)
        score -= negativeContextPenalty(candidate.range, nearestCue?.second, negativeSpans)

        if (isLettersOnly) score -= LETTERS_ONLY_PENALTY
        return ScoredCandidate(candidate, score)
    }

    private fun shapeScore(candidate: Candidate): Int {
        val code = candidate.code
        var score = when {
            code.all(Char::isDigit) && code.length == 6 -> 16
            code.all(Char::isDigit) && code.length in setOf(4, 5, 8) -> 11
            code.all(Char::isDigit) -> 6
            code.any(Char::isDigit) && code.any(Char::isLetter) -> 13
            else -> 6
        }
        if (candidate.raw.any { it == '-' || it.isWhitespace() }) score += 5
        return score
    }

    private fun cueDistanceScore(distance: Int): Int =
        when {
            distance <= 2 -> 38
            distance <= 8 -> 32
            distance <= 20 -> 24
            distance <= 50 -> 14
            distance <= 100 -> 5
            else -> -20
        }

    private fun separatorScore(text: String, candidateRange: IntRange, cueRange: IntRange): Int {
        if (candidateRange.intersects(cueRange)) return 0
        val betweenStart = minOf(candidateRange.last, cueRange.last) + 1
        val betweenEnd = maxOf(candidateRange.first, cueRange.first)
        if (betweenStart >= betweenEnd) return 0

        val between = text.substring(betweenStart, betweenEnd)
        return when {
            between.any { it in ":：=#" } -> 8
            between.contains('是') || between.contains('为') -> 5
            else -> 0
        }
    }

    private fun supportingContextScore(context: String): Int {
        var score = 0
        score += rules.securityPatterns.filter { it.regex.containsMatchIn(context) }.sumOf { it.weight }
        score += rules.authActionPatterns.filter { it.regex.containsMatchIn(context) }.sumOf { it.weight }
        score += rules.expiryPatterns.filter { it.regex.containsMatchIn(context) }.sumOf { it.weight }
        score += rules.entryPatterns.filter { it.regex.containsMatchIn(context) }.sumOf { it.weight }
        return score
    }

    private fun negativeContextPenalty(
        candidateRange: IntRange,
        nearestCueDistance: Int?,
        negativeSpans: List<NegativeSpanGroup>
    ): Int = negativeSpans.sumOf { group ->
        val negativeDistance = group.ranges
            .map { range -> distance(candidateRange, range) }
            .filter { distance -> distance <= MAXIMUM_NEGATIVE_DISTANCE }
            .minOrNull()
            ?: return@sumOf 0

        val distanceFactor = when {
            negativeDistance <= 2 -> 1.0
            negativeDistance <= 10 -> 0.7
            else -> 0.4
        }
        val cueProtectionFactor = if (
            nearestCueDistance != null &&
            nearestCueDistance <= CLOSE_CUE_DISTANCE &&
            nearestCueDistance < negativeDistance
        ) {
            CLOSE_CUE_PENALTY_FACTOR
        } else {
            1.0
        }
        (group.weight * distanceFactor * cueProtectionFactor).roundToInt()
    }

    private fun contextAround(text: String, range: IntRange, radius: Int): String {
        val start = (range.first - radius).coerceAtLeast(0)
        val endExclusive = (range.last + radius + 1).coerceAtMost(text.length)
        return text.substring(start, endExclusive)
    }

    private fun distance(first: IntRange, second: IntRange): Int =
        when {
            first.intersects(second) -> 0
            first.last < second.first -> second.first - first.last - 1
            else -> first.first - second.last - 1
        }

    private fun IntRange.intersects(other: IntRange): Boolean =
        first <= other.last && other.first <= last

    private data class Candidate(val raw: String, val code: String, val range: IntRange)
    private data class CandidateKey(val first: Int, val last: Int, val code: String)
    private data class Cue(val range: IntRange, val weight: Int)
    private data class NegativeSpanGroup(val weight: Int, val ranges: List<IntRange>)
    private data class ScoredCandidate(val candidate: Candidate, val score: Int)

    private companion object {
        const val MAXIMUM_CUE_DISTANCE = 160
        const val MAXIMUM_LETTERS_ONLY_DISTANCE = 24
        const val CONTEXT_RADIUS = 72
        const val MAXIMUM_NEGATIVE_DISTANCE = 30
        const val CLOSE_CUE_DISTANCE = 16
        const val CLOSE_CUE_PENALTY_FACTOR = 0.25
        const val LETTERS_ONLY_PENALTY = 22

        val invisibleCodePoints = setOf(
            0x200B, 0x200C, 0x200D, 0x200E, 0x200F,
            0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
            0x2060, 0x2066, 0x2067, 0x2068, 0x2069, 0xFEFF
        )

        val whitespaceRegex = Regex("""\s+""")
        val asciiCodeRegex = Regex("""[A-Z0-9]+""")
        val dateWithSeparatorsRegex = Regex("""\d{4}[-/]\d{1,2}[-/]\d{1,2}""")

        val candidatePatterns = listOf(
            Regex("""(?<![A-Za-z0-9-])[A-Za-z0-9]{4,12}(?![A-Za-z0-9-])"""),
            Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+(?![A-Za-z0-9])"""),
            Regex("""(?<![A-Za-z0-9])\d{1,4}(?:[ \t]+\d{1,4}){1,3}(?![A-Za-z0-9])"""),
            Regex("""(?<![A-Za-z0-9])(?:[A-Za-z0-9][ \t]+){3,11}[A-Za-z0-9](?![A-Za-z0-9])""")
        )
    }
}
