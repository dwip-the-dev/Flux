package com.dwip.flux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CrashLogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `format contains thread headline and cause chain`() {
        val cause = IllegalStateException("root cause detail")
        val error = RuntimeException("boom headline", cause)

        val report = CrashLogWriter.formatCrashReport("main-thread", error, 123_456_789L)

        assertTrue(report.contains("123456789"))
        assertTrue(report.contains("main-thread"))
        assertTrue(report.contains("RuntimeException"))
        assertTrue(report.contains("boom headline"))
        assertTrue(report.contains(error.toString()))
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("root cause detail"))
        assertTrue(report.contains("Caused by:"))
    }

    @Test
    fun `format handles null message and null thread`() {
        val report = CrashLogWriter.formatCrashReport(null, RuntimeException(), 42L)

        assertTrue(report.contains("42"))
        assertTrue(report.contains("RuntimeException"))
    }

    @Test
    fun `format deep cause chain is bounded and keeps outermost`() {
        var deep: Throwable = RuntimeException("cause-0-" + "x".repeat(1_000))
        for (i in 1..100) {
            deep = RuntimeException("cause-$i-" + "x".repeat(1_000), deep)
        }

        val report = CrashLogWriter.formatCrashReport("deep-thread", deep, 999L)

        assertTrue("length=${report.length}", report.length <= CrashLogWriter.MAX_REPORT_CHARS)
        assertTrue(report.contains("...[truncated]"))
        assertTrue(report.contains("RuntimeException"))
        assertTrue(report.contains("cause-100-"))
        assertTrue(report.contains("cause-0-"))
    }

    @Test
    fun `append creates log file with content`() {
        val dir = File(tempFolder.root, "nested/cache")
        val report = "=== Crash timestampMs=1 thread=main ===\nRuntimeException: boom\n"

        CrashLogWriter.appendCrashLog(dir, report)

        val logFile = File(dir, "crash.log")
        assertTrue(logFile.exists())
        assertTrue(logFile.readText().contains(report))
    }

    @Test
    fun `append keeps existing content under rotation limit`() {
        val dir = tempFolder.newFolder("append")
        val logFile = File(dir, "crash.log")
        logFile.writeText("previous\n")

        CrashLogWriter.appendCrashLog(dir, "new report")

        val content = logFile.readText()
        assertTrue(content.contains("previous"))
        assertTrue(content.contains("new report"))
    }

    @Test
    fun `append rotates oversized log and contains new report`() {
        val dir = tempFolder.newFolder("rotate")
        val logFile = File(dir, "crash.log")
        logFile.writeText("x".repeat(300_000))
        val oldLength = logFile.length()
        val report = "NEW-REPORT-MARKER"

        CrashLogWriter.appendCrashLog(dir, report)

        val content = logFile.readText()
        assertTrue(content.contains(report))
        assertTrue(logFile.length() < oldLength + report.length)
        assertEquals((report + "\n\n").length.toLong(), logFile.length())
    }
}
