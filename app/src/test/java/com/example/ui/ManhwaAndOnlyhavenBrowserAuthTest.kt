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
import com.example.data.util.VaultSnapshotStore
import com.example.downloads.ManhwaDownloadManager
import com.example.network.ManhwaAccountSession
import com.example.network.ManhwaAccountUiState
import com.example.network.ManhwaBookmarkStatus
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSavedItem
import com.example.network.OnlyhavenAccountSession
import com.example.network.OnlyhavenAccountUiState
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.network.OnlyhavenScraper
import com.example.ui.components.ManhwaAccountSectionCard
import com.example.ui.components.ManhwaBookmarkBottomSheet
import com.example.ui.components.OnlyhavenAccountSectionCard
import com.example.ui.components.OnlyhavenBookmarkBottomSheet
import com.example.ui.screens.ManhwaSavedScreen
import com.example.ui.screens.SavedCreatorsScreen
import com.example.ui.theme.GVJVaultTheme
import com.example.util.CloudBackupCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        app.getSharedPreferences("onlyhaven_account_prefs_v1", Context.MODE_PRIVATE).edit().clear().commit()
        ManhwaDownloadManager.clearAll(app)
        ManhwaReadScraper.clearCaches()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun onlyhavenParseBetterAuthSessionJson_extractsUserAndToken() {
        assertNull(OnlyhavenScraper.parseBetterAuthSessionJson(null))
        assertNull(OnlyhavenScraper.parseBetterAuthSessionJson("null"))

        val json = """
            {
              "user": {
                "id": "usr_12345",
                "username": "haven_reader",
                "name": "Haven Reader",
                "email": "reader@example.com"
              },
              "session": {
                "token": "tok_abc987"
              }
            }
        """.trimIndent()

        val session = OnlyhavenScraper.parseBetterAuthSessionJson(json)
        assertNotNull(session)
        assertEquals("usr_12345", session?.userId)
        assertEquals("haven_reader", session?.username)
        assertEquals("reader@example.com", session?.email)
        assertEquals("tok_abc987", session?.sessionToken)
        assertTrue(session?.isLoggedIn == true)
    }

    @Test
    fun onlyhavenBookmarksExport_parsesAndFiltersOutPawchive() {
        val exportJson = """
            {
              "creators": [
                {
                  "id": "creator_1",
                  "service": "onlyfans",
                  "name": "luna_star",
                  "displayName": "Luna Star",
                  "post_count": 42
                }
              ],
              "posts": [
                {
                  "id": "post_99",
                  "user": "creator_1",
                  "service": "onlyfans",
                  "creatorName": "luna_star",
                  "captionText": "Behind the scenes",
                  "attachments": [
                    {
                      "id": "att_1",
                      "sha256": "deadbeef1234567890",
                      "kind": "image",
                      "mimeType": "image/jpeg"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = OnlyhavenScraper.parseBookmarksExportJson(exportJson)
        assertEquals(1, parsed.creators.size)
        assertEquals("creator_1", parsed.creators.first().id)
        assertTrue(parsed.creatorKeys.contains("onlyfans_creator_1"))
        assertEquals(1, parsed.posts.size)
        assertTrue(parsed.postKeys.contains("onlyfans_post_99"))

        val pawchiveCreator = OnlyhavenCreator(
            id = "e621_999",
            name = "paw_artist",
            displayName = "Paw Artist",
            service = "e621",
            profileUrl = "https://pawchive.pw/e621/user/e621_999",
            avatarUrl = "",
            headerUrl = ""
        )
        val builtJson = OnlyhavenScraper.buildLocalBookmarksExportJson(
            creators = listOf(parsed.creators.first(), pawchiveCreator),
            posts = listOf(
                parsed.posts.first(),
                OnlyhavenSavedPost(
                    id = "paw_post",
                    mediaItem = parsed.posts.first().mediaItem,
                    creatorId = "e621_999",
                    creatorName = "paw_artist",
                    creatorDisplayName = "Paw Artist",
                    creatorService = "e621",
                    creatorAvatarUrl = "https://img.pawchive.pw/icons/e621/e621_999"
                )
            )
        )
        assertFalse(builtJson.contains("e621_999"))
        assertTrue(builtJson.contains("creator_1"))
        assertTrue(builtJson.contains("post_99"))
    }

    @Test
    fun manhwaAccountParsingAndBackupCodec_preserveStatusAndSync() {
        assertEquals(
            "shadow_monarch",
            ManhwaReadScraper.parseUsernameFromWpLoggedInCookie("shadow_monarch%7C1799999999%7Cxyz")
        )
        val greetingHtml = """
            <html><body>
              <div id="wp-admin-bar-my-account">
                <a href="#">Howdy, <span class="display-name">Sung Jinwoo</span></a>
              </div>
            </body></html>
        """.trimIndent()
        assertEquals("Sung Jinwoo", ManhwaReadScraper.extractAccountUsernameFromHtml(greetingHtml))

        val bookmarksHtml = """
            <html><body>
              <div class="manga-item">
                <a class="manga-item__link" href="/manhwa/solo-leveling/">Solo Leveling</a>
                <img data-src="https://manhwaread.com/wp-content/uploads/solo.jpg" alt="Solo Leveling" />
                <div class="manga-item__chapters"><a href="/manhwa/solo-leveling/chapter-200/">Chapter 200</a></div>
              </div>
            </body></html>
        """.trimIndent()
        val parsedBookmarks = ManhwaReadScraper.parseManhwaAccountBookmarksHtml(bookmarksHtml)
        assertEquals(1, parsedBookmarks.size)
        assertEquals("Solo Leveling", parsedBookmarks.first().title)
        assertEquals("https://manhwaread.com/manhwa/solo-leveling/", parsedBookmarks.first().seriesUrl)
        assertTrue(parsedBookmarks.first().syncedToAccount)

        assertEquals(ManhwaBookmarkStatus.PLAN_TO_READ, ManhwaBookmarkStatus.fromApiValue("plan_to_read"))
        assertEquals(ManhwaBookmarkStatus.READING, ManhwaBookmarkStatus.fromApiValue("unknown_status"))

        val savedItem = ManhwaSavedItem(
            id = "solo_leveling",
            title = "Solo Leveling",
            posterUrl = "https://manhwaread.com/solo.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/solo-leveling/",
            latestChapter = "Chapter 200",
            bookmarkStatus = ManhwaBookmarkStatus.COMPLETED.apiValue,
            syncedToAccount = true
        )
        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedManhwaItems = listOf(savedItem)
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(1, decoded.savedManhwaItems.size)
        assertEquals(ManhwaBookmarkStatus.COMPLETED.apiValue, decoded.savedManhwaItems.first().bookmarkStatus)
        assertTrue(decoded.savedManhwaItems.first().syncedToAccount)
    }

    @Test
    fun manhwaAccountCard_showsBrowserSignInOnlyAndNoPasswordOrCookieTabs() {
        var openedBrowser = false
        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaAccountSectionCard(
                    session = ManhwaAccountSession(),
                    uiState = ManhwaAccountUiState(),
                    isSupabaseAuthenticated = false,
                    onOpenBrowserSignIn = { openedBrowser = true },
                    onSignOut = {},
                    onClearStatus = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("manhwa_account_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_account_browser_signin_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open Browser Sign-In").assertIsDisplayed()
        composeTestRule.onNodeWithText("Password").assertDoesNotExist()
        composeTestRule.onNodeWithText("Cookies").assertDoesNotExist()

        composeTestRule.onNodeWithTag("manhwa_account_browser_signin_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(openedBrowser)
    }

    @Test
    fun onlyhavenAccountCard_showsBrowserSignInOnlyAndNoPasswordOrCookieTabs() {
        var openedBrowser = false
        composeTestRule.setContent {
            GVJVaultTheme {
                OnlyhavenAccountSectionCard(
                    session = OnlyhavenAccountSession(),
                    uiState = OnlyhavenAccountUiState(),
                    isSupabaseAuthenticated = false,
                    onOpenBrowserSignIn = { openedBrowser = true },
                    onSignOut = {},
                    onClearStatus = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_account_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onlyhaven_account_browser_signin_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open Browser Sign-In").assertIsDisplayed()
        composeTestRule.onNodeWithText("Password").assertDoesNotExist()
        composeTestRule.onNodeWithText("Cookies").assertDoesNotExist()

        composeTestRule.onNodeWithTag("onlyhaven_account_browser_signin_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(openedBrowser)
    }

    @Test
    fun manhwaBookmarkSheet_selectsStatusAndTriggersBrowserSignInCta() {
        var savedStatus: ManhwaBookmarkStatus? = null
        var openedSignIn = false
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
                    accountSession = ManhwaAccountSession(),
                    onSaveBookmark = { savedStatus = it },
                    onRemoveBookmark = {},
                    onOpenBrowserSignIn = { openedSignIn = true },
                    onDismissRequest = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("manhwa_bookmark_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_bookmark_status_plan_to_read").performClick()
        composeTestRule.onNodeWithTag("manhwa_bookmark_save_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ManhwaBookmarkStatus.PLAN_TO_READ, savedStatus)

        composeTestRule.onNodeWithTag("manhwa_bookmark_signin_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(openedSignIn)
    }

    @Test
    fun onlyhavenBookmarkSheet_togglesCreatorAndPostAndTriggersBrowserSignIn() {
        var creatorSaved = false
        var postSaved = false
        var openedSignIn = false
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
                    accountSession = OnlyhavenAccountSession(),
                    onOpenBrowserSignIn = { openedSignIn = true },
                    onDismissRequest = {},
                    postMedia = post,
                    isPostBookmarked = false,
                    onSetPostBookmarked = { postSaved = it }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_bookmark_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_creator_toggle").performClick()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_post_toggle").performClick()
        composeTestRule.onNodeWithTag("onlyhaven_bookmark_signin_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue(creatorSaved)
        assertTrue(postSaved)
        assertTrue(openedSignIn)
    }

    @Test
    fun manhwaSavedScreen_displaysAccountChipStatusFiltersAndEmptyState() {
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
        composeTestRule.onNodeWithTag("manhwa_saved_account_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_status_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_status_reading").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_empty_card").assertIsDisplayed()
    }

    @Test
    fun savedCreatorsScreen_displaysAccountBarAndPreservesInlineSearch() {
        val vm = MainViewModel(app)
        composeTestRule.setContent {
            GVJVaultTheme {
                SavedCreatorsScreen(viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_saved_account_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onlyhaven_saved_account_action_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onlyhaven_account_button").assertIsDisplayed()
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
    fun onlyhavenBookmarksExport_preservesMinimalAndTextOnlyPostsAndCorrectAvatars() {
        val minimalExport = """
            {
              "data": {
                "creators": [
                  { "id": "c_min", "service": "fansly", "name": "nova_ray" }
                ],
                "posts": [
                  { "id": "p_minimal", "user": "c_min", "service": "fansly" },
                  {
                    "id": "p_text",
                    "user": "c_min",
                    "service": "fansly",
                    "creatorName": "nova_ray",
                    "captionText": "Weekly update schedule",
                    "attachments": []
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = OnlyhavenScraper.parseBookmarksExportJson(minimalExport)
        assertEquals(1, parsed.creators.size)
        assertEquals(
            "https://img.cum.st/creator/fansly/c_min/avatar.webp",
            parsed.creators.first().avatarUrl
        )
        assertEquals(2, parsed.posts.size)
        assertTrue(parsed.postKeys.contains("fansly_p_minimal"))
        assertTrue(parsed.postKeys.contains("fansly_p_text"))
        assertEquals("Weekly update schedule", parsed.posts.first { it.id == "fansly_p_text" }.mediaItem.postCaption)
    }

    @Test
    fun manhwaAccountBookmarksParsing_supportsMainFallbackStatusesAndJson() {
        val customMarkupHtml = """
            <html><body>
              <nav><a href="/manhwa/nav-promo/">Should Ignore Nav</a></nav>
              <main>
                <article data-status="Completed">
                  <a href="/manhwa/omniscient-reader/">Omniscient Reader</a>
                  <img data-src="https://manhwaread.com/orv.jpg" />
                </article>
                <div class="bookmark-item" data-status="On Hold">
                  <a href="/series/eleceed/">Eleceed</a>
                </div>
              </main>
            </body></html>
        """.trimIndent()

        val fromHtml = ManhwaReadScraper.parseManhwaAccountBookmarksHtml(customMarkupHtml)
        assertEquals(2, fromHtml.size)
        assertFalse(fromHtml.any { it.title == "Should Ignore Nav" })
        val orv = fromHtml.first { it.title == "Omniscient Reader" }
        assertEquals(ManhwaBookmarkStatus.COMPLETED.apiValue, orv.bookmarkStatus)
        val eleceed = fromHtml.first { it.title == "Eleceed" }
        assertEquals(ManhwaBookmarkStatus.ON_HOLD.apiValue, eleceed.bookmarkStatus)

        val ajaxJson = """
            {
              "success": true,
              "bookmarks": [
                {
                  "id": "nano_machine",
                  "title": "Nano Machine",
                  "url": "https://manhwaread.com/manhwa/nano-machine/",
                  "latestChapter": "Chapter 210",
                  "status": "plan_to_read"
                }
              ]
            }
        """.trimIndent()
        val fromJson = ManhwaReadScraper.parseManhwaAccountBookmarksJson(ajaxJson)
        assertEquals(1, fromJson.size)
        assertEquals("Nano Machine", fromJson.first().title)
        assertEquals(ManhwaBookmarkStatus.PLAN_TO_READ.apiValue, fromJson.first().bookmarkStatus)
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
    fun onlyhavenSvelteKitDevalue_decodesCreatorsPostsStreamedDmsAndRedirect() {
        val raw = """
            {"type":"data","nodes":[{"type":"data","data":[{"user":1,"locale":2},null,"en"]},{"type":"data","data":[{"creators":1,"items":2,"dms":23,"feed":17,"total":24},[3],[9],{"id":4,"service":5,"name":6,"displayName":7,"bookmarked":8,"postCount":16},"14390176","onlyfans","karelyruizoficial","Karely Ruiz",83,{"id":10,"service":5,"creatorId":4,"creatorName":6,"captionText":11,"attachments":12},"1631337347","Sunset set",[13],{"id":14,"sha256":15,"kind":-1,"mimeType":19},"att_1","sha_abc123",1128,[18],{"id":20,"service":5,"creatorId":4,"captionText":21,"attachments":22},"image/jpeg","feed_only_99","Should not be imported",[],["Promise",1],42]}]}
            {"type":"chunk","id":1,"data":[[1],{"id":2,"service":3,"creatorId":4,"contentText":5,"attachments":6},"dm_77","onlyfans","14390176","Private clip",[7],{"id":8,"sha256":9,"kind":10,"mimeType":11},"att_dm","sha_dm_1","video","video/mp4"]}
        """.trimIndent()

        val page = OnlyhavenScraper.parseSvelteKitBookmarksDataJson(raw)
        assertFalse(page.isRedirect)
        assertTrue(page.hasDataNode)
        assertEquals(42, page.total)

        assertEquals(1, page.snapshot.creators.size)
        val creator = page.snapshot.creators.first()
        assertEquals("karelyruizoficial", creator.name)
        assertEquals("Karely Ruiz", creator.displayName)
        assertEquals(83, creator.favoritedCount)
        assertEquals(1128, creator.postCount)

        assertEquals(2, page.snapshot.posts.size)
        assertFalse(page.snapshot.posts.any { it.mediaItem.postId == "feed_only_99" || it.id.contains("feed_only_99") })

        val mainPost = page.snapshot.posts.first { it.mediaItem.postId == "1631337347" }
        assertEquals("image", mainPost.mediaItem.kind)

        val dmPost = page.snapshot.posts.first { it.mediaItem.postId == "dm_77" }
        assertEquals("video", dmPost.mediaItem.kind)
        assertEquals("Private clip", dmPost.mediaItem.postCaption)

        val redirectRaw = """{"type":"redirect","status":303,"location":"/auth/signin"}"""
        val redirectPage = OnlyhavenScraper.parseSvelteKitBookmarksDataJson(redirectRaw)
        assertTrue(redirectPage.isRedirect)
    }

    @Test
    fun onlyhavenBookmarksExport_doesNotMisclassifyPostRowAsCreatorAndParsesDms() {
        val raw = """
            {
              "items": [
                {
                  "id": "post_row_1",
                  "service": "onlyfans",
                  "creatorId": "14390176",
                  "title": "Minimal post row"
                },
                {
                  "type": "creator",
                  "creatorId": "14390176",
                  "service": "onlyfans",
                  "name": "karelyruizoficial",
                  "displayName": "Karely Ruiz",
                  "bookmarked": 83
                }
              ],
              "dms": [
                {
                  "id": "dm_9",
                  "service": "onlyfans",
                  "creatorId": "14390176",
                  "contentText": "Direct note"
                }
              ]
            }
        """.trimIndent()

        val parsed = OnlyhavenScraper.parseBookmarksExportJson(raw)
        assertEquals(1, parsed.creators.size)
        assertEquals("14390176", parsed.creators.first().id)
        assertEquals(83, parsed.creators.first().favoritedCount)
        assertEquals(2, parsed.posts.size)
        assertTrue(parsed.posts.any { it.mediaItem.postId == "post_row_1" })
        val dm = parsed.posts.first { it.mediaItem.postId == "dm_9" }
        assertTrue(dm.mediaItem.originalUrl.contains("/dm/dm_9"))
        assertEquals("Direct note", dm.mediaItem.postCaption)
    }

    @Test
    fun onlyhavenMergeAndKeyParsing_preserveRealNamesAndHandleUnderscores() {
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

        val kCreator = OnlyhavenScraper.parseBookmarkKey("onlyfans:foo_bar")
        assertNotNull(kCreator)
        assertEquals("creator", kCreator?.kind)
        assertEquals("onlyfans", kCreator?.service)
        assertEquals("foo_bar", kCreator?.creatorId)

        val kPost = OnlyhavenScraper.parseBookmarkKey("onlyfans:14390176:1631337347")
        assertNotNull(kPost)
        assertEquals("post", kPost?.kind)
        assertEquals("14390176", kPost?.creatorId)
        assertEquals("1631337347", kPost?.itemId)
        assertFalse(kPost!!.isDm)

        val kDm1 = OnlyhavenScraper.parseBookmarkKey("onlyfans:14390176:dm:999")
        assertNotNull(kDm1)
        assertEquals("post", kDm1?.kind)
        assertEquals("14390176", kDm1?.creatorId)
        assertEquals("999", kDm1?.itemId)
        assertTrue(kDm1!!.isDm)

        val kDm2 = OnlyhavenScraper.parseBookmarkKey("dm:fansly:u_1:m_2")
        assertNotNull(kDm2)
        assertEquals("post", kDm2?.kind)
        assertEquals("fansly", kDm2?.service)
        assertEquals("u_1", kDm2?.creatorId)
        assertEquals("m_2", kDm2?.itemId)
        assertTrue(kDm2!!.isDm)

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

    @Test
    fun manhwaSavedScreen_displaysSyncedFilterPillAndSavedSeries() {
        ManhwaReadScraper.restoreAccountSession(
            ManhwaAccountSession(
                userId = "42",
                username = "reader_test",
                displayName = "Reader Test",
                authCookieName = "wordpress_logged_in_test",
                authCookieValue = "reader_test%7C1799999999%7Cxyz"
            ),
            app
        )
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

        composeTestRule.onNodeWithTag("manhwa_saved_synced_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Nano Machine").assertIsDisplayed()
        ManhwaReadScraper.logoutAccount(app)
    }
}
