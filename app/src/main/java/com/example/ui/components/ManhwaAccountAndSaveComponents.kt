package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.ManhwaBookmarkStatus
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.privacyImageBlur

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
 * Bookmarking sheet for Manhwa series styled in our app's M3 design system.
 * Supports reading status selection and removal, with automatic Supabase sync.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaBookmarkBottomSheet(
    item: ManhwaMediaItem,
    isCurrentlySaved: Boolean,
    initialStatus: ManhwaBookmarkStatus,
    onSaveBookmark: (ManhwaBookmarkStatus) -> Unit,
    onRemoveBookmark: () -> Unit,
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
