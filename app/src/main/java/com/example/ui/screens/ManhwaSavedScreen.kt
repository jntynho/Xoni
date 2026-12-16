package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.ManhwaBookmarkStatus
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.ManhwaAccountBottomSheet
import com.example.ui.components.ManhwaBookmarkBottomSheet
import com.example.ui.components.ManhwaBrowserLoginSheet
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.handleScreenBack
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch

enum class ManhwaSavedSortOption(
    val label: String,
    val iconRole: AppIconRole
) {
    RECENTLY_SAVED("Recently Saved", AppIconRole.BOOKMARK),
    OLDEST_SAVED("Oldest Saved", AppIconRole.HISTORY),
    TITLE_AZ("Title (A - Z)", AppIconRole.SORT),
    TITLE_ZA("Title (Z - A)", AppIconRole.SORT)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaSavedScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val savedItems by viewModel.savedManhwaItems.collectAsStateWithLifecycle()
    val currentSort by viewModel.manhwaSavedSortOption.collectAsStateWithLifecycle()
    val selectedStatusFilter by viewModel.manhwaSavedStatusFilter.collectAsStateWithLifecycle()
    val manhwaAccountSession by viewModel.manhwaAccountSession.collectAsStateWithLifecycle()
    val manhwaAccountUiState by viewModel.manhwaAccountUiState.collectAsStateWithLifecycle()
    val isManhwaAccountSyncing by viewModel.isManhwaAccountSyncing.collectAsStateWithLifecycle()
    val supabaseSyncState by viewModel.supabaseSyncState.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var onlySyncedFilter by rememberSaveable { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showAccountSheet by rememberSaveable { mutableStateOf(false) }
    var showBrowserLoginSheet by rememberSaveable { mutableStateOf(false) }
    var quickActionItem by remember { mutableStateOf<ManhwaMediaItem?>(null) }
    var bookmarkTargetItem by remember { mutableStateOf<ManhwaMediaItem?>(null) }

    var hasAutoSyncedOnEnter by remember { mutableStateOf(false) }
    LaunchedEffect(manhwaAccountSession.isLoggedIn) {
        if (manhwaAccountSession.isLoggedIn && !hasAutoSyncedOnEnter && !isManhwaAccountSyncing) {
            hasAutoSyncedOnEnter = true
            viewModel.refreshManhwaAccountBookmarks(silent = true)
        }
    }

    val statusCounts = remember(savedItems) {
        ManhwaBookmarkStatus.selectableEntries.associateWith { target ->
            savedItems.count { ManhwaBookmarkStatus.fromApiValue(it.bookmarkStatus) == target }
        }
    }
    val syncedCount = remember(savedItems) {
        savedItems.count { it.syncedToAccount }
    }

    val filteredItems = remember(savedItems, searchQuery, currentSort, selectedStatusFilter, onlySyncedFilter) {
        val syncedFiltered = if (onlySyncedFilter) {
            savedItems.filter { it.syncedToAccount }
        } else {
            savedItems
        }
        val statusFiltered = if (selectedStatusFilter == ManhwaBookmarkStatus.ALL) {
            syncedFiltered
        } else {
            syncedFiltered.filter {
                ManhwaBookmarkStatus.fromApiValue(it.bookmarkStatus) == selectedStatusFilter
            }
        }
        val q = searchQuery.trim().lowercase()
        val searched = if (q.isEmpty()) {
            statusFiltered
        } else {
            statusFiltered.filter { it.title.lowercase().contains(q) }
        }
        when (currentSort) {
            ManhwaSavedSortOption.RECENTLY_SAVED -> searched.sortedByDescending { it.savedAt }
            ManhwaSavedSortOption.OLDEST_SAVED -> searched.sortedBy { it.savedAt }
            ManhwaSavedSortOption.TITLE_AZ -> searched.sortedBy { it.title.lowercase() }
            ManhwaSavedSortOption.TITLE_ZA -> searched.sortedByDescending { it.title.lowercase() }
        }
    }

    val headerSubtitle = remember(savedItems.size, currentSort, selectedStatusFilter) {
        val countLabel = "${savedItems.size} series"
        when {
            selectedStatusFilter != ManhwaBookmarkStatus.ALL ->
                "${selectedStatusFilter.displayName} • $countLabel"
            currentSort != ManhwaSavedSortOption.RECENTLY_SAVED ->
                "${currentSort.label} • $countLabel"
            else -> countLabel
        }
    }

    val scrollKey = remember(currentSort, selectedStatusFilter) {
        "manhwa_saved_grid_${currentSort.name}_${selectedStatusFilter.name}"
    }
    val gridState = rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = filteredItems.size,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = "${currentSort.name}_${selectedStatusFilter.name}"
    )

    val showScrollToTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 2 ||
                (gridState.firstVisibleItemIndex > 0 && gridState.firstVisibleItemScrollOffset > 80)
        }
    }

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    SafeScreenBackHandler {
        when {
            bookmarkTargetItem != null -> bookmarkTargetItem = null
            quickActionItem != null -> quickActionItem = null
            showBrowserLoginSheet -> showBrowserLoginSheet = false
            showAccountSheet -> showAccountSheet = false
            showSortSheet -> showSortSheet = false
            else -> handleScreenBack(
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onClearSearch = { searchQuery = "" },
                onCollapseSearch = {
                    isSearchExpanded = false
                    focusManager.clearFocus()
                },
                clearSearchOnHeaderBack = false,
                onExitScreen = onBack
            )
        }
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("manhwa_saved_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            KanimeSettingsTopBar(
                title = "Saved Manhwa",
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != ManhwaSavedSortOption.RECENTLY_SAVED,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onBack = {
                    handleScreenBack(
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = searchQuery,
                        onClearSearch = { searchQuery = "" },
                        onCollapseSearch = {
                            isSearchExpanded = false
                            focusManager.clearFocus()
                        },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                onOpenSort = { showSortSheet = true },
                onToggleSearch = {
                    if (isSearchExpanded) {
                        isSearchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus()
                    } else {
                        isSearchExpanded = true
                    }
                },
                searchPlaceholder = "Search saved Manhwa...",
                sortButtonTestTag = "manhwa_saved_sort_button",
                searchButtonTestTag = "manhwa_saved_search_button",
                searchInputTestTag = "manhwa_saved_search_input",
                clearSearchTestTag = "manhwa_saved_search_clear",
                colors = settingsColors,
                accent = accent
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            // Browser Sign-In Account chip & Reading Status Filter Pills
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manhwa_saved_filter_row"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "manhwa_saved_account_chip") {
                    val loggedIn = manhwaAccountSession.isLoggedIn
                    val accountLabel = if (loggedIn) {
                        manhwaAccountSession.displayName
                            .ifBlank { manhwaAccountSession.username }
                            .ifBlank { "Account" }
                    } else {
                        "Browser Sign-In"
                    }
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(if (loggedIn) accent else settingsColors.buttonContainer)
                            .clickable(role = Role.Button) { showAccountSheet = true }
                            .padding(horizontal = 12.dp)
                            .testTag("manhwa_saved_account_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(
                                if (loggedIn) AppIconRole.VERIFIED else AppIconRole.LANGUAGE_WEB
                            ),
                            contentDescription = "ManhwaRead Account",
                            tint = if (loggedIn) Color.White else settingsColors.textPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = accountLabel,
                            color = if (loggedIn) Color.White else settingsColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                if (manhwaAccountSession.isLoggedIn) {
                    item(key = "manhwa_saved_sync_now_chip") {
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(settingsColors.buttonContainer)
                                .clickable(role = Role.Button) {
                                    if (!isManhwaAccountSyncing) {
                                        viewModel.refreshManhwaAccountBookmarks(silent = false)
                                    }
                                }
                                .padding(horizontal = 12.dp)
                                .testTag("manhwa_saved_sync_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isManhwaAccountSyncing) {
                                CircularProgressIndicator(
                                    color = accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(13.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.REFRESH),
                                    contentDescription = "Sync ManhwaRead bookmarks",
                                    tint = settingsColors.textPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = "Sync",
                                color = settingsColors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (syncedCount > 0) {
                    item(key = "manhwa_saved_synced_filter") {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(if (onlySyncedFilter) settingsColors.primaryButtonBg else settingsColors.buttonContainer)
                                .clickable(role = Role.Button) {
                                    onlySyncedFilter = !onlySyncedFilter
                                }
                                .padding(horizontal = 12.dp)
                                .testTag("manhwa_saved_synced_pill"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Synced ($syncedCount)",
                                color = if (onlySyncedFilter) settingsColors.primaryButtonText else settingsColors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (onlySyncedFilter) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                items(
                    items = ManhwaBookmarkStatus.entries,
                    key = { it.name }
                ) { status ->
                    val selected = !onlySyncedFilter && selectedStatusFilter == status
                    val count = if (status == ManhwaBookmarkStatus.ALL) {
                        savedItems.size
                    } else {
                        statusCounts[status] ?: 0
                    }
                    val pillText = if (count > 0) "${status.displayName} ($count)" else status.displayName
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(if (selected) settingsColors.primaryButtonBg else settingsColors.buttonContainer)
                            .clickable(role = Role.Button) {
                                onlySyncedFilter = false
                                viewModel.manhwaSavedStatusFilter.value = status
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("manhwa_saved_status_${status.apiValue}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pillText,
                            color = if (selected) settingsColors.primaryButtonText else settingsColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            val manhwaSyncBanner = manhwaAccountUiState.errorMessage ?: manhwaAccountUiState.statusMessage
            if (!manhwaSyncBanner.isNullOrBlank()) {
                val isErr = !manhwaAccountUiState.errorMessage.isNullOrBlank()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(settingsColors.fieldContainer)
                        .clickable(role = Role.Button) {
                            if (isErr && !manhwaAccountSession.isLoggedIn) {
                                showBrowserLoginSheet = true
                            } else {
                                viewModel.clearManhwaAccountStatus()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("manhwa_saved_sync_banner"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = manhwaSyncBanner,
                        color = if (isErr) settingsColors.danger else settingsColors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val pullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                state = pullRefreshState,
                isRefreshing = isManhwaAccountSyncing,
                onRefresh = {
                    if (manhwaAccountSession.isLoggedIn) {
                        viewModel.refreshManhwaAccountBookmarks(silent = false)
                    } else {
                        showAccountSheet = true
                    }
                },
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = isManhwaAccountSyncing,
                        containerColor = settingsColors.cardContainer,
                        color = accent,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = when {
                        maxWidth >= 720.dp -> 5
                        maxWidth >= 520.dp -> 4
                        else -> 3
                    }

                    if (filteredItems.isEmpty()) {
                        DirectoryEmptyStateCard(
                            icon = appIcon(AppIconRole.BOOKMARK),
                            title = when {
                                searchQuery.isNotBlank() -> "No matches for \"$searchQuery\""
                                selectedStatusFilter != ManhwaBookmarkStatus.ALL ->
                                    "No ${selectedStatusFilter.displayName} series"
                                else -> "No saved Manhwa yet"
                            },
                            subtitle = when {
                                searchQuery.isNotBlank() ->
                                    "Try searching with a different Manhwa title."
                                selectedStatusFilter != ManhwaBookmarkStatus.ALL ->
                                    "Switch status pills above or assign a series to ${selectedStatusFilter.displayName}."
                                else ->
                                    "Tap the bookmark icon on any Manhwa series page or long-press a poster card to save and sync it."
                            },
                            actionLabel = when {
                                searchQuery.isNotBlank() -> "Clear Search"
                                selectedStatusFilter != ManhwaBookmarkStatus.ALL -> "Show All"
                                else -> null
                            },
                            onActionClick = when {
                                searchQuery.isNotBlank() -> { { searchQuery = "" } }
                                selectedStatusFilter != ManhwaBookmarkStatus.ALL -> {
                                    { viewModel.manhwaSavedStatusFilter.value = ManhwaBookmarkStatus.ALL }
                                }
                                else -> null
                            },
                            actionTestTag = when {
                                searchQuery.isNotBlank() -> "manhwa_saved_clear_search_button"
                                selectedStatusFilter != ManhwaBookmarkStatus.ALL -> "manhwa_saved_show_all_button"
                                else -> null
                            },
                            colors = settingsColors,
                            modifier = Modifier.testTag("manhwa_saved_empty_card")
                        )
                    } else {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(columns),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 6.dp,
                                bottom = 96.dp + navBottomPadding
                            ),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .manhwaElasticOverscroll(
                                    scrollableState = gridState,
                                    isHorizontal = false,
                                    allowStartStretch = true,
                                    allowEndStretch = true
                                )
                                .testTag("manhwa_saved_grid")
                        ) {
                            item(
                                key = "manhwa_saved_section_header_${currentSort.name}_${selectedStatusFilter.name}",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                val headerPrefix = if (selectedStatusFilter == ManhwaBookmarkStatus.ALL) {
                                    currentSort.label
                                } else {
                                    selectedStatusFilter.displayName
                                }
                                SettingsSectionHeader(
                                    text = "$headerPrefix (${filteredItems.size})"
                                )
                            }

                            itemsIndexed(
                                items = filteredItems,
                                key = { _, it -> ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }
                            ) { idx, savedItem ->
                                val seriesKey = remember(savedItem) {
                                    ManhwaReadScraper.normalizeSeriesKey(savedItem.id, savedItem.title, savedItem.seriesUrl)
                                }
                                val mediaItem = remember(savedItem) { savedItem.toMediaItem() }
                                ManhwaCleanPosterCard(
                                    item = mediaItem,
                                    isSaved = true,
                                    cardIndex = idx,
                                    seriesKey = seriesKey,
                                    onClick = { viewModel.openManhwaSeries(mediaItem) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        quickActionItem = mediaItem
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(
                                            fadeInSpec = AppMotion.DefaultFloatSpec,
                                            fadeOutSpec = AppMotion.DefaultFloatSpec,
                                            placementSpec = AppMotion.DefaultIntOffsetSpec
                                        )
                                )
                            }
                        }
                    }

                    ScrollToTopButton(
                        visible = showScrollToTop,
                        onClick = {
                            coroutineScope.launch {
                                gridState.scrollToTopAndReset(scrollKey, viewModel)
                            }
                        },
                        bottomPadding = 20.dp + navBottomPadding,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            }
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SettingsModalBottomSheet(
            title = "Sort Saved Manhwa",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            trailingAction = if (currentSort != ManhwaSavedSortOption.RECENTLY_SAVED) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                viewModel.manhwaSavedSortOption.value = ManhwaSavedSortOption.RECENTLY_SAVED
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("manhwa_saved_sort_reset_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Reset",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accent
                        )
                    }
                }
            } else {
                null
            },
            modifier = Modifier.testTag("manhwa_saved_sort_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    ManhwaSavedSortOption.entries.forEachIndexed { index, option ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        SettingsBottomSheetOptionRow(
                            title = option.label,
                            iconRole = option.iconRole,
                            selected = currentSort == option,
                            colors = settingsColors,
                            modifier = Modifier.testTag("manhwa_saved_sort_option_${option.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                viewModel.manhwaSavedSortOption.value = option
                            }
                        )
                    }
                }
            }
        }
    }

    quickActionItem?.let { targetItem ->
        val currentStatus = remember(targetItem, savedItems) {
            viewModel.getManhwaBookmarkStatus(targetItem)
        }
        ManhwaItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = true,
            bookmarkStatus = currentStatus,
            onOpenSeries = {
                quickActionItem = null
                viewModel.openManhwaSeries(targetItem)
            },
            onManageBookmark = {
                quickActionItem = null
                bookmarkTargetItem = targetItem
            },
            onToggleSave = {
                viewModel.removeManhwaFromSaved(targetItem)
                quickActionItem = null
                Toast.makeText(context, "Removed from Saved", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }

    bookmarkTargetItem?.let { targetItem ->
        val isSaved = remember(targetItem, savedItems) { viewModel.isManhwaSaved(targetItem) }
        val currentStatus = remember(targetItem, savedItems) {
            viewModel.getManhwaBookmarkStatus(targetItem)
        }
        ManhwaBookmarkBottomSheet(
            item = targetItem,
            isCurrentlySaved = isSaved,
            initialStatus = currentStatus,
            accountSession = manhwaAccountSession,
            onSaveBookmark = { status ->
                viewModel.saveManhwaBookmark(targetItem, status)
                Toast.makeText(
                    context,
                    "Saved as ${status.displayName}",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onRemoveBookmark = {
                viewModel.removeManhwaFromSaved(targetItem)
                Toast.makeText(context, "Removed from Saved", Toast.LENGTH_SHORT).show()
            },
            onOpenBrowserSignIn = { showBrowserLoginSheet = true },
            onDismissRequest = { bookmarkTargetItem = null },
            colors = settingsColors
        )
    }

    if (showAccountSheet) {
        ManhwaAccountBottomSheet(
            session = manhwaAccountSession,
            uiState = manhwaAccountUiState,
            isSupabaseAuthenticated = supabaseSyncState.isAuthenticated,
            isSyncingBookmarks = isManhwaAccountSyncing,
            onOpenBrowserSignIn = {
                showAccountSheet = false
                showBrowserLoginSheet = true
            },
            onRefreshBookmarks = { viewModel.refreshManhwaAccountBookmarks() },
            onSignOut = { viewModel.signOutManhwaAccount() },
            onClearStatus = { viewModel.clearManhwaAccountStatus() },
            onDismissRequest = { showAccountSheet = false },
            colors = settingsColors
        )
    }

    if (showBrowserLoginSheet) {
        ManhwaBrowserLoginSheet(
            onVerified = {
                showBrowserLoginSheet = false
                viewModel.onManhwaBrowserLoginVerified()
            },
            onDismissRequest = { showBrowserLoginSheet = false },
            colors = settingsColors
        )
    }
}

