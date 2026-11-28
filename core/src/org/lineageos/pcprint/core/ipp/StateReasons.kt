package org.lineageos.pcprint.core.ipp

/** What the app tells the person about a printer-state-reasons or job-state-reasons keyword. */
enum class Problem(val isBlocking: Boolean) {
    MEDIA_EMPTY(true),
    MEDIA_JAM(true),
    MEDIA_LOW(false),
    MEDIA_NEEDED(true),
    TONER_EMPTY(true),
    TONER_LOW(false),
    INK_EMPTY(true),
    INK_LOW(false),
    DOOR_OPEN(true),
    OUTPUT_FULL(true),
    INPUT_TRAY_MISSING(true),
    OFFLINE(true),
    PAUSED(true),
    SHUTDOWN(true),
    WASTE_FULL(true),
    OTHER(true),
}

/** A problem, and whether it stops printing (an error) or only warns. */
data class Issue(val problem: Problem, val isError: Boolean)

object StateReasons {
    private val SUFFIXES = listOf("-error", "-warning", "-report")

    /** Keywords (without their severity suffix) to problems; the first matching prefix wins. */
    private val PROBLEMS: List<Pair<String, Problem>> = listOf(
        "media-empty" to Problem.MEDIA_EMPTY,
        "media-jam" to Problem.MEDIA_JAM,
        "media-low" to Problem.MEDIA_LOW,
        "media-needed" to Problem.MEDIA_NEEDED,
        "toner-empty" to Problem.TONER_EMPTY,
        "toner-low" to Problem.TONER_LOW,
        "marker-supply-empty" to Problem.INK_EMPTY,
        "marker-supply-low" to Problem.INK_LOW,
        "marker-ink-almost-empty" to Problem.INK_LOW,
        "marker-waste-full" to Problem.WASTE_FULL,
        "marker-waste-almost-full" to Problem.WASTE_FULL,
        "door-open" to Problem.DOOR_OPEN,
        "cover-open" to Problem.DOOR_OPEN,
        "interlock-open" to Problem.DOOR_OPEN,
        "output-area-full" to Problem.OUTPUT_FULL,
        "output-tray-missing" to Problem.OUTPUT_FULL,
        "input-tray-missing" to Problem.INPUT_TRAY_MISSING,
        "offline" to Problem.OFFLINE,
        "connecting-to-device" to Problem.OFFLINE,
        "timed-out" to Problem.OFFLINE,
        "paused" to Problem.PAUSED,
        "moving-to-paused" to Problem.PAUSED,
        "shutdown" to Problem.SHUTDOWN,
    )

    /** Reasons that only inform (or are about the job itself) and are not shown. */
    private val QUIET = setOf(
        "none", "job-printing", "job-queued", "job-incoming", "job-completed-successfully", "processing-to-stop-point",
        "job-data-insufficient", "other", "spool-area-full", "cups-waiting-for-job-completed", "identify-printer-requested",
        "printer-stopped", "printer-stopped-partly", "job-canceled-by-user", "job-canceled-at-device", "job-canceled-by-operator",
        "job-completed-with-warnings", "job-completed-with-errors", "job-hold-until-specified", "job-fetchable", "aborted-by-system",
        "job-transforming", "job-printed-successfully", "queued-in-device",
    )

    fun severityOf(keyword: String): String = SUFFIXES.firstOrNull { keyword.endsWith(it) }?.removePrefix("-") ?: "error"

    fun baseOf(keyword: String): String = SUFFIXES.fold(keyword) { k, suffix -> k.removeSuffix(suffix) }

    /** The problems behind a list of reasons, errors first, without repeats; reports are left out. */
    fun issuesOf(reasons: List<String>): List<Issue> =
        reasons.filterNot { severityOf(it) == "report" || baseOf(it) in QUIET }
            .map { Issue(problemOf(baseOf(it)), isError = severityOf(it) == "error" && problemOf(baseOf(it)).isBlocking) }
            .distinctBy { it.problem }
            .sortedByDescending { it.isError }

    private fun problemOf(base: String): Problem =
        PROBLEMS.firstOrNull { (prefix, _) -> base.startsWith(prefix) }?.second ?: Problem.OTHER
}
