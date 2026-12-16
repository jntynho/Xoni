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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.ManhwaAccountSession
import com.example.network.ManhwaAccountUiState
import com.example.network.ManhwaBookmarkStatus
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import org.json.JSONObject

private class ManhwaAuthJsBridge(
    private val onProbeResult: (username: String, userId: String, isLoggedIn: Boolean) -> Unit
) {
    @JavascriptInterface
    fun onAuthState(rawJson: String?) {
        if (rawJson.isNullOrBlank()) return
        runCatching { CookieManager.getInstance().flush() }
        runCatching {
            val obj = JSONObject(rawJson)
            val username = obj.optString("username", "").trim()
            val userId = obj.optString("userId", "").trim()
            val loggedIn = obj.optBoolean("loggedIn", false)
            onProbeResult(username, userId, loggedIn)
        }
    }
}

private fun ManhwaBookmarkStatus.subtitleText(): String = when (this) {
    ManhwaBookmarkStatus.READING -> "Currently reading & tracking chapters"
    ManhwaBookmarkStatus.PLAN_TO_READ -> "Saved to read later"
    ManhwaBookmarkStatus.COMPLETED -> "Finished reading all chapters"
    ManhwaBookmarkStatus.ON_HOLD -> "Paused for now"
    ManhwaBookmarkStatus.DROPPED -> "Stopped following updates"
    ManhwaBookmarkStatus.ALL -> "Show every saved Manhwa"
}

private fun ManhwaBookmarkStatus.dotColor(accent: Color): Color = when (this) {
    ManhwaBookmarkStatus.READING -> accent
    ManhwaBookmarkStatus.PLAN_TO_READ -> Color(0xFF4A90E2)
    ManhwaBookmarkStatus.COMPLETED -> Color(0xFF34C759)
    ManhwaBookmarkStatus.ON_HOLD -> Color(0xFFFF9F0A)
    ManhwaBookmarkStatus.DROPPED -> Color(0xFFFF453A)
    ManhwaBookmarkStatus.ALL -> accent
}

/**
 * Flat matte monochrome ManhwaRead Account card matching our app's M3 Account design system.
 * Exclusively uses Browser Sign-In.
 */
@Composable
fun ManhwaAccountSectionCard(
    session: ManhwaAccountSession,
    uiState: ManhwaAccountUiState,
    isSupabaseAuthenticated: Boolean,
    onOpenBrowserSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onClearStatus: () -> Unit,
    modifier: Modifier = Modifier,
    isSyncingBookmarks: Boolean = false,
    onRefreshBookmarks: (() -> Unit)? = null,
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
            SettingsSectionHeader(text = "ManhwaRead Account")
        }

        if (session.isLoggedIn) {
            val displayName = session.displayName
                .ifBlank { session.username }
                .ifBlank { "ManhwaRead Member" }
            val initial = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "M"
            val subtitleText = buildString {
                append("manhwaread.com")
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
                modifier = Modifier.testTag("manhwa_account_card")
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

                if (onRefreshBookmarks != null) {
                    SettingsDivider(colors = colors)
                    SettingsRow(
                        title = "Refresh Account Bookmarks",
                        subtitle = if (isSyncingBookmarks) {
                            "Syncing bookmarks from manhwaread.com..."
                        } else {
                            "Fetch & sync your ManhwaRead bookmarks"
                        },
                        iconRole = AppIconRole.REFRESH,
                        onClick = {
                            if (!isSyncingBookmarks) {
                                onClearStatus()
                                onRefreshBookmarks()
                            }
                        },
                        modifier = Modifier.testTag("manhwa_account_refresh_button")
                    )
                }

                SettingsDivider(colors = colors)
                SettingsRow(
                    title = "Sign Out",
                    subtitle = if (isSupabaseAuthenticated) {
                        "Clear local & saved Supabase ManhwaRead session"
                    } else {
                        "Sign out from manhwaread.com on this device"
                    },
                    iconRole = AppIconRole.EXTERNAL_PLAYER,
                    danger = true,
                    onClick = { showSignOutConfirm = true },
                    modifier = Modifier.testTag("manhwa_account_signout_button")
                )
            }
        } else {
            GroupedCard(
                colors = colors,
                modifier = Modifier.testTag("manhwa_account_card")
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
                        text = "Sign in through the in-app browser to sync your ManhwaRead bookmarks.",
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
                                text = "manhwaread.com",
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Opens manhwaread.com directly so you can solve Cloudflare checks and log in. Your WordPress session is captured automatically when login completes.",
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
                            .testTag("manhwa_account_browser_signin_button"),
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
            label = "manhwa_account_status"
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
                    modifier = Modifier.testTag("manhwa_account_status_text")
                )
            }
        }
    }

    if (showSignOutConfirm) {
        SettingsConfirmBottomSheet(
            title = "Sign out of ManhwaRead?",
            message = "Your local bookmarks stay saved on this device. Signing out clears this device's active login cookies for manhwaread.com.",
            confirmLabel = "Sign Out",
            isDanger = true,
            iconRole = AppIconRole.EXTERNAL_PLAYER,
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onDismissRequest = { showSignOutConfirm = false },
            confirmTestTag = "manhwa_account_signout_confirm_button",
            cancelTestTag = "manhwa_account_signout_cancel_button",
            colors = colors
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaAccountBottomSheet(
    session: ManhwaAccountSession,
    uiState: ManhwaAccountUiState,
    isSupabaseAuthenticated: Boolean,
    isSyncingBookmarks: Boolean,
    onOpenBrowserSignIn: () -> Unit,
    onRefreshBookmarks: () -> Unit,
    onSignOut: () -> Unit,
    onClearStatus: () -> Unit,
    onDismissRequest: () -> Unit,
    colors: SettingsColors = rememberSettingsColors()
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    SettingsModalBottomSheet(
        title = "ManhwaRead Account",
        subtitle = if (session.isLoggedIn) {
            "Signed in as ${session.displayName.ifBlank { session.username }.ifBlank { "Member" }}"
        } else {
            "manhwaread.com • Browser Sign-In"
        },
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("manhwa_account_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
        ) {
            ManhwaAccountSectionCard(
                session = session,
                uiState = uiState,
                isSupabaseAuthenticated = isSupabaseAuthenticated,
                onOpenBrowserSignIn = onOpenBrowserSignIn,
                onSignOut = onSignOut,
                onClearStatus = onClearStatus,
                isSyncingBookmarks = isSyncingBookmarks,
                onRefreshBookmarks = onRefreshBookmarks,
                showSectionHeader = false,
                colors = colors
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaBrowserLoginSheet(
    targetUrl: String = ManhwaReadScraper.LOGIN_PAGE_URL,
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
            .ifBlank { "manhwaread.com" }
    }
    val isCurrentlyOnLoginPage = remember(currentPageUrl) {
        currentPageUrl.contains("wp-login", ignoreCase = true) ||
            currentPageUrl.contains("/login", ignoreCase = true)
    }

    val probeScript = remember {
        """
        (function() {
          try {
            var nameEl = document.querySelector('#wp-admin-bar-my-account .display-name, .user-profile-name, .user-name, .account-username, .c-user-name, .profile-name');
            var logoutEl = document.querySelector('a[href*="action=logout"], a[href*="wp-login.php?action=logout"]');
            var bodyLoggedIn = !!(document.body && document.body.classList && document.body.classList.contains('logged-in'));
            var domUser = nameEl ? (nameEl.textContent || '').trim() : '';
            var domLogged = !!logoutEl || bodyLoggedIn || (!!domUser && !document.querySelector('form#loginform'));
            if (window.ManhwaAuthBridge && domLogged) {
              window.ManhwaAuthBridge.onAuthState(JSON.stringify({username: domUser, userId: '', loggedIn: true}));
            }
            var nonce = (window.wpApiSettings && window.wpApiSettings.nonce) ? window.wpApiSettings.nonce : '';
            var meUrl = nonce ? '/wp-json/wp/v2/users/me?_wpnonce=' + encodeURIComponent(nonce) : '/wp-json/wp/v2/users/me';
            var headers = nonce ? { 'X-WP-Nonce': nonce, 'Accept': 'application/json' } : { 'Accept': 'application/json' };
            fetch(meUrl, { credentials: 'include', headers: headers })
              .then(function(r) { return r.ok ? r.json() : null; })
              .then(function(u) {
                if (u && (u.id || u.name || u.slug) && window.ManhwaAuthBridge) {
                  window.ManhwaAuthBridge.onAuthState(JSON.stringify({
                    username: (u.name || u.slug || domUser || ''),
                    userId: u.id ? String(u.id) : '',
                    loggedIn: true
                  }));
                }
              })
              .catch(function() {});
          } catch (e) {}
        })();
        """.trimIndent()
    }

    SettingsModalBottomSheet(
        title = "ManhwaRead Browser Sign-In",
        subtitle = "Sign in on manhwaread.com. Your session is captured automatically once logged in.",
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("manhwa_browser_login_sheet")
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
                        val destination = if (isCurrentlyOnLoginPage) {
                            ManhwaReadScraper.BOOKMARKS_PAGE_URL
                        } else {
                            ManhwaReadScraper.LOGIN_PAGE_URL
                        }
                        webViewRef?.loadUrl(destination)
                    }
                    .testTag("manhwa_browser_jump_button"),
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
                        text = if (isCurrentlyOnLoginPage) "Bookmarks" else "Login Page",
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
                    .testTag("manhwa_browser_reload_button"),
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
                        ManhwaReadScraper.sanitizeWebViewUserAgent(settings.userAgentString)?.let { clean ->
                            settings.userAgentString = clean
                        }
                        addJavascriptInterface(
                            ManhwaAuthJsBridge { detectedUser, detectedId, isLoggedIn ->
                                mainHandler.post {
                                    if (isDisposed || !isLoggedIn) return@post
                                    val saved = ManhwaReadScraper.saveAccountWebViewSession(
                                        url = runCatching { this.url }.getOrNull() ?: currentPageUrl,
                                        userAgent = runCatching { this.settings.userAgentString }.getOrNull(),
                                        detectedUsername = detectedUser,
                                        detectedUserId = detectedId,
                                        domConfirmedLoggedIn = true
                                    )
                                    if (saved && !autoCompleted) {
                                        autoCompleted = true
                                        latestOnVerified()
                                    }
                                }
                            },
                            "ManhwaAuthBridge"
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
                                val loggedInNow = ManhwaReadScraper.saveAccountWebViewSession(
                                    url = url,
                                    userAgent = view.settings.userAgentString
                                )
                                if (loggedInNow && !autoCompleted && !url.contains("wp-login", ignoreCase = true)) {
                                    autoCompleted = true
                                    latestOnVerified()
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (isDisposed || view == null || url.isNullOrBlank() || url == "about:blank") return
                                hasFirstPageLoaded = true
                                currentPageUrl = url
                                runCatching { CookieManager.getInstance().flush() }
                                val loggedInNow = ManhwaReadScraper.saveAccountWebViewSession(
                                    url = url,
                                    userAgent = view.settings.userAgentString
                                )
                                runCatching { view.evaluateJavascript(probeScript, null) }
                                if (loggedInNow && !autoCompleted && !url.contains("wp-login", ignoreCase = true)) {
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
                            mapOf("Referer" to "${ManhwaReadScraper.BASE_URL}/")
                        )
                        webViewRef = this
                    }
                },
                onRelease = { wv ->
                    isDisposed = true
                    mainHandler.removeCallbacksAndMessages(null)
                    runCatching {
                        wv.removeJavascriptInterface("ManhwaAuthBridge")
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
                ManhwaReadScraper.saveAccountWebViewSession(
                    url = runCatching { wv?.url }.getOrNull() ?: currentPageUrl,
                    userAgent = runCatching { wv?.settings?.userAgentString }.getOrNull()
                )
                onVerified()
            },
            useAccentPrimary = true,
            secondaryTestTag = "manhwa_browser_cancel_button",
            primaryTestTag = "manhwa_browser_done_button",
            colors = colors
        )
    }
}

/**
 * Browser-like bookmarking sheet for Manhwa series styled in our app's M3 design system.
 * Supports reading status selection, removal, and manhwaread.com account sync status.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaBookmarkBottomSheet(
    item: ManhwaMediaItem,
    isCurrentlySaved: Boolean,
    initialStatus: ManhwaBookmarkStatus,
    accountSession: ManhwaAccountSession,
    onSaveBookmark: (ManhwaBookmarkStatus) -> Unit,
    onRemoveBookmark: () -> Unit,
    onOpenBrowserSignIn: () -> Unit,
    onDismissRequest: () -> Unit,
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val safeInitial = remember(initialStatus) {
        if (initialStatus == ManhwaBookmarkStatus.ALL) ManhwaBookmarkStatus.READING else initialStatus
    }
    var selectedStatus by remember(item.id, item.seriesUrl, safeInitial) {
        mutableStateOf(safeInitial)
    }

    SettingsModalBottomSheet(
        title = if (isCurrentlySaved) "Manage Bookmark" else "Bookmark Series",
        subtitle = item.title,
        leadingAction = if (item.posterUrl.isNotBlank()) {
            {
                val req = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .addHeader("Referer", "${ManhwaReadScraper.BASE_URL}/")
                        .size(200, 300)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = req,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(34.dp)
                        .aspectRatio(0.68f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.buttonContainer)
                        .privacyImageBlur(isBetaTest)
                )
            }
        } else null,
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = colors,
        modifier = Modifier.testTag("manhwa_bookmark_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Sync status card matching M3 flat monochrome cards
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
                            "Synced with ManhwaRead"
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
                            val name = accountSession.displayName.ifBlank { accountSession.username }.ifBlank { "Member" }
                            "Account: $name"
                        } else {
                            "Sign in via Browser to sync with manhwaread.com"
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
                            .testTag("manhwa_bookmark_signin_button"),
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

            SettingsSectionHeader(
                text = "Reading List Status",
                modifier = Modifier.padding(bottom = 0.dp)
            )

            GroupedCard(colors = colors) {
                ManhwaBookmarkStatus.selectableEntries.forEachIndexed { index, status ->
                    if (index > 0) {
                        SettingsDivider(colors = colors)
                    }
                    val isSelected = selectedStatus == status
                    val dotColor = status.dotColor(accent)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(role = Role.RadioButton) {
                                selectedStatus = status
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("manhwa_bookmark_status_${status.apiValue}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                                .border(
                                    width = if (isSelected) 2.dp else 0.dp,
                                    color = if (isSelected) colors.textPrimary else Color.Transparent,
                                    shape = CircleShape
                                )
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = status.displayName,
                                color = colors.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = status.subtitleText(),
                                color = colors.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SettingsRadioIndicator(selected = isSelected, colors = colors)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SettingsBottomSheetActionRow(
            secondaryLabel = if (isCurrentlySaved) "Remove" else "Cancel",
            onSecondaryClick = {
                if (isCurrentlySaved) {
                    onRemoveBookmark()
                }
                onDismissRequest()
            },
            primaryLabel = if (isCurrentlySaved) "Save Changes" else "Save Bookmark",
            onPrimaryClick = {
                onSaveBookmark(selectedStatus)
                onDismissRequest()
            },
            useAccentPrimary = true,
            secondaryTestTag = if (isCurrentlySaved) "manhwa_bookmark_remove_button" else "manhwa_bookmark_cancel_button",
            primaryTestTag = "manhwa_bookmark_save_button",
            colors = colors
        )
    }
}
