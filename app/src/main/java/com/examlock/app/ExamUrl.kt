package com.examlock.app

import android.net.Uri

/**
 * Only exam links made by the Exam Lock web app are accepted.
 * If you host the web app on your own domain, add that host to [HOSTS].
 */
object ExamUrl {
    private val HOSTS = listOf("script.google.com", "script.googleusercontent.com")

    /** Returns a clean https exam link, or null when the QR code is not an Exam Lock exam link. */
    fun parse(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val u: Uri = try { Uri.parse(raw.trim()) } catch (e: Exception) { return null }
        if (u.scheme != "https") return null
        val host = u.host?.lowercase() ?: return null
        if (HOSTS.none { it == host }) return null
        val code = u.getQueryParameter("code")?.uppercase()?.filter { it.isLetterOrDigit() }
        if (code.isNullOrEmpty() || code.length > 12) return null
        return u.buildUpon().clearQuery().fragment(null).appendQueryParameter("code", code).build().toString()
    }

    /** Top-level pages the exam screen may open. Everything else is blocked. */
    fun isAllowedPage(u: Uri): Boolean {
        if (u.scheme != "https") return false
        val host = u.host?.lowercase() ?: return false
        return HOSTS.contains(host) || host.endsWith(".googleusercontent.com")
    }
}
