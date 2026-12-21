package ai.antigem.data.remote.tailscale

import ai.antigem.MainActivity
import ai.antigem.data.service.AntiGemService
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Full Tailscale OAuth sign-in lifecycle for the embedded `tsnet` node:
 * - Keeps AntiGem alive via [AntiGemService] while the browser covers the app (so Android 12+
 *   does not freeze `tsnet`'s control socket).
 * - Opens the Tailscale login URL in a Chrome Custom Tab inside the app task (with VIEW fallback).
 * - Exposes [signingIn], [authUrl], and [error] so any screen can render Reopen / Copy / Cancel.
 * - Automatically brings AntiGem back to the front once Tailscale transitions to Running.
 */
object TailscaleOAuth {
    private const val TAG = "TailscaleOAuth"
    private const val LOGIN_WAIT_MS = 5 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loginJob: Job? = null

    private val _signingIn = MutableStateFlow(false)
    val signingIn: StateFlow<Boolean> = _signingIn.asStateFlow()

    private val _authUrl = MutableStateFlow<String?>(null)
    val authUrl: StateFlow<String?> = _authUrl.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun startSignIn(context: Context) {
        val appContext = context.applicationContext
        if (loginJob?.isActive == true) {
            _authUrl.value?.let { openInBrowserTab(context, it) }
            return
        }
        loginJob = scope.launch {
            _error.value = null
            _signingIn.value = true
            try {
                // Keep the process awake while the Custom Tab covers the screen.
                runCatching { AntiGemService.start(appContext, fromForeground = true) }

                val url = TailscaleNode.loginUrl(appContext)
                if (url.isNullOrBlank()) {
                    if (TailscaleNode.status.value.state != TailscaleStatus.State.Running) {
                        _error.value = "Tailscale did not return a sign-in link yet. Check your internet connection and try again."
                    }
                    return@launch
                }
                _authUrl.value = url
                openInBrowserTab(context, url)

                val joined = withTimeoutOrNull(LOGIN_WAIT_MS) {
                    TailscaleNode.status.first { it.state == TailscaleStatus.State.Running }
                }
                if (joined != null) {
                    _authUrl.value = null
                    returnOverBrowserTab(context)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Tailscale sign-in failed", e)
                _error.value = e.message ?: "Tailscale sign-in failed."
            } finally {
                _signingIn.value = false
            }
        }
    }

    fun reopenAuthPage(context: Context) {
        _authUrl.value?.let { openInBrowserTab(context, it) }
    }

    fun cancelSignIn() {
        loginJob?.cancel()
        loginJob = null
        _signingIn.value = false
    }

    fun clearError() {
        _error.value = null
    }

    /** Opens [url] in a Chrome Custom Tab inside this app's task, falling back to an external browser. */
    fun openInBrowserTab(context: Context, url: String) {
        val uri = Uri.parse(url)
        val activity = findActivity(context)
        runCatching {
            val customTabs = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            if (activity != null) {
                customTabs.launchUrl(activity, uri)
            } else {
                customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                customTabs.launchUrl(context, uri)
            }
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    /** Brings AntiGem back over an open Custom Tab after OAuth succeeds. */
    fun returnOverBrowserTab(context: Context) {
        val activity = findActivity(context)
        val intent = if (activity != null) {
            Intent(activity, activity.javaClass).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        } else {
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        runCatching { (activity ?: context).startActivity(intent) }
    }

    private fun findActivity(context: Context): Activity? =
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
}
