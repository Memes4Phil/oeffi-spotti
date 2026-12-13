package io.github.memes4phil.oeffispotti.golden

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every tracked scenario of fixtures/expected, run through the Kotlin core, gives the five expected files
 * byte for byte (incident rules, section 7.2). One test per scenario, so that a single scenario can be
 * set aside with @Ignore and a reason.
 */
class GoldenScenarioTest {
    @Test fun eveningWienerLinienHalf() = check("evening-20261212")

    @Test fun gapWienerLinienHalf() = check("gap-1657-2123")

    @Test fun himAdhocComp() = check("him-adhoc-comp")

    @Test fun himCappedEmpty() = check("him-capped-empty")

    @Test fun himCatalog() = check("him-catalog")

    @Test fun himPeriodStarted() = check("him-period-started")

    @Test fun himVanishReturn() = check("him-vanish-return")

    @Test fun pcWienerLinienHalf() = check("pc-1657")

    @Test fun phone11() = check("phone-11")

    @Test fun phone11FailedPolls() = check("phone-11-failed-polls")

    @Test fun s1ReopenMessage() = check("s1-reopen-message")

    @Test fun s2LiftFlap() = check("s2-lift-flap")

    @Test fun s3FollowUp() = check("s3-follow-up")

    @Test fun s4Missed() = check("s4-missed")

    @Test fun s5CategoryGuard() = check("s5-category-guard")

    @Test fun s7GapSplit() = check("s7-gap-split")

    @Test fun s7GapSplitSameStart() = check("s7-gap-split-same-start")

    @Test fun s8Line31Order() = check("s8-line31-order")

    @Test fun s9ReopenLink() = check("s9-reopen-link")

    @Test fun s10EndAndStart() = check("s10-end-and-start")

    @Test fun s11LinesAndLinks() = check("s11-lines-and-links")

    @Test fun s12SummerTime() = check("s12-summer-time")

    @Test fun s13FollowUpFlap() = check("s13-followup-flap")

    @Test fun s14EditedText() = check("s14-edited-text")

    @Test fun s15LongStoppage() = check("s15-long-stoppage")

    @Test fun s16MultilineMessage() = check("s16-multiline-message")

    @Test fun su2Headline() = check("su2-headline")

    @Test fun su2HeadlineAlone() = check("su2-headline-alone")

    /** A scenario folder without a test above would never be compared. */
    @Test
    fun everyTrackedScenarioHasATest() {
        assertEquals(SCENARIOS.sorted(), ScenarioRunner.trackedScenarios().map { it.name })
    }

    private fun check(name: String) {
        val dir = ScenarioRunner.expected.resolve(name)
        assertTrue("scenario folder $name is missing", dir.resolve("scenario.json").isFile)
        val result = ScenarioRunner.run(ScenarioRunner.load(dir))
        val differences = ScenarioRunner.compare(dir, result.outputs)
        assertTrue("$name:\n" + differences.joinToString("\n"), differences.isEmpty())
    }

    private companion object {
        val SCENARIOS = listOf(
            "evening-20261212", "gap-1657-2123", "him-adhoc-comp", "him-capped-empty", "him-catalog", "him-period-started",
            "him-vanish-return", "pc-1657", "phone-11", "phone-11-failed-polls", "s1-reopen-message", "s2-lift-flap", "s3-follow-up",
            "s4-missed", "s5-category-guard", "s7-gap-split", "s7-gap-split-same-start", "s8-line31-order", "s9-reopen-link",
            "s10-end-and-start", "s11-lines-and-links", "s12-summer-time", "s13-followup-flap", "s14-edited-text",
            "s15-long-stoppage", "s16-multiline-message", "su2-headline", "su2-headline-alone",
        )
    }
}
