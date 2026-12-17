package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

/**
 * Bookmarking sheet for OnlyHaven creators & posts styled in our app's M3 design language.
 * Bookmarks are stored in the app library and synced automatically via Supabase.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenBookmarkBottomSheet(
    creator: OnlyhavenCreator,
    isCreatorBookmarked: Boolean,
    onSetCreatorBookmarked: (Boolean) -> Unit,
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
                                text = "Save $creatorLabel to Saved Creators",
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
                                        "$attCount attachments"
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
