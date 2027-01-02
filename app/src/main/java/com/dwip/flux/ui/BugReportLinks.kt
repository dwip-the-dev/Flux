package com.dwip.flux.ui

/**
 * Builds prefilled GitHub "new issue" URLs for bug reports.
 *
 * Two targets:
 *  - [newBugReportUrl] — a standard GitHub issue with a markdown template
 *    pre-filled (works from any browser / GitHub app without a login issue).
 *  - [newIssueChooserUrl] — the repository's issue-chooser page (lets the
 *    reporter pick the Bug report issue form when preferred).
 *
 * The body asks the questions that actually let us pinpoint a bug:
 * what happened, how to reproduce, screenshots/video, device + Android, and
 * Flux version (auto-filled when known).
 */
internal object BugReportLinks {
    const val REPO = "dwip-the-dev/Flux"
    const val NEW_ISSUE_BASE = "https://github.com/$REPO/issues/new"
    const val ISSUE_CHOOSER_URL = "https://github.com/$REPO/issues/new/choose"

    /**
     * Prefilled issue URL.
     *
     * @param version Flux version string (e.g. "1.1.0 (123)"); blank = placeholder.
     * @param device  Device + Android model string (e.g. "Pixel 8, Android 15").
     * @param android Android API level (e.g. 35).
     */
    fun newBugReportUrl(
        version: String = "",
        device: String = "",
        android: String = "",
    ): String {
        val title = "[Bug]: "
        val body = buildString {
            appendLine("### What happened?")
            appendLine("<!-- Describe the problem and what you expected instead. -->")
            appendLine()
            appendLine("### Steps to reproduce")
            appendLine("1. Go to …")
            appendLine("2. Tap …")
            appendLine("3. See …")
            appendLine()
            appendLine("### Screenshots / video")
            appendLine("<!-- Drag & drop a screenshot or short screen recording here. -->")
            appendLine()
            appendLine("### Device & Android version")
            appendLine("- Device: ${device.ifBlank { "e.g. Pixel 8" }}")
            appendLine("- Android: ${android.ifBlank { "e.g. 15" }}")
            appendLine()
            appendLine("### Flux version")
            appendLine("- Version: ${version.ifBlank { "e.g. 1.1.0" }}")
            appendLine("- Build: ${buildKind()}")
            appendLine()
            appendLine("### Logs")
            appendLine("<!-- Optional: Settings → Developer → Diagnostics / crash log. Redact any tokens or keys first! -->")
            appendLine()
            appendLine("### Before submitting")
            appendLine("- [ ] I searched existing issues and didn't find a duplicate")
            appendLine("- [ ] This report contains no API keys, tokens, passwords, or other secrets")
        }
        return buildString {
            append(NEW_ISSUE_BASE)
            append("?title=").append(encode(title))
            append("&labels=").append(encode("bug"))
            append("&body=").append(encode(body))
        }
    }

    /** Short build channel descriptor (CI vs release) from the app's BuildConfig. */
    fun buildKind(): String = runCatching {
        val cls = Class.forName("com.dwip.flux.BuildConfig")
        val channel = cls.getField("BUILD_CHANNEL").get(null) as? String ?: ""
        if (channel.isNotBlank()) channel else "release"
    }.getOrDefault("release")

    /** The issue-chooser page for the repo. */
    fun newIssueChooserUrl(): String = ISSUE_CHOOSER_URL

    internal fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
