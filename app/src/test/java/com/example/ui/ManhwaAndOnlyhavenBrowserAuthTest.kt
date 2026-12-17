package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.VaultSnapshotStore
import com.example.downloads.ManhwaDownloadManager
import com.example.network.ManhwaBookmarkStatus
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSavedItem
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.network.OnlyhavenScraper
import com.example.ui.components.ManhwaBookmarkBottomSheet
import com.example.ui.components.OnlyhavenBookmarkBottomSheet
import com.example.ui.screens.ManhwaSavedScreen
import com.example.ui.screens.SavedCreatorsScreen
import com.example.ui.theme.GVJVaultTheme
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManhwaAndOnlyhavenBrowserAuthTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        app.getSharedPreferences("manhwa_saved_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("manhwa_downloads_manifest_v1", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ManhwaDownloadManager.clearAll(app)
        ManhwaReadScraper.clearCaches()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun manhwaAndOnlyhavenBackupCodec_roundTripsAndIgnoresLegacySyncFlag() {
        assertEquals(ManhwaBookmarkStatus.PLAN_TO_READ, ManhwaBookmarkStatus.fromApiValue("plan_to_read"))
        assertEquals(ManhwaBookmarkStatus.READING, ManhwaBookmarkStatus.fromApiValue("unknown_status"))

        val savedItem = ManhwaSavedItem(
            id = "solo_leveling",
            title = "Solo Leveling",
            posterUrl = "https://manhwaread.com/solo.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/solo-leveling/",
            latestChapter = "Chapter 200",
            bookmarkStatus = ManhwaBookmarkStatus.COMPLETED.apiValue
        )
        val creator = OnlyhavenCreator(
            id = "creator_1",
            name = "luna_star",
            displayName = "Luna Star",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/creator_1",
            avatarUrl = "https://img.cum.st/creator/onlyfans/creator_1/avatar.webp",
            headerUrl = "",
            postCount = 42
        )
        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedOnlyhavenCreators = listOf(creator),
            savedManhwaItems = listOf(savedItem)
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(1, decoded.savedManhwaItems.size)
        assertEquals(ManhwaBookmarkStatus.COMPLETED.apiValue, decoded.savedManhwaItems.first().bookmarkStatus)
        assertEquals(1, decoded.savedOnlyhavenCreators.size)
        assertEquals("luna_star", decoded.savedOnlyhavenCreators.first().name)

        val legacyJsonWithSyncFlag = """
            {
              "v": 4,
              "ms": [
                {
                  "i": "solo_leveling",
                  "t": "Solo Leveling",
                  "u": "https://manhwaread.com/manhwa/solo-leveling/",
                  "lc": "Chapter 200",
                  "bs": "on_hold",
                  "sr": true
                }
              ]
            }
        """.trimIndent()
        val legacyDecoded = CloudBackupCodec.decode(legacyJsonWithSyncFlag).getOrThrow()
        assertEquals(1, legacyDecoded.savedManhwaItems.size)
        assertEquals("Solo Leveling", legacyDecoded.savedManhwaItems.first().title)
        assertEquals(ManhwaBookmarkStatus.ON_HOLD.apiValue, legacyDecoded.savedManhwaItems.first().bookmarkStatus)
    }

    @Test
    fun smartMergeBackup_upgradesOnlyhavenNumericStubsAndPreservesManhwaStatus() {
        val localStubCreator = OnlyhavenCreator(
            id = "14390176",
            name = "14390176",
            displayName = "14390176",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/14390176",
            avatarUrl = "",
            headerUrl = "",
            savedAt = 2000L
        )
        val remoteRichCreator = OnlyhavenCreator(
            id = "14390176",
            name = "karelyruizoficial",
            displayName = "Karely Ruiz",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/14390176",
            avatarUrl = "https://img.cum.st/creator/onlyfans/14390176/avatar.webp",
            headerUrl = "",
            postCount = 120,
            savedAt = 5000L
        )
        val localStubPost = OnlyhavenSavedPost(
            id = "onlyfans_1631337347",
            mediaItem = OnlyhavenMediaItem(
                id = "1631337347",
                sha256 = "",
                kind = "post",
                mimeType = "",
                originalFilename = "",
                width = 0,
                height = 0,
                durationMs = null,
                thumbnailUrl = "",
                originalUrl = "",
                postId = "1631337347"
            ),
            creatorId = "14390176",
            creatorName = "14390176",
            creatorDisplayName = "",
            creatorService = "onlyfans",
            creatorAvatarUrl = "",
            savedAt = 2500L
        )
        val remoteRichPost = OnlyhavenSavedPost(
            id = "onlyfans_1631337347",
            mediaItem = OnlyhavenMediaItem(
                id = "1631337347",
                sha256 = "abc123def456",
                kind = "image",
                mimeType = "image/jpeg",
                originalFilename = "beach.jpg",
                width = 1080,
                height = 1350,
                durationMs = null,
                thumbnailUrl = "https://img.cum.st/thumb/abc123def456.webp",
                originalUrl = "https://img.cum.st/orig/abc123def456.jpg",
                postCaption = "Beach day",
                postId = "1631337347"
            ),
            creatorId = "14390176",
            creatorName = "karelyruizoficial",
            creatorDisplayName = "Karely Ruiz",
            creatorService = "onlyfans",
            creatorAvatarUrl = "https://img.cum.st/creator/onlyfans/14390176/avatar.webp",
            savedAt = 9000L
        )
        val localManhwa = ManhwaSavedItem(
            id = "solo_leveling",
            title = "Solo Leveling",
            posterUrl = "",
            seriesUrl = "https://manhwaread.com/manhwa/solo-leveling/",
            bookmarkStatus = ""
        )
        val remoteManhwa = ManhwaSavedItem(
            id = "solo_leveling",
            title = "Solo Leveling",
            posterUrl = "https://manhwaread.com/solo.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/solo-leveling/",
            bookmarkStatus = ManhwaBookmarkStatus.COMPLETED.apiValue
        )

        val local = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedOnlyhavenCreators = listOf(localStubCreator),
            savedOnlyhavenPosts = listOf(localStubPost),
            savedManhwaItems = listOf(localManhwa)
        )
        val remote = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedOnlyhavenCreators = listOf(remoteRichCreator),
            savedOnlyhavenPosts = listOf(remoteRichPost),
            savedManhwaItems = listOf(remoteManhwa)
        )

        val merged = CloudSyncSafetyEngine.smartMergeBackup(
            local = local,
            remote = remote,
            preferCloudSettingsWhenLocalUnchanged = false
        ).mergedData

        assertEquals(1, merged.savedOnlyhavenCreators.size)
        val mergedCreator = merged.savedOnlyhavenCreators.first()
        assertEquals("karelyruizoficial", mergedCreator.name)
        assertEquals("Karely Ruiz", mergedCreator.displayName)
        assertEquals(2000L, mergedCreator.savedAt)

        assertEquals(1, merged.savedOnlyhavenPosts.size)
        val mergedPost = merged.savedOnlyhavenPosts.first()
        assertEquals("karelyruizoficial", mergedPost.creatorName)
        assertEquals("image", mergedPost.mediaItem.kind)
        assertEquals("Beach day", mergedPost.mediaItem.postCaption)
        assertEquals(2500L, mergedPost.savedAt)

        assertEquals(1, merged.savedManhwaItems.size)
        assertEquals(ManhwaBookmarkStatus.COMPLETED.apiValue, merged.savedManhwaItems.first().bookmarkStatus)
    }

    @Test
    fun manhwaBookmarkSheet_selectsStatusWithoutThirdPartySignInCta() {
        var savedStatus: ManhwaBookmarkStatus? = null
        val item = ManhwaMediaItem(
            id = "tower_god",
            title = "Tower of God",
            posterUrl = "",
            seriesUrl = "https://manhwaread.com/manhwa/tower-of-god/",
            latestChapter = "Chapter 620"
        )

        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaBookmarkBottomSheet(
                    item = item,
                    isCurrentlySaved = false,
                    initialStatus = ManhwaBookmarkStatus.READING,
                    onSaveBookmark = { savedStatus = it },
                    onRemoveBookmark = {},
                    onDismissRequest = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("manhwa_bookmark_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_bookmark_signin_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("manhwa_bookmark_status_plan_to_read").performClick()
        composeTestRule.onNodeWithTag("manhwa_bookmark_save_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ManhwaBookmarkStatus.PLAN_TO_READ, savedStatus)
    }

    @Test
    fun onlyhavenBookmarkSheet_togglesCreatorAndPostWithoutThirdPartySignInCta() {
        var creatorSaved = false
        var postSaved = false
        val creator = OnlyhavenCreator(
            id = "creator_42",
            name = "amber_sky",
            displayName = "Amber Sky",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/creator_42",
            avatarUrl = "",
            headerUrl = ""
        )
        val post = OnlyhavenMediaItem(
            id = "post_77",
            sha256 = "abc123",
            kind = "image",
            mimeType = "image/jpeg",
            originalFilename = "photo.jpg",
            width = 1000,
            height = 1200,
            durationMs = null,
            thumbnailUrl = "",
            originalUrl = "",
            postId = "post_77"
        )

        composeTestRule.setContent {
            GVJVaultTheme {
                OnlyhavenBookmarkBottomSheet(
                    creator = creator,
                    isCreatorBookmarked = false,
                    onSetCreatorBookmarked = { creatorSaved = it },
                    onDismissRequest = {},
                    postMedia = post,
                    isPostBookmarked = false,
                    onSetPostBookmarked = { postSaved = it }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_bookmark_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_signin_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_creator_toggle").performClick()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_post_toggle").performClick()
        composeTestRule.waitForIdle()

        assertTrue(creatorSaved)
        assertTrue(postSaved)
    }

    @Test
    fun manhwaSavedScreen_displaysStatusFiltersEmptyStateAndNoAccountControls() {
        val vm = MainViewModel(app)
        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaSavedScreen(
                    viewModel = vm,
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("manhwa_saved_filter_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_account_chip").assertDoesNotExist()
        composeTestRule.onNodeWithTag("manhwa_saved_synced_pill").assertDoesNotExist()
        composeTestRule.onNodeWithTag("manhwa_saved_status_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_status_reading").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_empty_card").assertIsDisplayed()
    }

    @Test
    fun manhwaSavedScreen_displaysSavedSeriesWithoutSyncedFilterPill() {
        val vm = MainViewModel(app)
        val item = ManhwaMediaItem(
            id = "nano_machine",
            title = "Nano Machine",
            posterUrl = "",
            seriesUrl = "https://manhwaread.com/manhwa/nano-machine/",
            latestChapter = "Chapter 210"
        )
        vm.saveManhwaBookmark(item, ManhwaBookmarkStatus.READING)

        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaSavedScreen(viewModel = vm, onBack = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("manhwa_saved_synced_pill").assertDoesNotExist()
        composeTestRule.onNodeWithTag("manhwa_saved_account_chip").assertDoesNotExist()
        composeTestRule.onNodeWithTag("manhwa_saved_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Nano Machine").assertIsDisplayed()
    }

    @Test
    fun savedCreatorsScreen_hidesAccountControlsAndPreservesInlineSearch() {
        val vm = MainViewModel(app)
        composeTestRule.setContent {
            GVJVaultTheme {
                SavedCreatorsScreen(viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_saved_account_pill").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onlyhaven_saved_account_action_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onlyhaven_account_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("saved_onlyhaven_search_toggle_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input")
            .assertIsDisplayed()
            .performTextInput("Cosplay")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input").assertTextContains("Cosplay")

        composeTestRule.onNodeWithTag("saved_onlyhaven_search_toggle_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertIsDisplayed()
    }

    @Test
    fun savedCreatorsScreen_showsOnlyCreatorImageVideoTabsAndFiltersMedia() {
        val vm = MainViewModel(app)
        val creator = OnlyhavenCreator(
            id = "c_101",
            name = "aria_lyn",
            displayName = "Aria Lyn",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/c_101",
            avatarUrl = "",
            headerUrl = ""
        )
        val imagePost = OnlyhavenMediaItem(
            id = "post_img_1",
            sha256 = "imgsha123",
            kind = "IMAGE",
            mimeType = "image/jpeg",
            originalFilename = "photo.jpg",
            width = 1080,
            height = 1350,
            durationMs = null,
            thumbnailUrl = "https://img.cum.st/thumb/imgsha123.webp",
            originalUrl = "https://img.cum.st/orig/imgsha123.jpg",
            postCaption = "Studio photo",
            postId = "post_img_1"
        )
        val videoPost = OnlyhavenMediaItem(
            id = "post_vid_1",
            sha256 = "vidsha456",
            kind = "media",
            mimeType = "video/mp4",
            originalFilename = "clip.mp4",
            width = 1920,
            height = 1080,
            durationMs = 15000L,
            thumbnailUrl = "https://img.cum.st/thumb/vidsha456.webp",
            originalUrl = "https://img.cum.st/orig/vidsha456.mp4",
            postCaption = "Behind the scenes clip",
            postId = "post_vid_1"
        )
        vm.setOnlyhavenCreatorBookmarked(creator, bookmark = true)
        vm.setOnlyhavenPostBookmarked(mediaItem = imagePost, creator = creator, bookmark = true)
        vm.setOnlyhavenPostBookmarked(mediaItem = videoPost, creator = creator, bookmark = true)

        composeTestRule.setContent {
            GVJVaultTheme {
                SavedCreatorsScreen(viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("All").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_all_grid").assertDoesNotExist()
        composeTestRule.onNodeWithText("Creator").assertIsDisplayed()
        composeTestRule.onNodeWithText("Image").assertIsDisplayed()
        composeTestRule.onNodeWithText("Video").assertIsDisplayed()

        composeTestRule.onNodeWithTag("saved_creators_list").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Aria Lyn").onFirst().assertIsDisplayed()

        composeTestRule.onNodeWithText("Image").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_images_grid").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saved_image_cell_onlyfans_post_img_1").assertIsDisplayed()

        composeTestRule.onNodeWithText("Video").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_videos_grid").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saved_video_cell_onlyfans_post_vid_1").assertIsDisplayed()
    }

    @Test
    fun onlyhavenMergeAndPostParsing_preserveRealNamesAndStripHtml() {
        assertTrue(OnlyhavenScraper.isPlaceholderCreatorName("14390176", "14390176"))
        assertTrue(OnlyhavenScraper.isPlaceholderCreatorName("@14390176", "14390176"))
        assertTrue(OnlyhavenScraper.isPlaceholderCreatorName("", "14390176"))
        assertFalse(OnlyhavenScraper.isPlaceholderCreatorName("karelyruizoficial", "14390176"))

        val real = OnlyhavenCreator(
            id = "14390176",
            name = "karelyruizoficial",
            displayName = "Karely Ruiz",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/14390176",
            avatarUrl = "https://img.cum.st/creator/onlyfans/14390176/avatar.webp",
            headerUrl = "",
            postCount = 10
        )
        val stubHigherCount = OnlyhavenCreator(
            id = "14390176",
            name = "14390176",
            displayName = "14390176",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/14390176",
            avatarUrl = "https://img.cum.st/creator/onlyfans/14390176/avatar.webp?v=99",
            headerUrl = "",
            postCount = 500
        )
        val mergedKeepReal = OnlyhavenScraper.mergeCreator(real, stubHigherCount)
        assertEquals("karelyruizoficial", mergedKeepReal.name)
        assertEquals("Karely Ruiz", mergedKeepReal.displayName)
        assertEquals(500, mergedKeepReal.postCount)
        assertTrue(mergedKeepReal.avatarUrl.contains("?v=99"))

        val mergedUpgradeStub = OnlyhavenScraper.mergeCreator(stubHigherCount, real)
        assertEquals("karelyruizoficial", mergedUpgradeStub.name)
        assertEquals("Karely Ruiz", mergedUpgradeStub.displayName)

        val postJson = org.json.JSONObject(
            """
            {
              "id": "p_html_1",
              "caption": "<p>Hello <b>world</b>!</p>",
              "attachments": [
                {
                  "id": "a_1",
                  "sha256": "deadbeef99",
                  "kind": "media",
                  "mimeType": "video/mp4"
                }
              ]
            }
            """.trimIndent()
        )
        val parsedPost = OnlyhavenScraper.parsePostObject(postJson)
        assertNotNull(parsedPost)
        assertEquals("Hello world!", parsedPost?.postCaption)
        assertEquals("video", parsedPost?.kind)
    }
}
