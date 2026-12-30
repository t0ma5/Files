// Dates, sizes and lengths as people write them
package files.app.data

import android.content.res.Resources
import files.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val steps = listOf("kB", "MB", "GB", "TB")

// "812 B", "5 kB", "393.0 MB"
fun sizeText(size: Long): String {
    if (size < 1000) return "$size B"
    var value = size / 1000.0
    var step = 0
    // 999.96 MB would be written as 1000.0 MB
    while (value >= (if (step == 0) 999.5 else 999.95) && step < steps.lastIndex) {
        value /= 1000
        step++
    }
    return (if (step == 0) String.format(Locale.ROOT, "%.0f", value) else String.format(Locale.ROOT, "%.1f", value)) + " " + steps[step]
}

private fun written(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
private val near = written("EEEE, d MMMM")
private val far = written("d MMMM yyyy")
private val month = written("MMMM yyyy")
private val short = written("d MMM")
private val shortYear = written("d MMM yyyy")
private val clock = written("HH:mm")
private val exact = written("d MMM yyyy · HH:mm")

fun dayOf(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

// "March 2025"
fun monthText(time: Long): String = month.format(dayOf(time))

// "Today", "Yesterday", "Friday, 21 November", "21 November 2025"
fun dayText(resources: Resources, day: LocalDate, today: LocalDate = LocalDate.now()): String = when {
    day == today -> resources.getString(R.string.today)
    day == today.minusDays(1) -> resources.getString(R.string.yesterday)
    day.year == today.year -> near.format(day)
    else -> far.format(day)
}

// For a list, where there is little room: "14:05", "21 Nov", "21 Nov 2025"
fun shortTime(time: Long, today: LocalDate = LocalDate.now()): String {
    if (time <= 0) return ""
    val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    return when {
        at.toLocalDate() == today -> clock.format(at)
        at.year == today.year -> short.format(at)
        else -> shortYear.format(at)
    }
}

fun exactTime(time: Long): String = exact.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

// Without a time zone, such as the clock of a camera
fun exactTime(time: LocalDateTime): String = exact.format(time)

// "1:15", "1:02:09"
fun lengthText(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    val rest = String.format(Locale.ROOT, "%02d", seconds % 60)
    return if (seconds < 3600) "${seconds / 60}:$rest" else String.format(Locale.ROOT, "%d:%02d:%s", seconds / 3600, seconds / 60 % 60, rest)
}
