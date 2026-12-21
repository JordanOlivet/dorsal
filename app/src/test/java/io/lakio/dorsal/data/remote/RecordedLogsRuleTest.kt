package io.lakio.dorsal.data.remote

import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Test
import org.junit.internal.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

// The rule of the family's diagnosis (R-2.7): it must leave an assumption's skip a skip. A rule
// that wrapped every Throwable would turn a future assumeTrue into a failure — the review named
// it, and this test stands guard over it.
class RecordedLogsRuleTest {

    @Test
    fun `the rule lets an assumption skip stand as a skip`() {
        val rule: TestRule = RecordedLogsRule()
        val statement = object : Statement() {
            override fun evaluate() {
                Assume.assumeTrue(false)
            }
        }
        try {
            rule.apply(statement, Description.createTestDescription(RecordedLogsRuleTest::class.java, "skip")).evaluate()
            fail("the assumption should have skipped the test")
        } catch (skipped: AssumptionViolatedException) {
            // The skip stands: the rule passed it through untouched.
        }
    }
}
