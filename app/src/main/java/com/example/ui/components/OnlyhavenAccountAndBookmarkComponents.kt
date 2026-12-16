package com.example.ui.components

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.network.OnlyhavenAccountSession
import com.example.network.OnlyhavenAccountUiState
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenScraper
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

private class OnlyhavenAuthJsBridge(
    private val onSessionProbeJson: (rawJson: String) -> Unit,
    private val onBookmarksPrefetchJson: (rawJson: String) -> Unit
) {
    @JavascriptInterface
    fun onSessionJson(rawJson: String?) {
        if (!rawJson.isNullOrBlank() && rawJson.trimStart().startsWith("{")) {
            runCatching { CookieManager.getInstance().flush() }
            onSessionProbeJson(rawJson)
        }
    }

    @JavascriptInterface
    fun onBookmarksJson(rawJson: String?) {
        val clean = rawJson?.trim().orEmpty()
        if (clean.startsWith("{") || clean.startsWith("[")) {
            runCatching { CookieManager.getInstance().flush() }
            onBookmarksPrefetchJson(clean)
        }
    }
}

/**
 * Flat matte monochrome OnlyHaven Account card matching our app's M3 Account design system.
 * Exclusively uses Browser Sign-In.
 */
@Composable
fun OnlyhavenAccountSectionCard(
    session: OnlyhavenAccountSession,
    uiState: OnlyhavenAccountUiState,
    isSupabaseAuthenticated: Boolean,
    onOpenBrowserSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onClearStatus: () -> Unit,
    modifier: Modifier = Modifier,
    isSyncingBookmarks: Boolean = false,
    onSyncBookmarks: (() -> Unit)? = null,
    onPushLocalBookmarks: (() -> Unit)? = null,
    showSectionHeader: Boolean = true,
    colors: SettingsColors = rememberSettingsColors()
) {
    var showSignOutConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(session.isLoggedIn) {
        if (!session.isLoggedIn) {
            showSignOutConfirm = false
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (showSectionHeader) {
            SettingsSectionHeader(text = "OnlyHaven Account")
        }

        if (session.isLoggedIn) {
            val displayName = session.username.ifBlank { "OnlyHaven Member" }
            val initial = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "O"
            val subtitleText = buildString {
                if (session.email.isNotBlank()) {
                    append(session.email)
                } else {
                    append("cum.st")
                }
                append(" • ")
                append(
                    if (isSupabaseAuthenticated) {
                        "Session saved in Supabase"
                    } else {
                        "Active on this device"
                    }
                )
            }

            GroupedCard(
                colors = colors,
                modifier = Modifier.testTag("onlyhaven_account_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(colors.primaryButtonBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initial,
                            color = colors.primaryButtonText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = displayName,
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitleText,
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (onSyncBookmarks != null) {
                    SettingsDivider(colors = colors)
                    SettingsRow(
                        title = "Sync Account Bookmarks",
                        subtitle = if (isSyncingBookmarks) {
                            "Syncing creators & posts with cum.st..."
                        } else {
                            "Fetch creators & posts saved on your OnlyHaven account"
                        },
                        iconRole = AppIconRole.REFRESH,
                        onClick = {
                            if (!isSyncingBookmarks) {
                                onClearStatus()
                                onSyncBookmarks()
                            }
                        },
                        modifier = Modifier.testTag("onlyhaven_account_sync_button")
                    )
                }

                if (onPushLocalBookmarks != null) {
                    SettingsDivider(colors = colors)
                    SettingsRow(
                        title = "Push Local Bookmarks to Account",
                        subtitle = "Upload local saved creators & posts to cum.st",
                        iconRole = AppIconRole.CLOUD_UPLOAD,
                        onClick = {
                            if (!isSyncingBookmarks) {
                                onClearStatus()
                                onPushLocalBookmarks()
                            }
                        },
                        modifier = Modifier.testTag("onlyhaven_account_push_button")
                    )
                }

                SettingsDivider(colors = colors)
                SettingsRow(
                    title = "Sign Out",
                    subtitle = if (isSupabaseAuthenticated) {
                        "Clear local & saved Supabase OnlyHaven session"
                    } else {
                        "Sign out from cum.st on this device"
                    },
                    iconRole = AppIconRole.EXTERNAL_PLAYER,
                    danger = true,
                    onClick = { showSignOutConfirm = true },
                    modifier = Modifier.testTag("onlyhaven_account_signout_button")
                )
            }
        } else {
            GroupedCard(
                colors = colors,
                modifier = Modifier.testTag("onlyhaven_account_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Text(
                        text = "Browser Sign-In",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Sign in on cum.st through the in-app browser to sync creator & post bookmarks.",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = colors.textSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.fieldContainer)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.LANGUAGE_WEB),
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "cum.st",
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Opens cum.st directly in the in-app browser so you can sign in cleanly. Your BetterAuth session is captured automatically when login succeeds.",
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            onClearStatus()
                            onOpenBrowserSignIn()
                        },
                        enabled = !uiState.isLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("onlyhaven_account_browser_signin_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryButtonBg,
                            contentColor = colors.primaryButtonText,
                            disabledContainerColor = colors.buttonContainer,
                            disabledContentColor = colors.textSecondary
                        )
                    ) {
                        if (uiState.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = colors.primaryButtonText
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Verifying Session...",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp
                            )
                        } else {
                            Text(
                                text = "Open Browser Sign-In",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp
                            )
                        }
                    }
                }
            }
        }

        val hasError = !uiState.errorMessage.isNullOrBlank()
        val statusText = uiState.errorMessage ?: uiState.statusMessage
        SettingsExpandableVisibility(
            visible = !statusText.isNullOrBlank(),
            label = "onlyhaven_account_status"
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.fieldContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = statusText.orEmpty(),
                    color = if (hasError) colors.danger else colors.textPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.testTag("onlyhaven_account_status_text")
                )
            }
        }
    }

    if (showSignOutConfirm) {
        SettingsConfirmBottomSheet(
            title = "Sign out of OnlyHaven?",
            message = "Your locally saved creators and posts remain intact. Signing out clears this device's active cum.st session.",
            confirmLabel = "Sign Out",
            isDanger = true,
            iconRole = AppIconRole.EXTERNAL_PLAYER,
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onDismissRequest = { showSignOutConfirm = false },
            confirmTestTag = "onlyhaven_account_signout_confirm_button",
            cancelTestTag = "onlyhaven_account_signout_cancel_button",
            colors = colors
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenAccountBottomSheet(
    session: OnlyhavenAccountSession,
    uiState: OnlyhavenAccountUiState,
    isSupabaseAuthenticated: Boolean,
    isSyncingBookmarks: Boolean,
    onOpenBrowserSignIn: () -> Unit,
    onSyncBookmarks: () -> Unit,
    onPushLocalBookmarks: () -> Unit,
    onSignOut: () -> Unit,
    onClearStatus: () -> Unit,
    onDismissRequest: () -> Unit,
    colors: SettingsColors = rememberSettingsColors()
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    SettingsModalBottomSheet(
        title = "OnlyHaven Account",
        subtitle = if (session.isLoggedIn) {
            "Signed in as ${session.username.ifBlank { "Member" }}"
        } else {
            "cum.st • Browser Sign-In"
        },
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("onlyhaven_account_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
        ) {
            OnlyhavenAccountSectionCard(
                session = session,
                uiState = uiState,
                isSupabaseAuthenticated = isSupabaseAuthenticated,
                onOpenBrowserSignIn = onOpenBrowserSignIn,
                onSignOut = onSignOut,
                onClearStatus = onClearStatus,
                isSyncingBookmarks = isSyncingBookmarks,
                onSyncBookmarks = onSyncBookmarks,
                onPushLocalBookmarks = onPushLocalBookmarks,
                showSectionHeader = false,
                colors = colors
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenBrowserLoginSheet(
    targetUrl: String = OnlyhavenScraper.LOGIN_PAGE_URL,
    onVerified: () -> Unit,
    onDismissRequest: () -> Unit,
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var hasFirstPageLoaded by remember { mutableStateOf(false) }
    var pageLoadError by remember { mutableStateOf<String?>(null) }
    var currentPageUrl by remember { mutableStateOf(targetUrl) }
    var autoCompleted by remember { mutableStateOf(false) }
    var isDisposed by remember { mutableStateOf(false) }
    val latestOnVerified by rememberUpdatedState(onVerified)

    val hostLabel = remember(currentPageUrl) {
        runCatching { Uri.parse(currentPageUrl).host }
            .getOrNull()
            .orEmpty()
            .ifBlank { "cum.st" }
    }
    val isCurrentlyOnBookmarks = remember(currentPageUrl) {
        currentPageUrl.contains("/account/bookmarks", ignoreCase = true)
    }

    val sessionProbeScript = remember {
        """
        (function() {
          try {
            fetch('/api/auth/get-session', { credentials: 'include' })
              .then(function(r) { return r.ok ? r.text() : ''; })
              .then(function(txt) {
                if (txt && txt.trim().startsWith('{') && txt.indexOf('"user"') !== -1 && window.OnlyhavenAuthBridge) {
                  window.OnlyhavenAuthBridge.onSessionJson(txt);
                  fetch('/api/v1/bookmarks/export', { credentials: 'include', headers: { 'Accept': 'application/json' } })
                    .then(function(br) { return br.ok ? br.text() : ''; })
                    .then(function(btxt) {
                      if (btxt && (btxt.trim().startsWith('{') || btxt.trim().startsWith('[')) && window.OnlyhavenAuthBridge) {
                        window.OnlyhavenAuthBridge.onBookmarksJson(btxt);
                      }
                    })
                    .catch(function() {});
                }
              })
              .catch(function() {});
          } catch (e) {}
        })();
        """.trimIndent()
    }

    SettingsModalBottomSheet(
        title = "OnlyHaven Browser Sign-In",
        subtitle = "Sign in on cum.st. Your session is captured automatically once logged in.",
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("onlyhaven_browser_login_sheet")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.VERIFIED),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = hostLabel,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        pageLoadError = null
                        val destination = if (isCurrentlyOnBookmarks) {
                            OnlyhavenScraper.LOGIN_PAGE_URL
                        } else {
                            OnlyhavenScraper.BOOKMARKS_PAGE_URL
                        }
                        webViewRef?.loadUrl(destination)
                    }
                    .testTag("onlyhaven_browser_jump_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(colors.primaryButtonBg)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isCurrentlyOnBookmarks) "Sign In" else "Bookmarks",
                        color = colors.primaryButtonText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        pageLoadError = null
                        webViewRef?.reload()
                    }
                    .testTag("onlyhaven_browser_reload_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.buttonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.REFRESH),
                        contentDescription = "Reload page",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.buttonContainer)
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        cm.flush()

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        OnlyhavenScraper.sanitizeWebViewUserAgent(settings.userAgentString)?.let { clean ->
                            settings.userAgentString = clean
                        }
                        addJavascriptInterface(
                            OnlyhavenAuthJsBridge(
                                onSessionProbeJson = { sessionJson ->
                                    mainHandler.post {
                                        if (isDisposed) return@post
                                        runCatching { CookieManager.getInstance().flush() }
                                        val saved = OnlyhavenScraper.saveWebViewSession(
                                            url = runCatching { this.url }.getOrNull() ?: currentPageUrl,
                                            userAgent = runCatching { this.settings.userAgentString }.getOrNull(),
                                            sessionProbeJson = sessionJson
                                        )
                                        if (saved && !autoCompleted) {
                                            autoCompleted = true
                                            latestOnVerified()
                                        }
                                    }
                                },
                                onBookmarksPrefetchJson = { bookmarksJson ->
                                    OnlyhavenScraper.cachePrefetchedBookmarksJson(bookmarksJson)
                                }
                            ),
                            "OnlyhavenAuthBridge"
                        )
                        setOnTouchListener { v, _ ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            false
                        }
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                if (isDisposed) return true
                                val nextUrl = request?.url?.toString().orEmpty()
                                if (nextUrl.startsWith("http://") || nextUrl.startsWith("https://")) {
                                    if (request?.isForMainFrame != false) {
                                        currentPageUrl = nextUrl
                                        pageLoadError = null
                                    }
                                    return false
                                }
                                return true
                            }

                            override fun doUpdateVisitedHistory(
                                view: WebView?,
                                url: String?,
                                isReload: Boolean
                            ) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                if (isDisposed || view == null || url.isNullOrBlank() || url == "about:blank") return
                                currentPageUrl = url
                                val loggedInNow = OnlyhavenScraper.saveWebViewSession(
                                    url = url,
                                    userAgent = view.settings.userAgentString
                                )
                                runCatching { view.evaluateJavascript(sessionProbeScript, null) }
                                if (loggedInNow && !autoCompleted && !url.contains("/auth/", ignoreCase = true)) {
                                    autoCompleted = true
                                    latestOnVerified()
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (isDisposed || view == null || url.isNullOrBlank() || url == "about:blank") return
                                hasFirstPageLoaded = true
                                currentPageUrl = url
                                runCatching { CookieManager.getInstance().flush() }
                                val loggedInNow = OnlyhavenScraper.saveWebViewSession(
                                    url = url,
                                    userAgent = view.settings.userAgentString
                                )
                                runCatching { view.evaluateJavascript(sessionProbeScript, null) }
                                if (loggedInNow && !autoCompleted && !url.contains("/auth/", ignoreCase = true)) {
                                    autoCompleted = true
                                    latestOnVerified()
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                if (isDisposed || request?.isForMainFrame != true) return
                                hasFirstPageLoaded = true
                                pageLoadError = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                    ?: "Failed to load sign-in page"
                            }
                        }
                        loadUrl(
                            targetUrl,
                            mapOf("Referer" to "${OnlyhavenScraper.WEB_BASE_URL}/")
                        )
                        webViewRef = this
                    }
                },
                onRelease = { wv ->
                    isDisposed = true
                    mainHandler.removeCallbacksAndMessages(null)
                    runCatching {
                        wv.removeJavascriptInterface("OnlyhavenAuthBridge")
                        wv.stopLoading()
                        wv.webChromeClient = null
                        wv.webViewClient = WebViewClient()
                        wv.setOnTouchListener(null)
                        wv.clearHistory()
                        wv.removeAllViews()
                        wv.destroy()
                    }
                    webViewRef = null
                },
                modifier = Modifier.fillMaxSize()
            )

            if (!hasFirstPageLoaded) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.buttonContainer.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.5.dp
                    )
                }
            } else if (pageLoadError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(colors.cardContainer.copy(alpha = 0.94f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = pageLoadError.orEmpty(),
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SettingsBottomSheetActionRow(
            secondaryLabel = "Cancel",
            onSecondaryClick = onDismissRequest,
            primaryLabel = "Done · Save Session",
            onPrimaryClick = {
                val wv = webViewRef
                runCatching { CookieManager.getInstance().flush() }
                OnlyhavenScraper.saveWebViewSession(
                    url = runCatching { wv?.url }.getOrNull() ?: currentPageUrl,
                    userAgent = runCatching { wv?.settings?.userAgentString }.getOrNull()
                )
                onVerified()
            },
            useAccentPrimary = true,
            secondaryTestTag = "onlyhaven_browser_cancel_button",
            primaryTestTag = "onlyhaven_browser_done_button",
            colors = colors
        )
    }
}

/**
 * Browser-like bookmarking sheet for OnlyHaven creators & posts styled in our app's M3 design language.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenBookmarkBottomSheet(
    creator: OnlyhavenCreator,
    isCreatorBookmarked: Boolean,
    onSetCreatorBookmarked: (Boolean) -> Unit,
    accountSession: OnlyhavenAccountSession,
    onOpenBrowserSignIn: () -> Unit,
    onDismissRequest: () -> Unit,
    postMedia: OnlyhavenMediaItem? = null,
    isPostBookmarked: Boolean = false,
    onSetPostBookmarked: ((Boolean) -> Unit)? = null,
    onOpenCreatorProfile: (() -> Unit)? = null,
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val creatorLabel = remember(creator) {
        creator.displayName.ifBlank { creator.name }.ifBlank { creator.id }
    }
    val serviceLabel = remember(creator.service) {
        creator.service.ifBlank { "onlyfans" }.replaceFirstChar { it.uppercaseChar() }
    }

    SettingsModalBottomSheet(
        title = "Bookmark Options",
        subtitle = "$creatorLabel • $serviceLabel",
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("onlyhaven_bookmark_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Browser sync status strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.fieldContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = appIcon(
                        if (accountSession.isLoggedIn) AppIconRole.VERIFIED else AppIconRole.LANGUAGE_WEB
                    ),
                    contentDescription = null,
                    tint = if (accountSession.isLoggedIn) accent else colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (accountSession.isLoggedIn) {
                            "Synced with OnlyHaven"
                        } else {
                            "Saved to App Library"
                        },
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (accountSession.isLoggedIn) {
                            "Account: ${accountSession.username.ifBlank { "Member" }} (cum.st)"
                        } else {
                            "Sign in via Browser to sync bookmarks with cum.st"
                        },
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!accountSession.isLoggedIn) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                onDismissRequest()
                                onOpenBrowserSignIn()
                            }
                            .testTag("onlyhaven_bookmark_signin_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .background(colors.primaryButtonBg)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Sign In",
                                color = colors.primaryButtonText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            GroupedCard(colors = colors) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { onSetCreatorBookmarked(!isCreatorBookmarked) }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("onlyhaven_bookmark_creator_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.HEART, isActive = isCreatorBookmarked),
                            contentDescription = null,
                            tint = if (isCreatorBookmarked) accent else colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Bookmark Creator",
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (accountSession.isLoggedIn) {
                                    "Save $creatorLabel locally & to cum.st"
                                } else {
                                    "Save $creatorLabel to Saved Creators"
                                },
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Switch(
                        checked = isCreatorBookmarked,
                        onCheckedChange = { onSetCreatorBookmarked(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = accent
                        )
                    )
                }

                if (postMedia != null && onSetPostBookmarked != null) {
                    SettingsDivider(colors = colors)
                    val attCount = postMedia.totalAttachmentsCount
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable { onSetPostBookmarked(!isPostBookmarked) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("onlyhaven_bookmark_post_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.BOOKMARK, isActive = isPostBookmarked),
                                contentDescription = null,
                                tint = if (isPostBookmarked) accent else colors.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Bookmark This Post",
                                    color = colors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (attCount > 1) {
                                        "$attCount attachments • Synced when signed in"
                                    } else {
                                        "Save media item to Saved tab"
                                    },
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Switch(
                            checked = isPostBookmarked,
                            onCheckedChange = { onSetPostBookmarked(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = accent
                            )
                        )
                    }
                }

                if (onOpenCreatorProfile != null) {
                    SettingsDivider(colors = colors)
                    SettingsBottomSheetOptionRow(
                        title = "Open Creator Profile",
                        subtitle = "Browse all posts & media by $creatorLabel",
                        iconRole = AppIconRole.ACTOR,
                        showChevron = true,
                        colors = colors,
                        onClick = {
                            onDismissRequest()
                            onOpenCreatorProfile()
                        },
                        modifier = Modifier.testTag("onlyhaven_bookmark_open_creator")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = onDismissRequest,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("onlyhaven_bookmark_done_button")
        ) {
            Text(
                text = "Done",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
