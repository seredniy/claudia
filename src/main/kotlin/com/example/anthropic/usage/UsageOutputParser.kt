package com.example.anthropic.usage

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * Reads the limits printed by `claude -p /usage`:
 * ```
 * Current session: 43% used · 3h 14m of 5h · resets Dec 13 at 1:50am (Europe/Warsaw)
 * Current week (all models): 17% used · day 3 of 7 · resets Jan 2, 2027 at 9am (Europe/Warsaw)
 * Current week (Fable): 0% used
 * ```
 */
internal object UsageOutputParser {
    private const val ALL_MODELS = "all models"
    private val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val limitLine = Regex(
        """^\s*(?:Current\s+)?(?:(session)|week(?:ly)?(?:\s*\(([^)]+)\))?):\s*(\d+(?:\.\d+)?)%\s*used(.*)$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )
    private val resets = Regex("""resets\s+(?:at\s+)?(.+?)(?:\s*\(([^)]+)\))?\s*$""", RegexOption.IGNORE_CASE)
    private val resetFormat = DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern("MMM d[, yyyy] 'at' h[:mm]a")
        .parseDefaulting(ChronoField.MINUTE_OF_HOUR, 0)
        .toFormatter(Locale.US)

    /** Null when the output has no limits: signed out, or an account without a subscription. */
    fun parse(output: String, now: Instant): UsageData? {
        val text = resultText(output).replace(ansi, "")
        var session: UsageWindow? = null
        val weeks = linkedMapOf<String, UsageWindow>()

        for (match in limitLine.findAll(text)) {
            val (sessionWord, model, percent, rest) = match.destructured
            val isSession = sessionWord.isNotEmpty()
            val window = UsageWindow(
                percent.toDouble().coerceIn(0.0, 100.0),
                resetTime(rest, now),
                if (isSession) Duration.ofHours(5) else Duration.ofDays(7)
            )
            if (isSession) {
                session = session ?: window
            } else {
                weeks.putIfAbsent(model.ifEmpty { ALL_MODELS }.let { if (it.equals(ALL_MODELS, true)) ALL_MODELS else it }, window)
            }
        }
        if (session == null && weeks.isEmpty()) return null

        val models = weeks - ALL_MODELS
        // Some plans limit only single models, then the tightest one is what matters.
        val common = weeks[ALL_MODELS]
        val tightest = if (common == null) models.maxByOrNull { it.value.utilization } else null
        return UsageData(session, common ?: tightest?.value, tightest?.key, models, now)
    }

    /** The output is JSON with the text in `result`, or the text itself in older versions. */
    private fun resultText(output: String): String = try {
        ((JsonParser.parseString(output) as? JsonObject)?.get("result")?.takeIf { it.isJsonPrimitive }?.asString) ?: output
    } catch (_: JsonSyntaxException) {
        output
    }

    private fun resetTime(text: String, now: Instant): Instant? {
        val (stamp, zoneName) = resets.find(text)?.destructured ?: return null
        return try {
            val zone = if (zoneName.isEmpty()) ZoneId.systemDefault() else ZoneId.of(zoneName)
            val parsed = resetFormat.parse(stamp.trim())
            val day = MonthDay.of(parsed.get(ChronoField.MONTH_OF_YEAR), parsed.get(ChronoField.DAY_OF_MONTH))
            val time = LocalTime.from(parsed)
            val thisYear = now.atZone(zone).year
            val years = if (parsed.isSupported(ChronoField.YEAR_OF_ERA)) {
                listOf(parsed.get(ChronoField.YEAR_OF_ERA))
            } else {
                // The year is printed only when it differs from the current one, older versions never print it.
                listOf(thisYear - 1, thisYear, thisYear + 1)
            }
            years.map { day.atYear(it).atTime(time).atZone(zone).toInstant() }
                .minBy { Duration.between(now, it).abs() }
        } catch (_: DateTimeException) {
            null
        }
    }
}
